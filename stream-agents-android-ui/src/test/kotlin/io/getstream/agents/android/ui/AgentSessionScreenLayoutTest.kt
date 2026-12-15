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

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.math.abs
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How [AgentSessionScreen] lays the conversation out under the composer that floats over it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AgentSessionScreenLayoutTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theLastMessageStopsAboveTheComposer() {
        compose.setContent { AgentSessionScreen(state = longConversation()) }
        compose.waitForIdle()

        // Off screen, the message has empty bounds that would pass the check below.
        compose.onNodeWithText(LAST_MESSAGE).assertIsDisplayed()
        val lastMessage = compose.onNodeWithText(LAST_MESSAGE).getBoundsInRoot()
        val composer = compose.onNode(hasSetTextAction()).getBoundsInRoot()
        assertTrue(
            lastMessage.bottom <= composer.top,
            "last message ends at ${lastMessage.bottom}, the composer starts at ${composer.top}",
        )
    }

    @Test
    fun aCustomMessageListGetsRoomForTheComposer() {
        compose.setContent {
            AgentSessionScreen(
                state = longConversation(),
                contentWindowInsets = WindowInsets(0),
                componentFactory =
                    object : AgentSessionComponentFactory {
                        @Composable
                        override fun MessageList(params: MessageListParams) {
                            Box(
                                modifier =
                                    params.modifier.fillMaxSize().padding(params.contentPadding),
                                contentAlignment = Alignment.BottomCenter,
                            ) {
                                Text(CUSTOM_LIST_END)
                            }
                        }
                    },
            )
        }
        compose.waitForIdle()

        val listEnd = compose.onNodeWithText(CUSTOM_LIST_END).getBoundsInRoot()
        val composer = compose.onNode(hasSetTextAction()).getBoundsInRoot()
        assertTrue(
            listEnd.bottom <= composer.top,
            "the custom list ends at ${listEnd.bottom}, the composer starts at ${composer.top}",
        )
    }

    @Test
    fun scrollingBackShowsAButtonThatReturnsToTheLatestMessage() {
        compose.setContent { AgentSessionScreen(state = longConversation()) }
        compose.waitForIdle()

        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.waitUntil(TIMEOUT_MS) { scrollToLatestButtons() == 1 }
        compose.onNodeWithContentDescription(SCROLL_TO_LATEST).assertIsDisplayed()

        compose.onNodeWithContentDescription(SCROLL_TO_LATEST).performClick()
        // The list scrolls back, then the button fades out.
        compose.waitUntil(TIMEOUT_MS) { scrollToLatestButtons() == 0 }
        compose.onNodeWithContentDescription(SCROLL_TO_LATEST).assertDoesNotExist()
    }

    @Test
    fun theComposerShowsWithoutWindowInsets() {
        compose.setContent {
            AgentSessionScreen(state = longConversation(), contentWindowInsets = WindowInsets(0))
        }
        compose.waitForIdle()

        compose.onNode(hasSetTextAction()).assertIsDisplayed()
    }

    @Test
    fun theComposerKeepsClearOfTheSideInsets() {
        compose.setContent {
            AgentSessionScreen(
                state = longConversation(),
                contentWindowInsets = WindowInsets(left = SIDE_INSET, right = SIDE_INSET),
            )
        }
        compose.waitForIdle()

        val root = compose.onRoot().getBoundsInRoot()
        val composer = compose.onNode(hasSetTextAction()).getBoundsInRoot()
        assertTrue(composer.left >= SIDE_INSET, "the composer starts at ${composer.left}")
        assertTrue(
            composer.right <= root.right - SIDE_INSET,
            "the composer ends at ${composer.right} of ${root.right}",
        )
    }

    @Test
    fun reconnectingShowsCentredAboveTheComposer() {
        compose.setContent {
            AgentSessionScreen(
                state = longConversation(connection = SessionConnectionState.Connecting),
                contentWindowInsets = WindowInsets(0),
                componentFactory =
                    object : AgentSessionComponentFactory {
                        // The default spinner never settles, so the test waits on a still text.
                        @Composable
                        override fun ConnectingContent(params: ConnectingContentParams) {
                            Text(RECONNECTING, modifier = params.modifier)
                        }
                    },
            )
        }
        compose.waitForIdle()

        val root = compose.onRoot().getBoundsInRoot()
        val reconnecting = compose.onNodeWithText(RECONNECTING).getBoundsInRoot()
        val composer = compose.onNode(hasSetTextAction()).getBoundsInRoot()
        val centre = (reconnecting.top + reconnecting.bottom) / 2
        assertTrue(
            centre < root.bottom / 2 - 8.dp,
            "reconnecting is centred at $centre of ${root.bottom}",
        )
        assertTrue(
            reconnecting.bottom <= composer.top,
            "reconnecting ends at ${reconnecting.bottom}, the composer starts at ${composer.top}",
        )
    }

    @Test
    fun theComposerClearsASideNavigationBarOnce() {
        assertNavigationBarShiftsTheComposerBy({ WindowInsets.safeDrawing }, NAV_BAR)
    }

    @Test
    fun theComposerClearsASideNavigationBarOnceWithOnlyTheCutoutInsets() {
        assertNavigationBarShiftsTheComposerBy(
            { WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal) },
            NAV_BAR,
        )
    }

    @Test
    fun theComposerTakesTheWiderOfASideInsetAndTheNavigationBar() {
        // The side inset already covers the navigation bar on the same side.
        assertNavigationBarShiftsTheComposerBy({ WindowInsets(left = NAV_BAR) }, 0.dp)
    }

    /**
     * Shows the screen with [contentWindowInsets], then gives the window a [NAV_BAR] wide
     * navigation bar on the left, and checks the composer moves right by [expected].
     */
    private fun assertNavigationBarShiftsTheComposerBy(
        contentWindowInsets: @Composable () -> WindowInsets,
        expected: Dp,
    ) {
        compose.setContent {
            AgentSessionScreen(
                state = longConversation(),
                contentWindowInsets = contentWindowInsets(),
            )
        }
        compose.waitForIdle()
        val before = compose.onNode(hasSetTextAction()).getBoundsInRoot().left

        compose.runOnUiThread {
            val density = compose.activity.resources.displayMetrics.density
            val navBar = Insets.of((NAV_BAR.value * density).toInt(), 0, 0, 0)
            val insets =
                WindowInsetsCompat.Builder()
                    .setInsets(WindowInsetsCompat.Type.navigationBars(), navBar)
                    .build()
            val content = compose.activity.findViewById<ViewGroup>(android.R.id.content)
            ViewCompat.dispatchApplyWindowInsets(content.getChildAt(0), insets)
        }
        compose.waitForIdle()
        val after = compose.onNode(hasSetTextAction()).getBoundsInRoot().left

        assertTrue(
            abs((after - before).value - expected.value) < 1f,
            "the composer moved from $before to $after, expected $expected",
        )
    }

    private fun scrollToLatestButtons(): Int =
        compose.onAllNodesWithContentDescription(SCROLL_TO_LATEST).fetchSemanticsNodes().size

    private fun longConversation(
        connection: SessionConnectionState = SessionConnectionState.Ready
    ): AgentSessionState =
        AgentSessionState.preview(
            connection = connection,
            messages =
                List(MESSAGE_COUNT) { index ->
                    val role = if (index % 2 == 1) MessageRole.User else MessageRole.Assistant
                    val text = if (index == MESSAGE_COUNT - 1) LAST_MESSAGE else "Message $index"
                    AIMessage(id = "m-$index", role = role, text = text)
                },
            reply = null,
        )

    private companion object {
        const val MESSAGE_COUNT = 20
        const val LAST_MESSAGE = "The last message"
        const val RECONNECTING = "Reconnecting"
        const val CUSTOM_LIST_END = "The end of a custom list"
        const val SCROLL_TO_LATEST = "Scroll to latest message"
        const val TIMEOUT_MS = 5_000L
        val SIDE_INSET = 40.dp
        val NAV_BAR = 48.dp
    }
}
