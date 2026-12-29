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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.text.TextLayoutResult
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The approval card's buttons and the microphone dialog at 200% font size. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
// Real text metrics: the legacy graphics measure text far from what a device does.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceLargeFontTest {

    private val compose = createAndroidComposeRule<ComponentActivity>()

    // The font scale is set before the activity starts, so every window, dialogs too, has it.
    @get:Rule
    val rules: TestRule =
        RuleChain.outerRule(
                object : ExternalResource() {
                    override fun before() = RuntimeEnvironment.setFontScale(2f)
                }
            )
            .around(compose)

    @Test
    fun `the approval buttons grow with their labels`() {
        var fontScale = 0f
        compose.setContent {
            fontScale = LocalDensity.current.fontScale
            VoiceToolApprovalCard(
                approval = VoiceToolApproval(title = "Allow Weather to use your location?"),
                onDecide = {},
            )
        }
        compose.runOnIdle { assertEquals(2f, fontScale) }

        listOf("Don't Allow", "Allow").forEach { label ->
            val button = compose.onNode(hasText(label) and hasClickAction())
            val text = compose.onNode(hasText(label) and !hasClickAction(), useUnmergedTree = true)
            val layout = layoutOf(text)
            assertFalse(layout.didOverflowHeight, "$label is cut")
            assertTrue(
                (0 until layout.lineCount).none { layout.isLineEllipsized(it) },
                "$label is cut short",
            )

            val pill = button.fetchSemanticsNode().boundsInRoot
            val line = text.fetchSemanticsNode().boundsInRoot
            assertTrue(
                line.top >= pill.top && line.bottom <= pill.bottom,
                "$label at $line is outside its pill $pill",
            )
        }
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun `in landscape the microphone dialog scrolls to both buttons`() {
        compose.setContent { VoicePermissionDialog(onContinue = {}, onDismiss = {}) }

        listOf("Continue", "Not now").forEach { label ->
            val button = compose.onNode(hasText(label) and hasClickAction())
            button.performScrollTo().assertIsDisplayed()
            val size = button.fetchSemanticsNode().size
            assertTrue(size.width > 0 && size.height > 0, "$label has no size: $size")
        }
    }

    private fun layoutOf(node: SemanticsNodeInteraction): TextLayoutResult {
        val results = mutableListOf<TextLayoutResult>()
        node
            .fetchSemanticsNode()
            .config[SemanticsActions.GetTextLayoutResult]
            .action
            ?.invoke(results)
        return results.single()
    }
}
