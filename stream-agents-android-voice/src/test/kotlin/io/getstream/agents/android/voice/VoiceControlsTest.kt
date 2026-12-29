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
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The call controls: Talk, mute, Open chat with its dot, and hang up. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceControlsTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `without a way to the chat there is no Open chat button`() {
        val state = VoiceState.preview(phase = CallConnectionState.Listening)

        compose.setContent { VoiceControls(state = state, onStart = {}) }

        compose.onNodeWithContentDescription("Hang up").assertExists()
        compose.onNodeWithContentDescription("Open chat").assertDoesNotExist()
    }

    @Test
    fun `Open chat is disabled until the call is joined`() {
        val connecting =
            VoiceState.preview(phase = CallConnectionState.Connecting, isCallJoined = false)
        val joined = VoiceState.preview(phase = CallConnectionState.Listening)

        compose.setContent {
            VoiceControls(state = connecting, onStart = {}, onOpenChat = {})
            VoiceControls(state = joined, onStart = {}, onOpenChat = {})
        }

        val buttons = compose.onAllNodes(hasContentDescription("Open chat"))
        buttons[0].assertIsNotEnabled()
        buttons[1].assertIsEnabled()
    }

    @Test
    fun `tapping Open chat opens the chat and clears the dot`() {
        val state =
            VoiceState.preview(phase = CallConnectionState.Listening, hasWaitingInChat = true)
        var opened = 0

        compose.setContent { VoiceControls(state = state, onStart = {}, onOpenChat = { opened++ }) }
        compose.onNodeWithContentDescription("Open chat").performClick()

        assertEquals(1, opened)
        assertFalse(state.hasWaitingInChat.value)
        compose
            .onNodeWithContentDescription("Open chat")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }

    @Test
    fun `the dot shows while something waits in the chat`() {
        val waiting =
            VoiceState.preview(phase = CallConnectionState.Listening, hasWaitingInChat = true)
        val nothing = VoiceState.preview(phase = CallConnectionState.Listening)

        compose.setContent {
            VoiceControls(state = waiting, onStart = {}, onOpenChat = {})
            VoiceControls(state = nothing, onStart = {}, onOpenChat = {})
        }

        val buttons = compose.onAllNodes(hasContentDescription("Open chat"))
        buttons[0].assert(
            SemanticsMatcher.expectValue(
                SemanticsProperties.StateDescription,
                "I've put something in the chat",
            )
        )
        buttons[1].assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.StateDescription))
    }

    @Test
    fun `muted shows the unmute action`() {
        val state = VoiceState.preview(phase = CallConnectionState.Listening, isMuted = true)

        compose.setContent { VoiceControls(state = state, onStart = {}) }
        compose.onNodeWithContentDescription("Unmute").performClick()

        compose.onNodeWithContentDescription("Mute").assertExists()
        assertFalse(state.isMuted.value)
    }

    @Test
    fun `idle shows Talk`() {
        val state = VoiceState.preview(phase = CallConnectionState.Idle)
        var started = 0

        compose.setContent {
            VoiceControls(state = state, onStart = { started++ }, onOpenChat = {})
        }
        compose.onNode(hasText("Talk")).performClick()

        assertEquals(1, started)
        compose.onNodeWithContentDescription("Hang up").assertDoesNotExist()
        compose.onNodeWithContentDescription("Open chat").assertDoesNotExist()
    }
}
