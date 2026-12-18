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

package io.getstream.agents.android.voice.internal.sfu.audio

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.twilio.audioswitch.AudioDevice
import com.twilio.audioswitch.AudioSwitch

/**
 * [AudioRouting] on AudioSwitch, which follows headsets connecting and disconnecting during the
 * call and moves the audio to them.
 *
 * Every call to AudioSwitch runs on the main thread, in the order [start] and [stop] were called,
 * so a stop asked for right after a start is never overtaken by it.
 *
 * The audio mode and the focus are the device's, not a call's, so every routing in the process
 * shares one switch: it runs from the first [start] to the last [stop]. A call that is still being
 * left when the next one starts then takes nothing from under it.
 */
internal class AudioSwitchRouting(context: Context) : AudioRouting {
    private val context = context.applicationContext
    private val main = Handler(Looper.getMainLooper())

    /** Whether this routing is started. Read and written on the main thread only. */
    private var started = false

    override fun start(preferSpeaker: Boolean) {
        main.post {
            if (started) return@post
            started = true
            holders++
            if (switch != null) return@post
            val started = AudioSwitch(context = context, preferredDeviceList = order(preferSpeaker))
            try {
                // Starting selects the first available device in the preferred order, and
                // activating takes focus and the communication mode for it.
                started.start { _, _ -> }
                started.activate()
                switch = started
            } catch (e: RuntimeException) {
                Log.w(TAG, "Audio routing could not start: ${e.javaClass.name}")
                started.stop()
            }
        }
    }

    override fun stop() {
        main.post {
            if (!started) return@post
            started = false
            if (--holders > 0) return@post
            val running = switch ?: return@post
            switch = null
            running.stop()
        }
    }

    private fun order(preferSpeaker: Boolean): List<Class<out AudioDevice>> =
        if (preferSpeaker) {
            listOf(
                AudioDevice.BluetoothHeadset::class.java,
                AudioDevice.WiredHeadset::class.java,
                AudioDevice.Speakerphone::class.java,
                AudioDevice.Earpiece::class.java,
            )
        } else {
            listOf(
                AudioDevice.BluetoothHeadset::class.java,
                AudioDevice.WiredHeadset::class.java,
                AudioDevice.Earpiece::class.java,
                AudioDevice.Speakerphone::class.java,
            )
        }

    private companion object {
        const val TAG = "StreamAgents"

        /** The running switch, or null when stopped. Read and written on the main thread only. */
        var switch: AudioSwitch? = null

        /** How many routings are started. Read and written on the main thread only. */
        var holders = 0
    }
}
