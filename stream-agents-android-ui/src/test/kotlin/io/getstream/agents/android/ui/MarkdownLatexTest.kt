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

import androidx.compose.material3.Typography
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class MarkdownLatexTest {

    @Test
    fun parsesBlockAndInlineLatexWhilePreservingMarkdown() {
        val input =
            """
                ### Quadratic Formula

                For ${'$'}ax^2 + bx + c = 0${'$'} with \(a \neq 0\):

                ${'$'}${'$'}
                x = \frac{-b \pm \sqrt{b^2 - 4ac}}{2a}
                ${'$'}${'$'}

                Where ${'$'}\Delta = b^2 - 4ac${'$'}.
            """
                .trimIndent()

        val segments = parseMarkdownWithLatex(input)
        assertEquals(3, segments.size)

        val first = assertIs<MarkdownSegment.Markdown>(segments[0])
        assertTrue(first.text.contains("### Quadratic Formula"))
        assertTrue(first.text.contains("ax²"))
        assertTrue(first.text.contains("a ≠ 0"))

        val math = assertIs<MarkdownSegment.LatexBlock>(segments[1])
        assertEquals("""x = \frac{-b \pm \sqrt{b^2 - 4ac}}{2a}""", math.expression)

        val last = assertIs<MarkdownSegment.Markdown>(segments[2])
        assertTrue(last.text.contains("Δ = b²"))
    }

    @Test
    fun preservesCodeBlocksAndCurrencyAmounts() {
        val input =
            """
                The price is ${'$'}42 and ${'$'}19.99.

                ```kotlin
                val price = "${'$'}amount"
                val block = "${'$'}${'$'}x^2${'$'}${'$'}"
                ```

                And inline code `${'$'}E = mc^2${'$'}` stays literal.
            """
                .trimIndent()

        val segments = parseMarkdownWithLatex(input)
        assertEquals(1, segments.size)
        val md = assertIs<MarkdownSegment.Markdown>(segments[0])
        assertTrue(md.text.contains("${'$'}42"))
        assertTrue(md.text.contains("${'$'}19.99"))
        assertTrue(md.text.contains("val block = \"${'$'}${'$'}x^2${'$'}${'$'}\""))
        assertTrue(md.text.contains("`${'$'}E = mc^2${'$'}`"))
    }

    @Test
    fun parsesBracketDisplayMathAndAstStructures() {
        val segments =
            parseMarkdownWithLatex(
                """Solve \[\sum_{i=1}^{n} \frac{1}{i^2} = \frac{\pi^2}{6}\] now."""
            )
        assertEquals(3, segments.size)
        val block = assertIs<MarkdownSegment.LatexBlock>(segments[1])
        val ast = parseLatexAst(block.expression)

        val bigOp = assertIs<MathNode.BigOp>(ast[0])
        assertEquals("∑", bigOp.symbol)
        assertTrue(ast.any { it is MathNode.Fraction })

        val quad = parseLatexAst("""\frac{-b \pm \sqrt{b^2 - 4ac}}{2a}""")
        val frac = assertIs<MathNode.Fraction>(quad[0])
        val leadingMinus = assertIs<MathNode.TextRun>(frac.numerator[0])
        assertEquals("−", leadingMinus.text)
    }

    private fun onlyMarkdown(input: String): String =
        assertIs<MarkdownSegment.Markdown>(parseMarkdownWithLatex(input).single()).text

    @Test
    fun aStrayBacktickDoesNotOpenCodeThatSwallowsALaterFence() {
        val text = onlyMarkdown("A lone ` here, then \$a^2\$\n```\nval s = \"\$A\$B\"\n```")
        assertTrue(text.contains("then a²"), text)
        assertTrue(text.contains("```\nval s = \"\$A\$B\"\n```"), text)
    }

    @Test
    fun keepsATildeFenceVerbatim() {
        val text = onlyMarkdown("~~~\nval s = \"\$A\$B\" + \\(x\\)\n~~~\nThen \$x^2\$.")
        assertTrue(text.contains("val s = \"\$A\$B\" + \\(x\\)"), text)
        assertTrue(text.contains("Then x²."), text)
    }

    @Test
    fun doubleBacktickCodeMayHoldASingleBacktick() {
        val text = onlyMarkdown("Type `` \$A\$`B `` and \$x^2\$")
        assertTrue(text.contains("`` \$A\$`B ``"), text)
        assertTrue(text.contains("and x²"), text)
    }

    @Test
    fun inlineCodeDoesNotCrossABlankLine() {
        val text = onlyMarkdown("An open ` tick\n\nthen \$x^2\$ and a `\$y\$`")
        assertTrue(text.contains("then x² and"), text)
        assertTrue(text.contains("`\$y\$`"), text)
    }

    @Test
    fun threeBackticksInsideALineAreNotAFence() {
        val text = onlyMarkdown("Type ``` to open a block, then \$x^2\$")
        assertTrue(text.contains("then x²"), text)
    }

    @Test
    fun keepsIndentedCodeVerbatimButNotAnIndentedListParagraph() {
        val code =
            onlyMarkdown("Example:\n\n    val s = \"\$A\$B\"\n\tval t = \\(x\\)\n\nDone \$x^2\$.")
        assertTrue(code.contains("    val s = \"\$A\$B\"\n\tval t = \\(x\\)"), code)
        assertTrue(code.contains("Done x²."), code)

        val list = onlyMarkdown("- item\n\n    more \$x^2\$")
        assertTrue(list.contains("more x²"), list)
        val paragraph = onlyMarkdown("A line\n    and \$x^2\$")
        assertTrue(paragraph.contains("and x²"), paragraph)
    }

    @Test
    fun keepsAFenceInAListItemVerbatim() {
        val text =
            onlyMarkdown("1. Step\n\n    ```\n    val s = \"\$A\$B\"\n    ```\n\nThen \$x^2\$")
        assertTrue(text.contains("val s = \"\$A\$B\""), text)
        assertTrue(text.contains("Then x²"), text)
    }

    @Test
    fun aFenceStillStreamingInStaysCode() {
        for (fence in listOf("```kotlin", "~~~")) {
            val input = "Here \$x^2\$:\n$fence\nval s = \"\$A\$B\"\nval t = \\(x\\)"
            val text = onlyMarkdown(input)
            assertTrue(text.endsWith("$fence\nval s = \"\$A\$B\"\nval t = \\(x\\)"), text)
            assertTrue(text.startsWith("Here x²:"), text)
        }
        // A closing fence must be the same character, at least as long.
        val text = onlyMarkdown("````\n```\n\$A\$B\n~~~~\n\$C\$D")
        assertTrue(text.contains("\$A\$B") && text.contains("\$C\$D"), text)
    }

    @Test
    fun mathOutsideCodeStillRenders() {
        val segments =
            parseMarkdownWithLatex(
                "Use `code` with \$x^2\$ and \\(a \\neq 0\\)\n\$\$\ny = mx\n\$\$\n"
            )
        val first = assertIs<MarkdownSegment.Markdown>(segments[0])
        assertTrue(first.text.contains("Use `code` with x² and a ≠ 0"), first.text)
        assertEquals("y = mx", assertIs<MarkdownSegment.LatexBlock>(segments[1]).expression)
    }

    @Test
    fun inlineMarkdownPairsBacktickRunsOfTheSameLength() {
        val code = SpanStyle(fontFamily = FontFamily.Monospace)
        val styled = inlineMarkdown("Run `` a`b `` and ``x` y`", code, SpanStyle())
        assertEquals("Run a`b and ``x y", styled.text)
        val spans =
            styled.spanStyles
                .filter { it.item.fontFamily == FontFamily.Monospace }
                .map { styled.text.substring(it.start, it.end) }
        assertEquals(listOf("a`b", " y"), spans)
    }

    @Test
    fun headingsAndTextFollowTheChatTypeScale() {
        val typography = chatMarkdownTypography(Typography())

        assertSize(18, 24, typography.displayLarge)
        assertEquals(FontWeight.SemiBold, typography.displayLarge.fontWeight)
        assertSize(16, 20, typography.displayMedium)
        assertEquals(FontWeight.SemiBold, typography.displayMedium.fontWeight)
        listOf(
                typography.displaySmall,
                typography.headlineMedium,
                typography.headlineSmall,
                typography.titleLarge,
            )
            .forEach { heading ->
                assertSize(14, 20, heading)
                assertEquals(FontWeight.SemiBold, heading.fontWeight)
            }
        assertSize(16, 20, typography.bodyLarge)
    }

    private fun assertSize(fontSize: Int, lineHeight: Int, style: TextStyle) {
        assertEquals(fontSize.sp, style.fontSize)
        assertEquals(lineHeight.sp, style.lineHeight)
        assertEquals(0.sp, style.letterSpacing)
    }

    @Test
    fun nestedListsChangeBulletUntilTheThirdLevel() {
        assertEquals("\u2022 ", listBullet(0))
        assertEquals("\u25E6 ", listBullet(1))
        assertEquals("\u2043 ", listBullet(2))
        assertEquals("\u2043 ", listBullet(5))
    }
}
