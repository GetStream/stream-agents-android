/*
 * Copyright (c) 2014-2026 Stream.io Inc. All rights reserved.
 *
 * Licensed under the Stream License;
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *    https://github.com/GetStream/stream-agents-android/blob/main/LICENSE
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.getstream.agents.android.voice.internal.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.util.Log
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import java.util.concurrent.CopyOnWriteArraySet

/**
 * The microphone foreground service a voice call runs in, so the call keeps its microphone while
 * the app is in the background.
 *
 * It declares only the `microphone` type: the camera closes when the app goes to the background, so
 * the call never needs it there. Start it with [start] before the call's audio starts and stop it
 * with [stop] when the call ends.
 */
internal class VoiceCallService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val title = intent?.getStringExtra(EXTRA_TITLE).orEmpty()
        try {
            ServiceCompat.startForeground(
                this,
                VoiceCallNotification.ID,
                VoiceCallNotification.build(this, title),
                MICROPHONE,
            )
        } catch (e: RuntimeException) {
            // Refused: the microphone permission was taken away, or the app is no longer allowed
            // to start a microphone service (in the background since Android 14). The call goes
            // on without the service rather than the app crashing.
            Log.w(TAG, "The call's foreground service was refused: ${e.javaClass.name}")
            stopSelf()
        }
        // Only now, in the foreground or refused, may a stop that came meanwhile take effect.
        val stopped =
            synchronized(lock) {
                starting = false
                stopWhenStarted.also { stopWhenStarted = false }
            }
        if (stopped) stopSelf()
        return START_NOT_STICKY
    }

    /**
     * The app was swiped away from the recent apps. Nothing of it is on screen any more, so a call
     * that went on would record with nobody there to see it: the calls are told, and leave, which
     * stops this service.
     */
    override fun onTaskRemoved(rootIntent: Intent?) {
        super.onTaskRemoved(rootIntent)
        whenTaskRemoved.forEach { it() }
    }

    override fun onDestroy() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "StreamAgents"
        private const val EXTRA_TITLE = "io.getstream.agents.android.voice.CALL_TITLE"

        // ServiceCompat passes the type on Android 10 and later only, where it is read.
        @SuppressLint("InlinedApi")
        private const val MICROPHONE = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE

        private val lock = Any()

        /**
         * What each call does when the app is swiped away, kept while the call holds the service.
         */
        val whenTaskRemoved: MutableSet<() -> Unit> = CopyOnWriteArraySet()

        /** Whether [start] asked for the service and it has not yet gone to the foreground. */
        private var starting = false

        /** Whether [stop] came while [starting], for the service to stop itself once started. */
        private var stopWhenStarted = false

        /** How many calls asked for the service with [start] and have not yet said [stop]. */
        private var holders = 0

        /**
         * Starts the service, or updates its notification to [title] when it runs already.
         *
         * Nothing starts without `RECORD_AUDIO`: a microphone service is refused without it, and
         * the call cannot record anyway. Every start is to be matched by one [stop]: the service is
         * the process's, and runs until the last call that started it has stopped it.
         */
        fun start(context: Context, title: String) {
            synchronized(lock) { holders++ }
            val app = context.applicationContext
            val granted =
                ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
            if (!granted) {
                Log.w(TAG, "No call service without the RECORD_AUDIO permission")
                return
            }
            val intent = Intent(app, VoiceCallService::class.java).putExtra(EXTRA_TITLE, title)
            synchronized(lock) {
                starting = true
                stopWhenStarted = false
            }
            try {
                ContextCompat.startForegroundService(app, intent)
            } catch (e: IllegalStateException) {
                // Android 12 and later refuse a foreground service started from the background.
                Log.w(TAG, "The call's foreground service could not start: ${e.javaClass.name}")
                synchronized(lock) { starting = false }
            } catch (e: SecurityException) {
                Log.w(TAG, "The call's foreground service could not start: ${e.javaClass.name}")
                synchronized(lock) { starting = false }
            }
        }

        /**
         * Stops the service, unless another call that started it still runs. Nothing happens when
         * it is not running.
         *
         * A service asked to start has to go to the foreground before it may be stopped: Android
         * kills an app that stops one sooner. So a stop that comes before then is kept, and the
         * service stops itself as soon as it is in the foreground.
         */
        fun stop(context: Context) {
            synchronized(lock) {
                if (holders > 0) holders--
                if (holders > 0) return
                if (starting) {
                    stopWhenStarted = true
                    return
                }
            }
            val app = context.applicationContext
            app.stopService(Intent(app, VoiceCallService::class.java))
        }
    }
}
