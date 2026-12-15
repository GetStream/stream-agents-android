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

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The reasoning header is a 48 dp button that keeps the panel's spacing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReasoningHeaderTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theHeaderIsA48dpButtonAndTheProseStillSits8dpBelowItsLine() {
        val reasoning = MessagePart.Reasoning(id = "r1", text = "Weighing the options")
        compose.setContent {
            StreamAITheme {
                AIMessageItem(
                    AssistantMessageParams(
                        AIMessage(
                            id = "a1",
                            role = MessageRole.Assistant,
                            parts = listOf(reasoning),
                        )
                    )
                )
            }
        }

        val header =
            compose.onNode(
                hasText("Thought") and
                    hasClickAction() and
                    SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
            )
        header.assertHeightIsAtLeast(48.dp)
        header.performClick()

        val label = compose.onNode(hasText("Thought"), useUnmergedTree = true)
        val prose = compose.onNode(hasText("Weighing the options"), useUnmergedTree = true)
        // 8 dp between the header and the panel, then the panel's own 4 dp inset.
        assertEquals(
            12f,
            (prose.getUnclippedBoundsInRoot().top - label.getUnclippedBoundsInRoot().bottom).value,
            absoluteTolerance = 1f,
        )
    }
}
