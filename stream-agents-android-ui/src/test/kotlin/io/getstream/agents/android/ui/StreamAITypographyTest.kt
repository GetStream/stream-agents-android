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
import androidx.compose.material3.Typography
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The user bubble and the empty state take an app's font from the [StreamAITheme] typography. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StreamAITypographyTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val serif =
        Typography(
            bodyLarge = TextStyle(fontFamily = FontFamily.Serif, fontSize = 30.sp),
            titleMedium = TextStyle(fontFamily = FontFamily.Serif, fontSize = 30.sp),
        )

    @Test
    fun theUserBubbleAndTheEmptyStateUseTheThemeFontAtTheDesignSize() {
        compose.setContent {
            StreamAITheme(typography = serif) {
                DefaultUserMessage(
                    UserMessageParams(AIMessage(id = "u1", role = MessageRole.User, text = "Hi"))
                )
                DefaultSessionEmptyState()
            }
        }

        listOf("Hi" to 16, "How can I help?" to 18, "Ask anything to start the conversation" to 16)
            .forEach { (text, size) ->
                val style = styleOf(text)
                assertEquals(FontFamily.Serif, style.fontFamily, text)
                assertEquals(size.sp, style.fontSize, text)
            }
    }

    private fun styleOf(text: String): TextStyle {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
            it(results)
        }
        return results.single().layoutInput.style
    }
}
