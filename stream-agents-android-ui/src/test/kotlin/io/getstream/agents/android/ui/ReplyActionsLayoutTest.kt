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
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The reply buttons' touch targets fill the row edge to edge without overlapping. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ReplyActionsLayoutTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun eachButtonTakesA40By48dpTargetNextToTheOne() {
        compose.setContent {
            StreamAITheme {
                ReplyActionsRow(
                    message = AIMessage(id = "a1", role = MessageRole.Assistant, text = "Answer"),
                    onRate = {},
                    onRegenerate = {},
                )
            }
        }

        val bounds =
            listOf("Copy", "Share", "Regenerate", "Good response", "Bad response").map {
                compose
                    .onNode(hasContentDescription(it) and hasClickAction())
                    .getUnclippedBoundsInRoot()
            }
        bounds.forEach {
            assertEquals(40f, it.width.value, absoluteTolerance = 0.5f)
            assertEquals(48f, it.height.value, absoluteTolerance = 0.5f)
        }
        // A 32 dp button 4 dp into its target sits 8 dp before the row's leading edge.
        assertEquals(-12f, bounds.first().left.value, absoluteTolerance = 0.5f)
        bounds.zipWithNext().forEach { (left, right) ->
            assertEquals(left.right.value, right.left.value, absoluteTolerance = 0.5f)
        }
    }
}
