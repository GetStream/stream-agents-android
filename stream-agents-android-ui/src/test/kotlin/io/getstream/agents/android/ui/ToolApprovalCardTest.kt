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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What [ToolApprovalCard] shows of the call it asks about, in a real composition. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ToolApprovalCardTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun showsWhatTheCallSendsInFullWhenShortAndFoldedWhenLong() {
        var arguments by mutableStateOf<String?>("""{"city":"Amsterdam"}""")
        compose.setContent {
            ToolApprovalCard(
                approval = ToolApproval(id = "c1", title = "Book a trip?", arguments = arguments),
                onDecide = {},
            )
        }

        val short = "{\n  \"city\": \"Amsterdam\"\n}"
        compose.onNodeWithText(short).assertIsDisplayed()
        compose.onNode(hasText("What it sends") and hasClickAction()).assertDoesNotExist()

        val items = (0 until 10).joinToString(",") { "\"item $it\"" }
        arguments = """{"items":[$items]}"""
        compose.waitForIdle()
        compose.onNodeWithText("\"item 0\"", substring = true).assertDoesNotExist()
        compose.onNode(hasText("What it sends") and hasClickAction()).performClick()
        compose.onNodeWithText("\"item 0\"", substring = true).assertIsDisplayed()

        arguments = "{}"
        compose.waitForIdle()
        compose.onNodeWithText("What it sends").assertDoesNotExist()
    }
}
