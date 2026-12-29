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
import io.getstream.agents.android.core.TurnStep
import io.getstream.agents.android.core.TurnUI
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class WaitingInChatTest {
    private val at = Instant.fromEpochMilliseconds(1_000L)

    /** [waitingInChat] on a device whose only tool that asks first is `issue_refund`. */
    private fun inChat(turns: List<Turn>, before: Set<String>, approvals: Set<String>) =
        waitingInChat(turns, before, approvals) { it == "issue_refund" }

    private fun person(id: String) = Turn(id, Turn.Speaker.Person(null), "Book it", at)

    private fun withUI(id: String) =
        Turn(
            id,
            Turn.Speaker.Agent,
            "Pick a time",
            at,
            ui = TurnUI(format = "openui", isStreaming = false, content = "root = Card()"),
        )

    private fun withCall(
        id: String,
        call: String,
        status: AgentEvent.ToolCallState.Status,
        tool: String = "reserve_table",
    ) = withCalls(id, call to status, tool = tool)

    private fun withCalls(
        id: String,
        vararg calls: Pair<String, AgentEvent.ToolCallState.Status>,
        tool: String = "reserve_table",
    ) =
        Turn(
            id,
            Turn.Speaker.Agent,
            "",
            at,
            steps =
                calls.map { (call, status) ->
                    TurnStep.ToolCall(
                        AgentEvent.ToolCallState(
                            id = call,
                            tool = tool,
                            turnId = id,
                            status = status,
                            progress = "",
                            startedAt = null,
                            durationMs = 0L,
                            approvedAt = null,
                            rejectedAt = null,
                            error = "",
                        ),
                        at,
                    )
                },
        )

    @Test
    fun `an agent turn with UI since the call started is waiting`() {
        val turns = listOf(person("p1"), withUI("t1"))

        assertEquals(setOf("ui:t1"), inChat(turns, before = emptySet(), approvals = emptySet()))
    }

    @Test
    fun `a turn from before the call is not`() {
        val turns = listOf(withUI("t0"))

        assertEquals(emptySet(), inChat(turns, before = setOf("t0"), approvals = emptySet()))
    }

    @Test
    fun `a person turn after it clears it`() {
        val turns = listOf(withUI("t1"), person("p1"))

        assertEquals(emptySet(), inChat(turns, before = emptySet(), approvals = emptySet()))
    }

    @Test
    fun `a tool call waiting in the chat counts and one asked on the call screen does not`() {
        val waiting = AgentEvent.ToolCallState.Status.Waiting
        val turns = listOf(withCall("t1", "c1", waiting), withCall("t2", "c2", waiting))

        assertEquals(setOf("call:c2"), inChat(turns, before = emptySet(), approvals = setOf("c1")))
        val running = listOf(withCall("t3", "c3", AgentEvent.ToolCallState.Status.InProgress))
        assertEquals(
            emptySet(),
            inChat(running, before = emptySet(), approvals = emptySet()),
            "a running call waits on nobody",
        )
    }

    @Test
    fun `what was there when the chat was opened stops counting`() {
        val turns = listOf(person("p1"), withUI("t1"))
        val seen = inChat(turns, before = emptySet(), approvals = emptySet())

        val later = turns.map { if (it.id == "t1") it.copy(text = "Pick a time for four") else it }

        assertEquals(emptySet(), inChat(later, emptySet(), emptySet()) - seen)
    }

    @Test
    fun `something new after the chat was opened counts again`() {
        val turns = listOf(person("p1"), withUI("t1"))
        val seen = inChat(turns, before = emptySet(), approvals = emptySet())

        val later = turns + withUI("t2")

        assertEquals(setOf("ui:t2"), inChat(later, emptySet(), emptySet()) - seen)
    }

    @Test
    fun `a second call waiting on the same turn after the chat was opened counts again`() {
        val waiting = AgentEvent.ToolCallState.Status.Waiting
        val seen = inChat(listOf(withCall("t1", "c1", waiting)), emptySet(), emptySet())

        val later = listOf(withCalls("t1", "c1" to waiting, "c2" to waiting))

        assertEquals(setOf("call:c2"), inChat(later, emptySet(), emptySet()) - seen)
    }

    @Test
    fun `a call of a tool that asks first is asked out loud on the call and does not count`() {
        val waiting = AgentEvent.ToolCallState.Status.Waiting
        // The router starts it waiting and sends the call only after the person says yes, so it is
        // never among the approvals.
        val turns =
            listOf(
                withCall("t1", "c1", waiting, tool = "issue_refund"),
                withCall("t2", "c2", waiting, tool = "github.create_issue"),
            )

        assertEquals(
            setOf("call:c2"),
            inChat(turns, before = emptySet(), approvals = emptySet()),
            "a connector call held for approval waits in the chat",
        )
    }
}
