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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Open chat and the waiting line on the call screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceScreenOpenChatTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    // The glow draws on every frame and the header ticks each second; neither is under test.
    private val quiet =
        object : VoiceComponentFactory {
            @Composable override fun TopBar(params: VoiceTopBarParams) = Unit

            @Composable override fun Indicator(params: VoiceIndicatorParams) = Unit
        }

    @Test
    fun `the waiting line shows only with a way to the chat and something waiting`() {
        val waiting =
            VoiceState.preview(phase = CallConnectionState.Listening, hasWaitingInChat = true)
        val nothing = VoiceState.preview(phase = CallConnectionState.Listening)

        compose.setContent {
            VoiceScreen(state = waiting, componentFactory = quiet)
            VoiceScreen(state = nothing, componentFactory = quiet, onOpenChat = {})
        }
        compose.onNode(hasText(WAITING)).assertDoesNotExist()
        compose.onNode(hasContentDescription("Open chat")).assertExists()
    }

    @Test
    fun `with a way to the chat and something waiting, the waiting line shows`() {
        val state =
            VoiceState.preview(phase = CallConnectionState.Listening, hasWaitingInChat = true)

        compose.setContent { VoiceScreen(state = state, componentFactory = quiet, onOpenChat = {}) }

        compose.onNode(hasText(WAITING)).assertExists()
    }

    @Test
    fun `tapping the waiting line opens the chat`() {
        val state =
            VoiceState.preview(phase = CallConnectionState.Listening, hasWaitingInChat = true)
        var opened = 0

        compose.setContent {
            VoiceScreen(state = state, componentFactory = quiet, onOpenChat = { opened++ })
        }
        compose.onNode(hasText(WAITING)).performClick()

        assertEquals(1, opened)
        assertFalse(state.hasWaitingInChat.value)
        compose.onNode(hasText(WAITING)).assertDoesNotExist()
    }

    @Test
    fun `a factory's WaitingCaption replaces the line`() {
        val state =
            VoiceState.preview(phase = CallConnectionState.Listening, hasWaitingInChat = true)
        val factory =
            object : VoiceComponentFactory by quiet {
                @Composable
                override fun WaitingCaption(params: VoiceWaitingCaptionParams) {
                    Text("Look at the chat")
                }
            }

        compose.setContent {
            VoiceScreen(state = state, componentFactory = factory, onOpenChat = {})
        }

        compose.onNode(hasText("Look at the chat")).assertExists()
        compose.onNode(hasText(WAITING)).assertDoesNotExist()
    }

    @Test
    fun `controls params made the old way have no Open chat`() {
        val state =
            VoiceState.preview(phase = CallConnectionState.Listening, hasWaitingInChat = true)
        val params = VoiceControlsParams(state, {})

        compose.setContent { VoiceComponentFactory.Default.Controls(params) }

        assertNull(params.onOpenChat)
        compose.onNode(hasContentDescription("Hang up")).assertExists()
        compose.onNode(hasContentDescription("Open chat")).assertDoesNotExist()
    }

    @Test
    fun `calls written before Open chat still compile and draw no way to the chat`() {
        val state =
            VoiceState.preview(phase = CallConnectionState.Listening, hasWaitingInChat = true)

        compose.setContent {
            VoiceControls(state, {})
            VoiceScreen(state, componentFactory = quiet)
        }

        compose.onNode(hasContentDescription("Open chat")).assertDoesNotExist()
        compose.onNode(hasText(WAITING)).assertDoesNotExist()
    }

    private companion object {
        const val WAITING = "I've put something in the chat"
    }
}
