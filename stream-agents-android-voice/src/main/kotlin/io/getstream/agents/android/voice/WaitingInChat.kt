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

import io.getstream.agents.android.core.AgentEvent
import io.getstream.agents.android.core.Turn

/**
 * The ids of the agent's turns that put something in the chat for the person since they last spoke,
 * typed or tapped: turns after the person's latest one, not among [before] (those from before the
 * call), that carry interactive UI or a tool call waiting on the person in the chat. A call in
 * [approvals] is asked on the call screen, so it does not count.
 */
internal fun waitingInChat(
    turns: List<Turn>,
    before: Set<String>,
    approvals: Set<String>,
): Set<String> {
    val since = turns.indexOfLast { !it.isAgent } + 1
    val waiting = LinkedHashSet<String>()
    for (index in since until turns.size) {
        val turn = turns[index]
        if (!turn.isAgent || turn.id in before) continue
        val asks =
            turn.ui != null ||
                turn.toolCalls.any {
                    it.status == AgentEvent.ToolCallState.Status.Waiting && it.id !in approvals
                }
        if (asks) waiting += turn.id
    }
    return waiting
}
