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

import androidx.compose.runtime.Composable
import kotlin.test.Test
import kotlin.test.assertNull
import kotlinx.coroutines.flow.MutableStateFlow

/** The calls apps already make keep compiling against the [AgentSessionScreen] overloads. */
class AgentSessionScreenOverloadsTest {

    @Suppress("unused", "ComposableNaming")
    @Composable
    private fun calls(state: AgentSessionState) {
        AgentSessionScreen(state)
        AgentSessionScreen(state, suggestions = listOf("x"))
        AgentSessionScreen(state, suggestions = listOf(Suggestion(title = "x")))
        AgentSessionScreen(state, suggestions = emptyList<Suggestion>())
        AgentSessionScreen(state, onReturnToCall = {})
        AgentSessionScreen(
            state,
            suggestions = listOf(Suggestion(title = "x")),
            onReturnToCall = {},
        )
        AgentSessionScreen(state = state, onReturnToCall = null)
        AgentSessionScreen(state, suggestions = listOf("x"), onReturnToCall = {})
    }

    @Test
    fun `top bar params made the old way have no close action`() {
        val params = TopBarParams(state = sessionState(), hasMessages = false)

        assertNull(params.onCloseSuggestions)
    }

    private fun sessionState() =
        AgentSessionState(
            connection = MutableStateFlow<SessionConnectionState>(SessionConnectionState.Ready),
            messages = MutableStateFlow(emptyList()),
            status = MutableStateFlow<ThinkingStatus>(ThinkingStatus.Idle),
            hasMessages = MutableStateFlow(false),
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
}
