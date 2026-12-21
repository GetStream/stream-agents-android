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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.sp
import io.getstream.agents.android.a2ui.compose.A2UITheme
import io.getstream.agents.android.a2ui.compose.A2UIThemed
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

    // Shows a reply with one Text, "Hello", in an app whose text on a surface is blue.
    private fun show(theme: A2UITheme?, variant: String = "body") {
        val renderer = A2UIRenderer(theme = theme)
        val engine =
            A2UIEngine(
                renderer = renderer,
                host = AIUIHost(listOf(renderer)) {},
                onError = { error, _ -> errors.add(error) },
                schedule = { _, _ -> },
                scope = CoroutineScope(SupervisorJob()),
            )
        val text =
            mapOf("id" to "root", "component" to "Text", "text" to "Hello", "variant" to variant)
        val message =
            mapOf(
                "version" to "1.0",
                "createSurface" to mapOf("surfaceId" to "a", "components" to listOf(text)),
            )
        val document = AIUIDocument(AIUIFormat.A2UI, isStreaming = false, content = message)
        val content = engine.content(document, "m1")!!
        compose.setContent {
            MaterialTheme {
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

    private fun styleOf(text: String): TextStyle {
        val results = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText(text).performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
            it(results)
        }
        return results.single().layoutInput.style
    }
}
