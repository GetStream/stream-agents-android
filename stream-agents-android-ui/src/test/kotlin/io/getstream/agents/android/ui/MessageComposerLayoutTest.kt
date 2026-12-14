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

package io.getstream.agents.android.ui

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityOptionsCompat
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Which controls the composer field shows as it is idle, typed into, and busy. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageComposerLayoutTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private fun showComposer(
        status: ThinkingStatus = ThinkingStatus.Idle,
        trailing: Boolean = false,
    ) {
        val state = AgentSessionState.preview(messages = emptyList(), status = status, reply = null)
        compose.setContent {
            StreamAITheme {
                MessageComposer(
                    state = state,
                    trailingActions =
                        if (trailing) {
                            { Box(Modifier.size(32.dp).testTag(TrailingTag)) }
                        } else {
                            null
                        },
                )
            }
        }
    }

    @Test
    fun idleShowsNoSendButtonAndAnEnabledAttachButton() {
        showComposer()

        compose.onNodeWithContentDescription(SendMessage).assertDoesNotExist()
        compose.onNodeWithContentDescription(AttachPhoto).assertIsEnabled()
    }

    @Test
    fun typingShowsTheSendButton() {
        showComposer()

        compose.onNode(hasSetTextAction()).performTextInput("hi")

        compose.onNodeWithContentDescription(SendMessage).assertIsDisplayed()
    }

    @Test
    fun busyShowsStopAndKeepsAttachEnabled() {
        showComposer(status = ThinkingStatus.Thinking())

        compose.onNodeWithContentDescription(StopGenerating).assertIsDisplayed()
        compose.onNodeWithContentDescription(AttachPhoto).assertIsEnabled()
    }

    @Test
    fun trailingActionsShowWhileIdleAndGiveWayToSend() {
        showComposer(trailing = true)

        compose.onNodeWithTag(TrailingTag).assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("hi")
        compose.onNodeWithTag(TrailingTag).assertDoesNotExist()
        compose.onNodeWithContentDescription(SendMessage).assertIsDisplayed()
    }

    @Test
    fun textFieldKeepsFocusWhenTheFieldStacks() {
        showComposer()

        val field = compose.onNode(hasSetTextAction())
        field.performClick()
        field.performTextInput("h")

        field.assertIsFocused()
    }

    @Test
    fun aShortSpaceKeepsTheFocusedTextVisible() {
        val state =
            AgentSessionState.preview(
                messages = emptyList(),
                status = ThinkingStatus.Idle,
                reply = null,
            )
        compose.setContent {
            StreamAITheme { Box(Modifier.height(60.dp)) { MessageComposer(state = state) } }
        }

        val field = compose.onNode(hasSetTextAction())
        field.performClick()
        field.performTextInput("hello")

        field.assertIsDisplayed()
        val bounds = field.getBoundsInRoot()
        assertTrue(bounds.bottom > bounds.top, "field bounds $bounds")
        assertTrue(bounds.top >= 0.dp && bounds.bottom <= 60.dp, "field bounds $bounds")
    }

    @Test
    fun newPhotosScrollALongDraftBackToThem() {
        val state =
            AgentSessionState.preview(
                messages = emptyList(),
                status = ThinkingStatus.Idle,
                reply = null,
            )
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides PickedPhotos) {
                StreamAITheme { MessageComposer(state = state) }
            }
        }

        val field = compose.onNode(hasSetTextAction())
        field.performClick()
        // Far taller than the composer's cap, with the caret, and so the scroll, at its end.
        field.performTextInput(List(20) { "Line $it" }.joinToString("\n"))
        compose.onNodeWithContentDescription(AttachPhoto).performClick()

        compose.onNodeWithContentDescription(AttachedPhoto).assertIsDisplayed()
    }

    /** Answers every photo pick with one photo. */
    private object PickedPhotos : ActivityResultRegistryOwner {
        override val activityResultRegistry: ActivityResultRegistry =
            object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?,
                ) {
                    dispatchResult(requestCode, listOf(Uri.parse("content://photos/1")))
                }
            }
    }

    private companion object {
        const val SendMessage = "Send message"
        const val AttachPhoto = "Attach photo"
        const val AttachedPhoto = "Attached photo"
        const val StopGenerating = "Stop generating"
        const val TrailingTag = "trailing"
    }
}
