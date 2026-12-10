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

package io.getstream.agents.android.metrics

import androidx.activity.ComponentActivity
import androidx.compose.ui.platform.ComposeView
import io.getstream.agents.android.core.StreamAgents
import io.getstream.agents.android.core.User
import io.getstream.agents.android.openui.generativeui.OpenUIRenderer
import io.getstream.agents.android.ui.AIUIHost
import io.getstream.agents.android.ui.AgentSessionScreen
import io.getstream.agents.android.ui.StreamAITheme
import io.getstream.agents.android.ui.rememberAgentSessionState

/** Shows the chat screen with the agent's interactive UI rendered by [OpenUIRenderer]. */
internal fun useSdk(activity: ComponentActivity) {
    val agents = StreamAgents(apiKey = "key", context = activity)
    agents.setUser(User(id = "metrics"), token = "token")
    activity.setContentView(
        ComposeView(activity).apply {
            setContent {
                StreamAITheme {
                    val state = rememberAgentSessionState {
                        agents.agent("metrics").sessions.create()
                    }
                    val ui =
                        AIUIHost(renderers = listOf(OpenUIRenderer())) { action ->
                            println(action.label)
                        }
                    AgentSessionScreen(state, ui = ui)
                }
            }
        }
    )
}
