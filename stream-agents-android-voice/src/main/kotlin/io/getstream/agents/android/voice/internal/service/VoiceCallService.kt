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

/**
 * The microphone foreground service a voice call runs in, so the call keeps its microphone while
 * the app is in the background.
 *
 * It declares only the `microphone` type: the camera closes when the app goes to the background, so
 * the call never needs it there. Start it with [start] once the call is joined and stop it with
 * [stop] when the call ends.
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
        return START_NOT_STICKY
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

        /**
         * Starts the service, or updates its notification to [title] when it runs already.
         *
         * Nothing starts without `RECORD_AUDIO`: a microphone service is refused without it, and
         * the call cannot record anyway.
         */
        fun start(context: Context, title: String) {
            val app = context.applicationContext
            val granted =
                ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED
            if (!granted) {
                Log.w(TAG, "No call service without the RECORD_AUDIO permission")
                return
            }
            val intent = Intent(app, VoiceCallService::class.java).putExtra(EXTRA_TITLE, title)
            try {
                ContextCompat.startForegroundService(app, intent)
            } catch (e: IllegalStateException) {
                // Android 12 and later refuse a foreground service started from the background.
                Log.w(TAG, "The call's foreground service could not start: ${e.javaClass.name}")
            } catch (e: SecurityException) {
                Log.w(TAG, "The call's foreground service could not start: ${e.javaClass.name}")
            }
        }

        /** Stops the service. Nothing happens when it is not running. */
        fun stop(context: Context) {
            val app = context.applicationContext
            app.stopService(Intent(app, VoiceCallService::class.java))
        }
    }
}
