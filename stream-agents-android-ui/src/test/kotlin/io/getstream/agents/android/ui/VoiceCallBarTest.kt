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

@file:OptIn(InternalAgentsApi::class)

package io.getstream.agents.android.ui

import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.getstream.agents.android.core.ActiveVoiceCall
import io.getstream.agents.android.core.AgentSession
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.StreamAgents
import kotlin.math.abs
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The voice call bar, on its own and under the top bar of [AgentSessionScreen]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceCallBarTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val muted = MutableStateFlow(false)
    private var hangUps = 0
    private var returns = 0

    private var server: LocalAgentServer? = null
    private var agents: StreamAgents? = null
    private var session: AgentSession? = null

    @After
    fun tearDown() {
        session?.let { runBlocking { it.close() } }
        agents?.close()
        server?.close()
    }

    @Test
    fun `the bar shows under the top bar while this device is on a call`() {
        val session = openSession()
        session.attachCall(call())
        showScreen(session, onReturnToCall = { returns++ })

        compose.onNodeWithText(Title).assertExists()
        val topBar = compose.onNodeWithTag(TopBarTag).getBoundsInRoot()
        val bar = compose.onNodeWithText(Title).getBoundsInRoot()
        assertTrue(bar.top >= topBar.bottom, "bar $bar, top bar $topBar")
    }

    @Test
    fun `no bar without a way back to the call`() {
        val session = openSession()
        session.attachCall(call())
        showScreen(session, onReturnToCall = null)

        compose.onNodeWithText(Title).assertDoesNotExist()
    }

    @Test
    fun `no bar without a call and the bar follows the call`() {
        val session = openSession()
        showScreen(session, onReturnToCall = { returns++ })
        compose.onNodeWithText(Title).assertDoesNotExist()

        val call = call()
        session.attachCall(call)
        compose.waitForIdle()
        compose.onNodeWithText(Title).assertExists()

        session.detachCall(call)
        compose.waitForIdle()
        compose.onNodeWithText(Title).assertDoesNotExist()
    }

    @Test
    fun `the list starts below the bar`() {
        val session = openSession()
        session.attachCall(call())
        showScreen(session, onReturnToCall = { returns++ })

        val bar = compose.onNodeWithText(Title).getBoundsInRoot()
        val list = compose.onNodeWithTag(ListTag).getBoundsInRoot()
        assertTrue(list.top >= bar.bottom, "list $list, bar $bar")
    }

    @Test
    fun `under an empty top bar the bar keeps clear of the top inset`() {
        val session = openSession()
        session.attachCall(call())
        showScreen(session, onReturnToCall = { returns++ }, factory = ListOnly, insets = TopInset)

        val bar = compose.onNodeWithText(Title).getBoundsInRoot()
        val list = compose.onNodeWithTag(ListTag).getBoundsInRoot()
        assertNear(24.dp, bar.top)
        assertTrue(list.top >= bar.bottom, "list $list, bar $bar")
    }

    @Test
    fun `with no bar and an empty top bar the list keeps the top inset`() {
        val session = openSession()
        showScreen(session, onReturnToCall = { returns++ }, factory = ListOnly, insets = TopInset)

        compose.onNodeWithText(Title).assertDoesNotExist()
        assertNear(24.dp, compose.onNodeWithTag(ListTag).getBoundsInRoot().top)
    }

    @Test
    fun `tapping the bar returns to the call`() {
        showBar()

        compose.onNodeWithText(Title).performClick()

        assertEquals(1, returns)
        assertEquals(0, hangUps)
        assertEquals(false, muted.value)
    }

    @Test
    fun `the mic button mutes through the call and reads muted`() {
        showBar()

        compose.onNodeWithContentDescription(Mute).performClick()
        compose.waitForIdle()

        assertEquals(true, muted.value)
        compose.onNodeWithContentDescription(Unmute).assertExists()
        compose.onNodeWithContentDescription(Unmute).performClick()
        compose.waitForIdle()
        assertEquals(false, muted.value)
        assertEquals(0, returns)
    }

    @Test
    fun `hang up goes through the call`() {
        showBar()

        compose.onNodeWithContentDescription(HangUp).performClick()

        assertEquals(1, hangUps)
        assertEquals(0, returns)
    }

    @Test
    fun `the timer reads 00 42 from when the call connected`() {
        showBar()

        compose.onNodeWithText("00:42").assertExists()
    }

    @Test
    fun `muted reads Muted 00 42`() {
        muted.value = true
        showBar()

        compose.onNodeWithText("Muted · 00:42").assertExists()
        compose.onNodeWithContentDescription(Unmute).assertExists()
    }

    /** A call that connected 42.5 s ago, so the bar reads 00:42 with room either side. */
    private fun call(): ActiveVoiceCall =
        ActiveVoiceCall(
            connectedAt = SystemClock.elapsedRealtime() - 42_500L,
            isMuted = muted,
            onSetMuted = { muted.value = it },
            onHangUp = { hangUps++ },
        )

    private fun showBar() {
        val call = call()
        compose.setContent { StreamAITheme { VoiceCallBar(call = call, onClick = { returns++ }) } }
        compose.waitForIdle()
    }

    private fun openSession(): AgentSession {
        val server = LocalAgentServer().also { server = it }
        val agents = StreamAgents(url = server.url, customerId = "acme").also { agents = it }
        return runBlocking { agents.agent("concierge").chat() }.also { session = it }
    }

    private fun showScreen(
        session: AgentSession,
        onReturnToCall: (() -> Unit)?,
        factory: AgentSessionComponentFactory = ScreenParts,
        insets: WindowInsets? = null,
    ) {
        val state = screenState(session)
        compose.setContent {
            StreamAITheme {
                AgentSessionScreen(
                    state = state,
                    componentFactory = factory,
                    contentWindowInsets = insets ?: WindowInsets.safeDrawing,
                    onReturnToCall = onReturnToCall,
                )
            }
        }
        compose.waitForIdle()
    }

    private fun assertNear(expected: Dp, actual: Dp) {
        assertTrue(abs(expected.value - actual.value) < 1f, "expected $expected, was $actual")
    }

    private fun screenState(session: AgentSession): AgentSessionState {
        val messages =
            listOf(AIMessage(id = "u-1", role = MessageRole.User, text = "What's on today?"))
        return AgentSessionState(
            connection = MutableStateFlow<SessionConnectionState>(SessionConnectionState.Ready),
            messages = MutableStateFlow(messages),
            status = MutableStateFlow<ThinkingStatus>(ThinkingStatus.Idle),
            hasMessages = MutableStateFlow(true),
            hasOlderMessages = MutableStateFlow(false),
            isOffline = MutableStateFlow(false),
            activeToolCalls = MutableStateFlow(emptyList()),
            session = MutableStateFlow(session),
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
    }

    /** A top bar and a list that are easy to find. */
    private object ScreenParts : AgentSessionComponentFactory {
        @Composable
        override fun TopBar(params: TopBarParams) {
            Box(modifier = Modifier.fillMaxWidth().height(64.dp).testTag(TopBarTag)) {
                Text("Chat")
            }
        }

        @Composable
        override fun MessageList(params: MessageListParams) {
            Box(modifier = params.modifier.testTag(ListTag))
        }
    }

    /** The default parts, so the top bar is empty, with a list that is easy to find. */
    private object ListOnly : AgentSessionComponentFactory {
        @Composable
        override fun MessageList(params: MessageListParams) {
            Box(modifier = params.modifier.testTag(ListTag))
        }
    }

    private companion object {
        val TopInset = WindowInsets(top = 24.dp)

        const val Title = "In voice call"
        const val Mute = "Mute"
        const val Unmute = "Unmute"
        const val HangUp = "Hang up"
        const val TopBarTag = "top-bar"
        const val ListTag = "list"
    }
}
