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

package io.getstream.agents.android.a2ui.generativeui

import androidx.activity.ComponentActivity
import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TimePickerColors
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.sp
import io.getstream.agents.android.a2ui.compose.A2UITheme
import io.getstream.agents.android.a2ui.compose.A2UIThemed
import io.getstream.agents.android.a2ui.compose.a2uiTimePickerColors
import io.getstream.agents.android.ui.AIUIComponent
import io.getstream.agents.android.ui.AIUIComponentDefinition
import io.getstream.agents.android.ui.AIUIDocument
import io.getstream.agents.android.ui.AIUIFormat
import io.getstream.agents.android.ui.AIUIHost
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A reply's text is drawn in the colors and styles of the renderer's [A2UITheme]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
internal class A2UIThemedReplyTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val errors = mutableListOf<A2UIError>()

    private val appScheme = lightColorScheme()

    // Shows a reply with one Text, "Hello", in an app whose text on a surface is blue.
    private fun show(theme: A2UITheme?, variant: String = "body") {
        show(theme, listOf(text("root", "Hello", variant)))
    }

    private fun text(id: String, text: String, variant: String = "body") =
        mapOf("id" to id, "component" to "Text", "text" to text, "variant" to variant)

    // Shows a reply with one surface of [components], whose root is "root", in an app with
    // [typography] and the app's own [appComponents].
    private fun show(
        theme: A2UITheme?,
        components: List<Map<String, Any>>,
        typography: Typography = Typography(),
        appComponents: List<AIUIComponent> = emptyList(),
    ) {
        val renderer = A2UIRenderer(theme = theme)
        val engine =
            A2UIEngine(
                renderer = renderer,
                host = AIUIHost(listOf(renderer), components = appComponents) {},
                onError = { error, _ -> errors.add(error) },
                schedule = { _, _ -> },
                scope = CoroutineScope(SupervisorJob()),
            )
        val message =
            mapOf(
                "version" to "1.0",
                "createSurface" to mapOf("surfaceId" to "a", "components" to components),
            )
        val document = AIUIDocument(AIUIFormat.A2UI, isStreaming = false, content = message)
        val content = engine.content(document, "m1")!!
        compose.setContent {
            MaterialTheme(colorScheme = appScheme, typography = typography) {
                // The color of text around the reply. A surface's default is the scheme's
                // onBackground when its background and surface roles are equal, as by default.
                Surface(contentColor = Color.Blue) { content() }
            }
        }
    }

    @Test
    fun `body text is drawn in the theme's text color`() {
        show(A2UITheme(text = Color.Red))

        assertEquals(Color.Red, styleOf("Hello").color)
        assertTrue(errors.isEmpty())
    }

    @Test
    fun `without a theme body text keeps the color and style around it`() {
        show(theme = null)

        assertEquals(Color.Blue, styleOf("Hello").color)
        assertEquals(Typography().bodyMedium.fontSize, styleOf("Hello").fontSize)
    }

    @Test
    fun `a caption is drawn in the secondary text color`() {
        show(A2UITheme(secondaryText = Color.Green), variant = "caption")

        assertEquals(Color.Green, styleOf("Hello").color)
    }

    @Test
    fun `body text is drawn in the theme's body style`() {
        show(A2UITheme(body = TextStyle(fontSize = 21.sp)))

        assertEquals(21.sp, styleOf("Hello").fontSize)
        assertEquals(Color.Blue, styleOf("Hello").color)
    }

    @Test
    fun `a style that sets only a font family keeps the default size and line height`() {
        show(A2UITheme(body = TextStyle(fontFamily = FontFamily.Serif)))

        val style = styleOf("Hello")
        assertEquals(FontFamily.Serif, style.fontFamily)
        assertEquals(Typography().bodyMedium.fontSize, style.fontSize)
        assertEquals(Typography().bodyMedium.lineHeight, style.lineHeight)
    }

    @Test
    fun `a heading is drawn in the theme's heading style over the default`() {
        val headings = listOf(TextStyle(fontFamily = FontFamily.Serif))
        show(A2UITheme(headings = headings), listOf(text("root", "# Title")))

        val style = styleOf("Title")
        assertEquals(FontFamily.Serif, style.fontFamily)
        assertEquals(Typography().headlineSmall.fontSize, style.fontSize)
    }

    @Test
    fun `a borderless button's text is drawn in the accent color`() {
        val button =
            mapOf(
                "id" to "root",
                "component" to "Button",
                "child" to "label",
                "variant" to "borderless",
                "action" to mapOf("event" to mapOf("name" to "go")),
            )
        show(A2UITheme(accent = Color.Red), listOf(button, text("label", "Go")))

        assertEquals(Color.Red, styleOf("Go").color)
    }

    private fun primaryButton(child: String) =
        mapOf(
            "id" to "button",
            "component" to "Button",
            "child" to child,
            "variant" to "primary",
            "action" to mapOf("event" to mapOf("name" to "go")),
        )

    private fun column(vararg children: String) =
        mapOf("id" to "root", "component" to "Column", "children" to children.toList())

    @Test
    fun `a primary button's label takes the color on the accent, not the body style's`() {
        val theme =
            A2UITheme(
                accent = Color.Black,
                onAccent = Color.White,
                body = TextStyle(color = Color.Black, fontSize = 21.sp),
            )
        show(
            theme,
            listOf(
                column("button", "plain"),
                primaryButton("label"),
                text("label", "Go"),
                text("plain", "Hello"),
            ),
        )

        assertEquals(Color.White, styleOf("Go").color)
        assertEquals(21.sp, styleOf("Go").fontSize)
        assertEquals(Color.Black, styleOf("Hello").color)
    }

    @Test
    fun `the heading and caption styles' colors do not reach a button's label`() {
        val theme =
            A2UITheme(
                accent = Color.Black,
                onAccent = Color.White,
                caption = TextStyle(color = Color.Black),
                headings = listOf(TextStyle(color = Color.Black)),
            )
        show(
            theme,
            listOf(
                column("button", "other"),
                primaryButton("label"),
                text("label", "# Go"),
                mapOf(
                    "id" to "other",
                    "component" to "Button",
                    "child" to "small",
                    "variant" to "primary",
                    "action" to mapOf("event" to mapOf("name" to "stop")),
                ),
                text("small", "Stop", "caption"),
            ),
        )

        assertEquals(Color.White, styleOf("Go").color)
        // The caption style's color is cleared; a caption keeps its own secondary color.
        assertEquals(appScheme.onSurfaceVariant, styleOf("Stop").color)
    }

    @Test
    fun `the indication around the reply is kept`() {
        val mine = ripple(color = Color.Red)
        var seen: Indication? = null
        compose.setContent {
            CompositionLocalProvider(LocalIndication provides mine) {
                A2UIThemed(A2UITheme(accent = Color.Green)) { seen = LocalIndication.current }
            }
        }
        compose.waitForIdle()

        assertEquals(mine, seen)
    }

    @Test
    fun `a caption is drawn in the theme's caption style`() {
        show(A2UITheme(caption = TextStyle(fontSize = 9.sp)), variant = "caption")

        assertEquals(9.sp, styleOf("Hello").fontSize)
    }

    @Test
    fun `the text style around the reply is kept`() {
        compose.setContent {
            ProvideTextStyle(TextStyle(fontSize = 31.sp)) {
                A2UIThemed(A2UITheme(accent = Color.Red)) { Text("Plain") }
            }
        }

        assertEquals(31.sp, styleOf("Plain").fontSize)
    }

    @Test
    fun `a heading is drawn in the color of the theme's heading style`() {
        val headings = listOf(TextStyle(color = Color.Magenta))
        show(
            A2UITheme(text = Color.Red, headings = headings),
            listOf(text("root", "# Title\nBody")),
        )

        assertEquals(Color.Magenta, styleOf("Title").color)
        assertEquals(Color.Red, styleOf("Body").color)
    }

    @Test
    fun `a heading the theme gives no color is drawn in the body style's color`() {
        val theme = A2UITheme(body = TextStyle(color = Color.Magenta))
        show(theme, listOf(text("root", "## Title")))

        assertEquals(Color.Magenta, styleOf("Title").color)
    }

    @Test
    fun `body text is drawn in the color of the theme's body style`() {
        show(A2UITheme(text = Color.Red, body = TextStyle(color = Color.Magenta)))

        assertEquals(Color.Magenta, styleOf("Hello").color)
    }

    @Test
    fun `a caption is drawn in the color of the theme's caption style`() {
        val theme =
            A2UITheme(secondaryText = Color.Green, caption = TextStyle(color = Color.Magenta))
        show(theme, variant = "caption")

        assertEquals(Color.Magenta, styleOf("Hello").color)
    }

    @Test
    fun `a color in the app's typography does not reach themed text`() {
        val typography = Typography(bodyMedium = TextStyle(color = Color.Magenta))
        show(A2UITheme(text = Color.Red), listOf(text("root", "Hello")), typography = typography)

        assertEquals(Color.Red, styleOf("Hello").color)
    }

    @Test
    fun `the app's components draw in the app's look, not the theme's`() {
        var scheme: ColorScheme? = null
        var contentColor: Color? = null
        val badge =
            AIUIComponent(
                AIUIComponentDefinition(name = "brand_badge", description = "A badge.")
            ) { _, _ ->
                scheme = MaterialTheme.colorScheme
                contentColor = LocalContentColor.current
            }
        val theme = A2UITheme(text = Color.White, surface = Color.Black, accent = Color.Red)
        show(
            theme,
            listOf(mapOf("id" to "root", "component" to "BrandBadge")),
            appComponents = listOf(badge),
        )
        compose.waitForIdle()

        assertEquals(Color.Blue, contentColor)
        assertEquals(appScheme.primary, scheme?.primary)
        assertEquals(appScheme.onSurface, scheme?.onSurface)
        assertEquals(appScheme.surfaceContainerHighest, scheme?.surfaceContainerHighest)
        assertTrue(errors.isEmpty())
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun `a time picker's selected hour and period are drawn in the accent`() {
        var picker: TimePickerColors? = null
        compose.setContent {
            MaterialTheme(colorScheme = appScheme) {
                A2UIThemed(A2UITheme(accent = Color.Red, onAccent = Color.Green)) {
                    picker = a2uiTimePickerColors()
                }
            }
        }
        compose.waitForIdle()

        assertEquals(Color.Red, picker?.timeSelectorSelectedContainerColor)
        assertEquals(Color.Green, picker?.timeSelectorSelectedContentColor)
        assertEquals(Color.Red, picker?.periodSelectorSelectedContainerColor)
        assertEquals(Color.Green, picker?.periodSelectorSelectedContentColor)
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Test
    fun `without an accent a time picker keeps its own selected colors`() {
        var picker: TimePickerColors? = null
        compose.setContent {
            MaterialTheme(colorScheme = appScheme) {
                A2UIThemed(A2UITheme(text = Color.Red)) { picker = a2uiTimePickerColors() }
            }
        }
        compose.waitForIdle()

        assertEquals(appScheme.primaryContainer, picker?.timeSelectorSelectedContainerColor)
        assertEquals(appScheme.tertiaryContainer, picker?.periodSelectorSelectedContainerColor)
    }

    private fun styleOf(text: String): TextStyle {
        val results = mutableListOf<TextLayoutResult>()
        // The text's own node: a button merges its text into itself.
        compose.onNodeWithText(text, useUnmergedTree = true).performSemanticsAction(
            SemanticsActions.GetTextLayoutResult
        ) {
            it(results)
        }
        return results.single().layoutInput.style
    }
}
