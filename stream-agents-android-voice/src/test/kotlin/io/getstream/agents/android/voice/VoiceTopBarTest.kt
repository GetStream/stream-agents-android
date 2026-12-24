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

import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The call screen's header: a title over the call's state or its time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceTopBarTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `the header shows Assistant and Connecting… while connecting`() {
        val state = VoiceState.preview(phase = CallConnectionState.Connecting, connectedAt = null)

        compose.setContent { VoiceTopBar(state = state) }

        compose.onNode(hasText("Assistant")).assertExists()
        compose.onNode(hasText("Connecting…")).assertExists()
    }

    @Test
    fun `once connected it reads Voice chat and the time since the call connected`() {
        val state =
            VoiceState.preview(
                phase = CallConnectionState.Listening,
                connectedAt = SystemClock.elapsedRealtime() - 42_000L,
            )

        compose.setContent { VoiceTopBar(state = state) }

        compose.waitUntil(TIMEOUT_MS) {
            compose
                .onAllNodes(hasText("Voice chat · ", substring = true))
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        val subtitle =
            compose
                .onNode(hasText("Voice chat · ", substring = true))
                .fetchSemanticsNode()
                .config[SemanticsProperties.Text]
                .joinToString { it.text }
        // 42 seconds, or a little more if the clock moved while the test ran.
        assertTrue(Regex("Voice chat · 00:4[2-9]").matches(subtitle), subtitle)
        compose.onNode(hasText("Connecting…")).assertDoesNotExist()
    }

    @Test
    fun `no call and a failed call show the title alone`() {
        val idle = VoiceState.preview(phase = CallConnectionState.Idle)
        val failed = VoiceState.preview(phase = CallConnectionState.Failed, connectedAt = 1L)

        compose.setContent {
            VoiceTopBar(state = idle)
            VoiceTopBar(state = failed)
        }

        compose.onAllNodes(hasText("Assistant")).fetchSemanticsNodes().let {
            assertTrue(it.size == 2, "two titles, found ${it.size}")
        }
        compose.onNode(hasText("Voice chat", substring = true)).assertDoesNotExist()
        compose.onNode(hasText("Connecting…")).assertDoesNotExist()
    }

    @Test
    fun `a title replaces Assistant`() {
        val state = VoiceState.preview(phase = CallConnectionState.Connecting, connectedAt = null)

        compose.setContent { VoiceTopBar(state = state, title = "Juno") }

        compose.onNode(hasText("Juno")).assertExists()
        compose.onNode(hasText("Assistant")).assertDoesNotExist()
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}
