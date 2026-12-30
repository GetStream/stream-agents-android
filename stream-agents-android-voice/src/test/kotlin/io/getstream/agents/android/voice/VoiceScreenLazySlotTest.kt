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

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeUp
import io.getstream.agents.android.core.AgentEvent
import kotlin.test.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** An app's own tool calls and approval prompt drawn with a lazy list, on the call screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
// Real text metrics: the legacy graphics measure text far from what a device does.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceScreenLazySlotTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val decisions = mutableListOf<Boolean>()

    private val lazy =
        object : VoiceComponentFactory {
            @Composable
            override fun ToolCalls(params: VoiceToolCallsParams) {
                LazyColumn(modifier = params.modifier) {
                    items(params.toolCalls.size) { i -> Text(params.toolCalls[i].title) }
                }
            }

            @Composable
            override fun ToolApproval(params: VoiceToolApprovalParams) {
                LazyColumn(modifier = params.modifier) {
                    item { Text(params.approval.title) }
                    items(OPTIONS) { i -> Text("Option ${i + 1}") }
                    item { Text("Allow", modifier = Modifier.clickable { params.onDecide(true) }) }
                }
            }
        }

    @Before
    fun noAnimations() {
        // The glow's frame loop runs only while animations are on.
        Settings.Global.putFloat(
            compose.activity.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            0f,
        )
    }

    @Test
    fun `a lazy list in the approval slot shows and decides`() {
        show(approval = true)
        assertDecides()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun `in landscape a lazy list in the approval slot shows and decides`() {
        show(approval = true)
        assertDecides()
    }

    @Test
    fun `a lazy list in the tool calls slot shows`() {
        show(approval = false)
        compose.onNode(hasText("Look up order")).performScrollTo().assertIsDisplayed()
    }

    private fun assertDecides() {
        compose.onNode(hasText("Send the refund?")).assertIsDisplayed()
        // A swipe on the list, which has nothing to scroll, scrolls the screen to the list's end.
        compose.onNode(hasScrollToIndexAction()).performTouchInput { swipeUp() }
        compose.onNode(hasText("Allow") and hasClickAction()).assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(listOf(true), decisions) }
    }

    private fun show(approval: Boolean) {
        val state =
            VoiceState.preview(
                phase = CallConnectionState.Thinking,
                connectedAt = null,
                toolCalls =
                    listOf(
                        VoiceToolCall(
                            id = "c1",
                            title = "Look up order",
                            status = AgentEvent.ToolCallState.Status.InProgress,
                        )
                    ),
                pendingApproval =
                    if (approval) VoiceToolApproval(id = "call-1", title = "Send the refund?")
                    else null,
                onDecideTool = { _, allowed -> decisions += allowed },
            )
        // One slot is lazy at a time, so a failure names its slot.
        val factory =
            object : VoiceComponentFactory {
                @Composable
                override fun ToolCalls(params: VoiceToolCallsParams) {
                    if (approval) super.ToolCalls(params) else lazy.ToolCalls(params)
                }

                @Composable
                override fun ToolApproval(params: VoiceToolApprovalParams) {
                    lazy.ToolApproval(params)
                }
            }
        compose.setContent { VoiceScreen(state = state, componentFactory = factory) }
    }

    private companion object {
        const val OPTIONS = 3
    }
}
