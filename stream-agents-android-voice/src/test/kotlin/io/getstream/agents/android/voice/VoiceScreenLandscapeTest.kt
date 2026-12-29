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

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The tool approval card on the call screen in landscape, where the room is short. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
// Real text metrics: the legacy graphics measure text far from what a device does.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class VoiceScreenLandscapeTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val decisions = mutableListOf<Boolean>()

    // The default factory throughout, with the card tagged so its bounds can be read.
    private val tagged =
        object : VoiceComponentFactory {
            @Composable
            override fun ToolApproval(params: VoiceToolApprovalParams) {
                super.ToolApproval(params.copy(modifier = params.modifier.testTag(CARD)))
            }

            @Composable
            override fun Controls(params: VoiceControlsParams) {
                super.Controls(params.copy(modifier = params.modifier.testTag(CONTROLS)))
            }
        }

    @Before
    fun noAnimations() {
        // The glow's frame loop runs only while animations are on.
        Settings.Global.putFloat(
            compose.activity.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            0f,
        )
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun `on a wide phone in landscape the card and its buttons can be reached`() {
        showCard()
        assertReachable()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun `on a small phone in landscape the card and its buttons can be reached`() {
        showCard()
        assertReachable()
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land")
    fun `on a wide phone in landscape a tap outside the card decides nothing`() {
        showCard()
        assertTapsOutsideDecideNothing()
    }

    @Test
    @Config(qualifiers = "w640dp-h360dp-land")
    fun `on a small phone in landscape a tap outside the card decides nothing`() {
        showCard()
        assertTapsOutsideDecideNothing()
    }

    private fun showCard() {
        val state =
            VoiceState.preview(
                phase = CallConnectionState.Thinking,
                connectedAt = null,
                pendingApproval =
                    VoiceToolApproval(
                        id = "call-1",
                        title = "Send the refund?",
                        message = "The agent wants to send the refund to the customer.",
                        arguments = """{"amount": 42, "currency": "EUR"}""",
                    ),
                onDecideTool = { _, allowed -> decisions += allowed },
            )
        compose.setContent { VoiceScreen(state = state, componentFactory = tagged) }
    }

    private fun assertReachable() {
        val card = compose.onNode(hasTestTag(CARD))
        card.performScrollTo().assertIsDisplayed()
        assertHasSize(card)

        listOf(
                compose.onNode(hasText("What it sends")),
                compose.onNode(hasText("Don't Allow") and hasClickAction()),
                compose.onNode(hasText("Allow") and hasClickAction()),
            )
            .forEach { node ->
                node.performScrollTo().assertIsDisplayed()
                assertHasSize(node)
            }
    }

    private fun assertTapsOutsideDecideNothing() {
        // As the screen opens, then with the card scrolled to its end.
        tapAroundTheCard()
        compose.onNode(hasText("Allow") and hasClickAction()).performScrollTo()
        tapAroundTheCard()
    }

    /** Taps a grid over the screen, but where the card shows and the call controls. */
    private fun tapAroundTheCard() {
        // Bounds in root are clipped to what shows: an empty rect when the card has no room.
        val card = bounds(compose.onNode(hasTestTag(CARD)))
        val controls = bounds(compose.onNode(hasTestTag(CONTROLS)))
        val root = bounds(compose.onNode(isRoot()))

        val taps = mutableListOf<Offset>()
        val steps = 12
        for (i in 0..steps) {
            for (j in 0..steps) {
                val at =
                    Offset(
                        root.left + root.width * (i + 0.5f) / (steps + 1),
                        root.top + root.height * (j + 0.5f) / (steps + 1),
                    )
                val onCard = !card.isEmpty && card.inflate(1f).contains(at)
                if (!onCard && !controls.inflate(1f).contains(at)) taps += at
            }
        }
        assertTrue(taps.size > 50, "few taps outside the card: ${taps.size}")

        taps.forEach { at -> compose.onNode(isRoot()).performTouchInput { click(at) } }
        compose.runOnIdle { assertEquals(emptyList(), decisions) }
    }

    private fun bounds(node: SemanticsNodeInteraction): Rect =
        node.fetchSemanticsNode().boundsInRoot

    private fun assertHasSize(node: SemanticsNodeInteraction) {
        val size = node.fetchSemanticsNode().size
        assertTrue(size.width > 0 && size.height > 0, "zero size: $size")
    }

    private companion object {
        const val CARD = "approval-card"
        const val CONTROLS = "controls"
    }
}
