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

@file:Suppress("MagicNumber")

package io.getstream.agents.android.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.sp
import kotlin.test.assertEquals
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A reply's Markdown text and inline code take the theme's [StreamAIMarkdownStyle]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StreamAIMarkdownStyleTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val scheme = StreamAIThemeDefaults.lightColorScheme()
    private val fill = Color(0xFFEEEEEE)
    private val pink = Color(0xFFD81B60)
    private val teal = Color(0xFF00897B)

    @Test
    fun unsetValuesKeepTheDefaults() {
        val style = StreamAIMarkdownStyle()

        assertEquals(scheme.onSurface, replyTextColor(style, scheme))
        assertEquals(fill, inlineCodeFill(style, fill))
        assertNull(replyTextStyle(style))
        assertEquals(
            SpanStyle(fontFamily = FontFamily.Monospace, background = fill),
            reasoningCodeStyle(style.inlineCodeStyle, fill),
        )
    }

    @Test
    fun aTextColorReplacesOnSurface() {
        assertEquals(pink, replyTextColor(StreamAIMarkdownStyle(textColor = pink), scheme))
    }

    @Test
    fun transparentInlineCodeBackgroundDrawsNoFill() {
        val style = StreamAIMarkdownStyle(inlineCodeBackground = Color.Transparent)

        assertEquals(Color.Transparent, inlineCodeFill(style, fill))
        assertEquals(
            Color.Transparent,
            reasoningCodeStyle(style.inlineCodeStyle, inlineCodeFill(style, fill)).background,
        )
    }

    @Test
    fun theTextColorWinsOverTheTextStylesColor() {
        val body = TextStyle(color = teal, fontSize = 18.sp)

        assertEquals(
            body.copy(color = pink),
            replyTextStyle(StreamAIMarkdownStyle(textColor = pink, textStyle = body)),
        )
        assertEquals(body, replyTextStyle(StreamAIMarkdownStyle(textStyle = body)))
    }

    @Test
    fun reasoningInlineCodeTakesTheStyleAtTheSizeOfTheTextAroundIt() {
        val code = TextStyle(color = teal, fontFamily = FontFamily.Serif, fontSize = 18.sp)

        val span = reasoningCodeStyle(code, fill)

        assertEquals(teal, span.color)
        assertEquals(FontFamily.Serif, span.fontFamily)
        assertEquals(TextUnit.Unspecified, span.fontSize)
        assertEquals(fill, span.background)
    }

    @Test
    fun theThemeProvidesItsMarkdownStyle() {
        val style = StreamAIMarkdownStyle(textColor = pink, inlineCodeBackground = fill)
        var provided: StreamAIMarkdownStyle? = null
        compose.setContent {
            StreamAITheme(markdown = style) { provided = LocalStreamAIMarkdownStyle.current }
        }
        compose.waitForIdle()

        assertEquals(style, provided)
    }

    @Test
    fun theDefaultStyleSetsNothing() {
        var themed: StreamAIMarkdownStyle? = null
        compose.setContent { StreamAITheme { themed = LocalStreamAIMarkdownStyle.current } }
        compose.waitForIdle()

        assertEquals(StreamAIMarkdownStyle(), themed)
        assertEquals(Color.Unspecified, themed?.textColor)
        assertNull(themed?.textStyle)
        assertNull(themed?.inlineCodeStyle)
        assertEquals(Color.Unspecified, themed?.inlineCodeBackground)
    }

    @Test
    fun aReplyIsDrawnWithTheBodyStyleAndTheTextColor() {
        val reply = "A plain reply"
        val style =
            StreamAIMarkdownStyle(
                textColor = pink,
                textStyle =
                    TextStyle(color = teal, fontFamily = FontFamily.Serif, fontSize = 30.sp),
            )
        compose.setContent {
            StreamAITheme(markdown = style) {
                AIMessageItem(
                    AssistantMessageParams(
                        AIMessage(id = "a1", role = MessageRole.Assistant, text = reply)
                    )
                )
            }
        }
        // The renderer reads the Markdown off the main thread.
        compose.waitUntil(timeoutMillis = 5_000) {
            compose
                .onAllNodes(hasText(reply), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        val drawn = styleOf(reply)
        assertEquals(FontFamily.Serif, drawn.fontFamily)
        assertEquals(30.sp, drawn.fontSize)
        assertEquals(pink, drawn.color)
    }

    private fun styleOf(text: String): TextStyle {
        val results = mutableListOf<TextLayoutResult>()
        compose
            .onNode(hasText(text), useUnmergedTree = true)
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
        return results.single().layoutInput.style
    }
}
