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

import android.app.Application
import android.media.AudioManager
import android.os.Looper
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** [AudioSwitchRouting] on the platform's audio manager: the call's mode and focus, and back. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AudioRoutingTest {

    private val app: Application = RuntimeEnvironment.getApplication()
    private val audio: AudioManager = app.getSystemService(AudioManager::class.java)
    private val routing: AudioRouting = AudioSwitchRouting(app)
    private val other: AudioRouting = AudioSwitchRouting(app)

    @After
    fun stopAll() {
        routing.stop()
        other.stop()
        idle()
    }

    @Test
    fun startPutsTheDeviceInACallAndTakesFocus() {
        audio.mode = AudioManager.MODE_NORMAL

        routing.start()
        idle()

        assertEquals(AudioManager.MODE_IN_COMMUNICATION, audio.mode)
        assertNotNull(shadowOf(audio).lastAudioFocusRequest)
    }

    @Test
    fun stopRestoresTheModeItFound() {
        audio.mode = AudioManager.MODE_NORMAL
        routing.start()
        idle()

        routing.stop()
        idle()

        assertEquals(AudioManager.MODE_NORMAL, audio.mode)
    }

    @Test
    fun startingTwiceAndStoppingTwiceIsHarmless() {
        audio.mode = AudioManager.MODE_NORMAL

        routing.start()
        routing.start()
        idle()
        assertEquals(AudioManager.MODE_IN_COMMUNICATION, audio.mode)

        routing.stop()
        routing.stop()
        idle()
        assertEquals(AudioManager.MODE_NORMAL, audio.mode)
    }

    @Test
    fun aStopRightAfterAStartIsNotOvertakenByIt() {
        audio.mode = AudioManager.MODE_NORMAL

        routing.start()
        routing.stop()
        idle()

        assertEquals(AudioManager.MODE_NORMAL, audio.mode)
    }

    @Test
    fun aCallBeingLeftTakesNothingFromTheNextOne() {
        audio.mode = AudioManager.MODE_NORMAL
        routing.start()
        idle()

        other.start()
        routing.stop()
        idle()

        assertEquals(AudioManager.MODE_IN_COMMUNICATION, audio.mode)
        other.stop()
        idle()
        assertEquals(AudioManager.MODE_NORMAL, audio.mode)
    }

    @Test
    fun aStopWithoutAStartChangesNothing() {
        audio.mode = AudioManager.MODE_RINGTONE

        routing.stop()
        idle()

        assertEquals(AudioManager.MODE_RINGTONE, audio.mode)
    }

    /** Runs what the routing posted to the main thread. */
    private fun idle() {
        shadowOf(Looper.getMainLooper()).idle()
    }
}
