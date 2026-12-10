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

package io.getstream.agents.android.voice

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import io.getstream.agents.android.core.AgentSession
import java.util.concurrent.TimeUnit
import kotlin.test.assertEquals
import kotlin.test.assertNotSame
import kotlin.test.assertTrue
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Where [rememberVoiceState] keeps its state, in a real Activity with a real composition. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class RememberVoiceStateTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun twoChatsOnOneActivityGetVoiceStatesOfTheirOwn() {
        var first: VoiceState? = null
        var second: VoiceState? = null
        compose.setContent {
            first = rememberVoiceState(session = MutableStateFlow<AgentSession?>(null))
            second = rememberVoiceState(session = MutableStateFlow<AgentSession?>(null))
        }
        compose.waitForIdle()

        assertNotSame(first, second)
    }

    @Test
    fun aVoiceScreenThatLeavesTheCompositionLeavesItsCall() {
        var shown by mutableStateOf(true)
        var state: VoiceState? = null
        compose.setContent { if (shown) state = rememberVoiceState { awaitCancellation() } }
        compose.waitForIdle()
        val voice = state!!
        voice.start()
        assertTrue(voice.isActive.value)

        shown = false

        until { !voice.isActive.value }
        assertEquals(CallConnectionState.Idle, voice.phase.value)
    }

    /**
     * Waits up to five seconds for [condition], letting the main looper and the composition run.
     */
    private fun until(condition: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            check(System.nanoTime() < deadline) { "Timed out" }
            compose.waitForIdle()
            Thread.sleep(10)
        }
    }
}
