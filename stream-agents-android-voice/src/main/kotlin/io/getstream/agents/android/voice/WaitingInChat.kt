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
 * What the agent put in the chat for the person since they last spoke, typed or tapped, in turns
 * after the person's latest one and not among [before] (those from before the call): interactive
 * UI, keyed `ui:<turn id>`, and tool calls waiting on the person in the chat, keyed `call:<call
 * id>`, so a second call waiting on the same turn is something new. A call in [approvals] is asked
 * on the call screen, so it does not count, nor does one of a tool of this device's that asks first
 * ([asksFirst]): on a call the agent asks about it out loud, and the router sends it only once the
 * person said yes. A connector call held for approval waits in the chat, so it counts.
 */
internal fun waitingInChat(
    turns: List<Turn>,
    before: Set<String>,
    approvals: Set<String>,
    asksFirst: (tool: String) -> Boolean,
): Set<String> {
    val since = turns.indexOfLast { !it.isAgent } + 1
    val waiting = LinkedHashSet<String>()
    for (index in since until turns.size) {
        val turn = turns[index]
        if (!turn.isAgent || turn.id in before) continue
        if (turn.ui != null) waiting += "ui:${turn.id}"
        for (call in turn.toolCalls) {
            if (
                call.status == AgentEvent.ToolCallState.Status.Waiting &&
                    call.id !in approvals &&
                    !asksFirst(call.tool)
            ) {
                waiting += "call:${call.id}"
            }
        }
    }
    return waiting
}
