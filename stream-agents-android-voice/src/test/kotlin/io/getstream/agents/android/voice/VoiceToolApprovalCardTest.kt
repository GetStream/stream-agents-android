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
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The card a tool call waiting on the person shows during a voice call. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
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
}
