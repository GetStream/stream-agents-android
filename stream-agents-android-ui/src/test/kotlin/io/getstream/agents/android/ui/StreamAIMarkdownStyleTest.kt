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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.MarkdownTypography
import kotlin.test.assertEquals
import kotlin.test.assertTrue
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
    private val body = TextStyle(fontSize = 16.sp, lineHeight = 24.sp, letterSpacing = 0.5.sp)

    @Test
    fun unsetValuesKeepTheDefaults() {
        val style = StreamAIMarkdownStyle()

        assertEquals(scheme.onSurface, replyTextColor(style, scheme))
        assertEquals(fill, inlineCodeFill(style, fill))
        assertEquals(body, replyBodyStyle(body, style))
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
        val set = TextStyle(color = teal, fontSize = 18.sp)

        assertEquals(
            body.merge(set).copy(color = pink),
            replyBodyStyle(body, StreamAIMarkdownStyle(textColor = pink, textStyle = set)),
        )
        assertEquals(body.merge(set), replyBodyStyle(body, StreamAIMarkdownStyle(textStyle = set)))
    }

    @Test
    fun aPartialTextStyleKeepsTheFieldsItLeavesUnset() {
        val style = StreamAIMarkdownStyle(textStyle = TextStyle(fontSize = 18.sp))

        val merged = replyBodyStyle(body, style)

        assertEquals(18.sp, merged.fontSize)
        assertEquals(24.sp, merged.lineHeight)
        assertEquals(0.5.sp, merged.letterSpacing)
    }

    @Test
    fun reasoningInlineCodeWithOnlyAColorStaysMonospace() {
        val span = reasoningCodeStyle(TextStyle(color = teal), fill)

        assertEquals(teal, span.color)
        assertEquals(FontFamily.Monospace, span.fontFamily)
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
    }

    @Test
    fun aBodyStyleReachesTheBodySlotsLinksAndInlineCodeOnly() {
        val set = TextStyle(fontFamily = FontFamily.Serif, fontSize = 30.sp)
        val (defaults, styled) = typographies(StreamAIMarkdownStyle(textStyle = set))

        assertKeepsTheRest(defaults, styled)
        assertEquals(defaults.text.merge(set), styled.text)
        listOf(styled.paragraph, styled.ordered, styled.bullet, styled.list).forEach {
            assertEquals(styled.text, it)
        }
        assertEquals(defaults.quote.merge(set), styled.quote)
        assertEquals(FontStyle.Italic, styled.quote.fontStyle)
        assertEquals(styled.text.copy(fontFamily = FontFamily.Monospace), styled.inlineCode)
        assertLinksFollowTheBody(styled)
        assertEquals(30.sp, styled.textLink.style?.fontSize)
    }

    @Test
    fun anInlineCodeStyleChangesInlineCodeOnly() {
        val code = TextStyle(color = teal)
        val (defaults, styled) = typographies(StreamAIMarkdownStyle(inlineCodeStyle = code))

        assertKeepsTheRest(defaults, styled)
        assertEquals(defaults.text, styled.text)
        assertEquals(defaults.paragraph, styled.paragraph)
        assertEquals(defaults.quote, styled.quote)
        assertEquals(defaults.textLink, styled.textLink)
        assertEquals(defaults.inlineCode.merge(code), styled.inlineCode)
        assertEquals(FontFamily.Monospace, styled.inlineCode.fontFamily)
        assertEquals(teal, styled.inlineCode.color)
    }

    @Test
    fun aBodyAndAnInlineCodeStyleBothApply() {
        val set = TextStyle(fontSize = 20.sp)
        val code = TextStyle(fontWeight = FontWeight.Medium)
        val (defaults, styled) =
            typographies(StreamAIMarkdownStyle(textStyle = set, inlineCodeStyle = code))

        assertKeepsTheRest(defaults, styled)
        assertEquals(defaults.text.merge(set), styled.text)
        assertEquals(
            styled.text.copy(fontFamily = FontFamily.Monospace).merge(code),
            styled.inlineCode,
        )
        assertLinksFollowTheBody(styled)
    }

    @Test
    fun aTextColorAloneColorsTheBodySlots() {
        val (defaults, styled) = typographies(StreamAIMarkdownStyle(textColor = pink))

        assertKeepsTheRest(defaults, styled, color = pink)
        assertEquals(defaults.text.copy(color = pink), styled.text)
        assertEquals(defaults.quote.copy(color = pink), styled.quote)
        assertEquals(pink, styled.inlineCode.color)
        assertEquals(defaults.textLink, styled.textLink)
    }

    @Test
    fun aTextColorWinsOverAColorInTheAppsTypography() {
        val tealText = TextStyle(color = teal, fontSize = 16.sp)
        val colored =
            Typography(displayLarge = tealText, bodyLarge = tealText, bodyMedium = tealText)
        val (_, styled) = typographies(StreamAIMarkdownStyle(textColor = pink), colored)

        assertEquals(pink, styled.text.color)
        assertEquals(pink, styled.paragraph.color)
        assertEquals(pink, styled.h1.color)
        assertEquals(pink, styled.code.color)
        assertEquals(pink, styled.table.color)
    }

    @Test
    fun aReplyIsDrawnWithTheBodyStyleAndTheTextColor() {
        val reply = "A plain reply"
        val style =
            StreamAIMarkdownStyle(
                textColor = pink,
                textStyle = TextStyle(color = teal, fontFamily = FontFamily.Serif, fontSize = 30.sp),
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

    @Test
    fun anEmSizeBecomesSpAgainstEachSlotsOwnSize() {
        val style = StreamAIMarkdownStyle(textStyle = TextStyle(fontSize = 1.5.em))

        assertEquals(24.sp, replyBodyStyle(body, style).fontSize)
        val (defaults, styled) = typographies(style)
        listOf(
                defaults.text to styled.text,
                defaults.quote to styled.quote,
                defaults.paragraph to styled.paragraph,
                defaults.ordered to styled.ordered,
                defaults.bullet to styled.bullet,
                defaults.list to styled.list,
            )
            .forEach { (slot, set) -> assertEquals((slot.fontSize.value * 1.5f).sp, set.fontSize) }
    }

    @Test
    fun aQuoteDrawsWithAnEmBodySize() {
        val quoted = "A quoted line"
        showReply(
            "> $quoted\n\nAfter the quote",
            StreamAIMarkdownStyle(textStyle = TextStyle(fontSize = 1.1.em)),
        )

        val size = styleOf(quoted).fontSize
        assertTrue(size.isSp, "the quote is drawn at $size")
    }

    @Test
    fun aBlockFormulaTakesTheTextColor() {
        showReply("Before\n\n$$\nQ\n$$\n\nAfter", StreamAIMarkdownStyle(textColor = pink), "Q")

        assertEquals(pink, styleOf("Q").color)
    }

    private fun showReply(reply: String, style: StreamAIMarkdownStyle, awaited: String = "After") {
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
                .onAllNodes(hasText(awaited, substring = true), useUnmergedTree = true)
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        compose.waitForIdle()
    }

    private fun typographies(
        style: StreamAIMarkdownStyle,
        typography: Typography = Typography(),
    ): Pair<MarkdownTypography, MarkdownTypography> {
        var defaults: MarkdownTypography? = null
        var styled: MarkdownTypography? = null
        compose.setContent {
            MaterialTheme(typography = typography) {
                defaults = markdownTypography()
                styled = replyTypography(style)
            }
        }
        compose.waitForIdle()
        return defaults!! to styled!!
    }

    /** Headings, block code and tables are the defaults, in [color] when it is set. */
    private fun assertKeepsTheRest(
        defaults: MarkdownTypography,
        styled: MarkdownTypography,
        color: Color = Color.Unspecified,
    ) {
        fun TextStyle.inColor() = if (color == Color.Unspecified) this else copy(color = color)
        assertEquals(defaults.h1.inColor(), styled.h1)
        assertEquals(defaults.h2.inColor(), styled.h2)
        assertEquals(defaults.h3.inColor(), styled.h3)
        assertEquals(defaults.h4.inColor(), styled.h4)
        assertEquals(defaults.h5.inColor(), styled.h5)
        assertEquals(defaults.h6.inColor(), styled.h6)
        assertEquals(defaults.code.inColor(), styled.code)
        assertEquals(defaults.table.inColor(), styled.table)
    }

    private fun assertLinksFollowTheBody(styled: MarkdownTypography) {
        val link =
            styled.text.copy(
                color = Color.Unspecified,
                fontWeight = FontWeight.Bold,
                textDecoration = TextDecoration.Underline,
            )
        assertEquals(link.toSpanStyle(), styled.textLink.style)
    }

    private fun styleOf(text: String): TextStyle {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNode(hasText(text), useUnmergedTree = true).performSemanticsAction(
            SemanticsActions.GetTextLayoutResult
        ) {
            it(results)
        }
        return results.single().layoutInput.style
    }
}
