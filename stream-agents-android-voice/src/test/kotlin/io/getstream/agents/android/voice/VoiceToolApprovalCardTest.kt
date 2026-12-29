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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The card a tool call waiting on the person shows during a voice call. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
// Real text metrics: the legacy graphics measure text far from what a device does.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceToolApprovalCardTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `the default decline reads Don't Allow`() {
        val decisions = mutableListOf<Boolean>()

        compose.setContent {
            VoiceToolApprovalCard(
                approval = VoiceToolApproval(title = "Allow Weather to use your location?"),
                onDecide = { decisions += it },
            )
        }

        compose.onNode(hasText("Decline")).assertDoesNotExist()
        compose.onNode(hasText("Don't Allow") and hasClickAction()).performClick()
        compose.onNode(hasText("Allow") and hasClickAction()).performClick()
        compose.runOnIdle { assertEquals(listOf(false, true), decisions) }
    }

    @Test
    fun `an agent's own labels still win`() {
        compose.setContent {
            VoiceToolApprovalCard(
                approval =
                    VoiceToolApproval(
                        title = "Book the table?",
                        allowTitle = "Book it",
                        declineTitle = "Not now",
                    ),
                onDecide = {},
            )
        }

        compose.onNode(hasText("Book it") and hasClickAction()).assertExists()
        compose.onNode(hasText("Not now") and hasClickAction()).assertExists()
        compose.onNode(hasText("Don't Allow")).assertDoesNotExist()
        compose.onNode(hasText("Allow")).assertDoesNotExist()
    }

    @Test
    fun `what the call sends still shows`() {
        compose.setContent {
            VoiceToolApprovalCard(
                approval =
                    VoiceToolApproval(
                        title = "Check the weather?",
                        message = "The agent needs your location to check the forecast.",
                        arguments = """{"city":"Amsterdam"}""",
                    ),
                onDecide = {},
            )
        }

        compose
            .onNode(hasText("The agent needs your location to check the forecast."))
            .assertExists()
        compose.onNode(hasText("What it sends")).assertExists()
        compose.onNode(hasText("Amsterdam", substring = true)).assertExists()
    }

    @Test
    fun `while the decision is sent neither button can be pressed`() {
        compose.setContent {
            VoiceToolApprovalCard(
                approval =
                    VoiceToolApproval(
                        title = "Allow Weather to use your location?",
                        isSending = true,
                    ),
                onDecide = {},
            )
        }

        compose.onNode(hasText("Don't Allow") and hasClickAction()).assertIsNotEnabled()
        compose.onNode(hasText("Allow") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun `both buttons share the width`() {
        compose.setContent {
            VoiceToolApprovalCard(
                approval = VoiceToolApproval(title = "Allow Weather to use your location?"),
                onDecide = {},
            )
        }

        val decline =
            compose.onNode(hasText("Don't Allow") and hasClickAction()).getUnclippedBoundsInRoot()
        val allow = compose.onNode(hasText("Allow") and hasClickAction()).getUnclippedBoundsInRoot()
        val declineWidth = (decline.right - decline.left).value
        val allowWidth = (allow.right - allow.left).value
        assertTrue(declineWidth > 0f, "the decline button has a width")
        assertEquals(declineWidth, allowWidth, absoluteTolerance = 1f)
        // Side by side, 8 dp apart, decline first.
        assertEquals(decline.right.value + 8f, allow.left.value, absoluteTolerance = 1f)
        // 40 dp to the eye.
        assertEquals(40f, (allow.bottom - allow.top).value, absoluteTolerance = 1f)
    }

    @Test
    fun `a long title wraps rather than being cut`() {
        val title = "Send the refund to the customer's bank account"
        compose.setContent {
            Box(Modifier.width(300.dp)) {
                VoiceToolApprovalCard(approval = VoiceToolApproval(title = title), onDecide = {})
            }
        }

        val results = mutableListOf<TextLayoutResult>()
        compose
            .onNode(hasText(title), useUnmergedTree = true)
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(results)
        val layout = results.single()
        assertTrue(layout.lineCount > 1, "the title is on ${layout.lineCount} line")
        assertFalse(layout.didOverflowHeight, "the title is cut")
        assertEquals(title.length, layout.getLineEnd(layout.lineCount - 1))
    }
}
