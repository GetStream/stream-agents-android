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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How [MessageList] keeps to the latest message. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageListFollowTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var lastRowHeight by mutableStateOf(100.dp)
    private var listHeight by mutableStateOf(400.dp)

    @Test
    fun aLastRowThatGrowsStaysPinnedToTheEnd() {
        val messages = MutableStateFlow(conversation(20))
        compose.setContent { FollowedList(messages) }
        compose.waitForIdle()
        assertAtTheEnd()

        // As a reply's markdown lays out after it has shown, or its actions appear when it ends.
        lastRowHeight = 900.dp
        compose.waitForIdle()
        assertAtTheEnd()

        lastRowHeight = 940.dp
        compose.waitForIdle()
        assertAtTheEnd()
    }

    @Test
    fun aConversationThatLoadsAfterTheListShowsOpensAtTheEnd() {
        val messages = MutableStateFlow(emptyList<AIMessage>())
        compose.setContent { FollowedList(messages) }
        compose.waitForIdle()

        messages.value = conversation(40)
        compose.waitForIdle()

        assertAtTheEnd()
    }

    @Test
    fun oneTapOnScrollToLatestReachesTheEndOfALongConversation() {
        val messages = MutableStateFlow(conversation(300))
        compose.setContent { FollowedList(messages) }
        compose.waitForIdle()

        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.waitUntil(TIMEOUT_MS) { scrollToLatestButtons() == 1 }
        compose.onNodeWithContentDescription(SCROLL_TO_LATEST).performClick()
        compose.waitForIdle()

        assertAtTheEnd()
        compose.waitUntil(TIMEOUT_MS) { scrollToLatestButtons() == 0 }
    }

    @Test
    fun aScrolledBackListIsNotPulledToTheEndAsTheLastRowGrows() {
        val messages = MutableStateFlow(conversation(20))
        compose.setContent { FollowedList(messages) }
        compose.waitForIdle()

        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.waitForIdle()
        lastRowHeight = 900.dp
        compose.waitForIdle()

        compose.onNodeWithTag(rowTag(0)).assertIsDisplayed()
    }

    @Test
    fun aRestoredListAtTheEndStaysThereInANewViewport() {
        val messages = MutableStateFlow(conversation(30))
        val restoration = StateRestorationTester(compose)
        restoration.setContent { FollowedList(messages) }
        compose.waitForIdle()
        assertAtTheEnd()

        // As a rotation: the state is saved and the list comes back in another size.
        listHeight = 250.dp
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertAtTheEnd()

        listHeight = 400.dp
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()
        assertAtTheEnd()
    }

    @Test
    fun aRestoredScrolledBackListKeepsItsPlace() {
        val messages = MutableStateFlow(conversation(30))
        val restoration = StateRestorationTester(compose)
        restoration.setContent { FollowedList(messages) }
        compose.waitForIdle()
        compose.onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        compose.waitForIdle()

        listHeight = 250.dp
        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        compose.onNodeWithTag(rowTag(0)).assertIsDisplayed()
        compose.onNodeWithContentDescription(SCROLL_TO_LATEST).assertIsDisplayed()
    }

    @Composable
    private fun FollowedList(messages: MutableStateFlow<List<AIMessage>>) {
        Box(Modifier.fillMaxWidth().height(listHeight)) {
            MessageList(state = sessionState(messages), componentFactory = Rows())
        }
    }

    /** Rows of known, uneven heights, with nothing under the replies or the conversation. */
    private inner class Rows : AgentSessionComponentFactory {
        @Composable
        override fun AssistantMessage(params: AssistantMessageParams) {
            Row(params.message.id)
        }

        @Composable
        override fun UserMessage(params: UserMessageParams) {
            Row(params.message.id)
        }

        @Composable override fun ReplyActions(params: ReplyActionsParams) = Unit

        @Composable override fun Footer(params: FooterParams) = Unit

        @Composable
        private fun Row(id: String) {
            val index = id.removePrefix("m-").toInt()
            val height = if (id == LAST_ID) lastRowHeight else 40.dp + 30.dp * (index % 7)
            Box(Modifier.fillMaxWidth().height(height).testTag(rowTag(index)))
        }
    }

    private fun assertAtTheEnd() {
        val list = compose.onNode(hasScrollToIndexAction()).getUnclippedBoundsInRoot()
        val last = compose.onNodeWithTag(LAST_TAG).getUnclippedBoundsInRoot()
        // The list's 16dp bottom padding and the 1dp anchor under the last row.
        val gap: Dp = list.bottom - last.bottom
        assertTrue(gap in 0.dp..20.dp, "the last row ends $gap above the list's bottom")
    }

    private fun scrollToLatestButtons(): Int =
        compose.onAllNodesWithContentDescription(SCROLL_TO_LATEST).fetchSemanticsNodes().size

    private fun conversation(count: Int): List<AIMessage> =
        List(count) { index ->
                val role = if (index % 2 == 1) MessageRole.User else MessageRole.Assistant
                AIMessage(id = "m-$index", role = role, text = "Message $index")
            }
            .let { it.dropLast(1) + it.last().copy(id = LAST_ID) }

    private fun sessionState(messages: MutableStateFlow<List<AIMessage>>) =
        AgentSessionState(
            connection = MutableStateFlow<SessionConnectionState>(SessionConnectionState.Ready),
            messages = messages,
            status = MutableStateFlow<ThinkingStatus>(ThinkingStatus.Idle),
            hasMessages = MutableStateFlow(true),
            hasOlderMessages = MutableStateFlow(false),
            isOffline = MutableStateFlow(false),
            activeToolCalls = MutableStateFlow(emptyList()),
            session = MutableStateFlow(null),
            sendAction = { _, _, _ -> },
            interruptAction = {},
            retryAction = {},
            clearErrorAction = {},
            loadOlderAction = {},
            decideToolAction = { _, _ -> },
            connectToolAction = { _, _ -> },
            declineToolAuthAction = {},
            closeAction = {},
        )

    private fun rowTag(index: Int) = "row-$index"

    private companion object {
        const val LAST_ID = "m-9999"
        const val LAST_TAG = "row-9999"
        const val SCROLL_TO_LATEST = "Scroll to latest message"
        const val TIMEOUT_MS = 5_000L
    }
}
