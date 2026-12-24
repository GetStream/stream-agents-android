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

    private fun person(id: String) = Turn(id, Turn.Speaker.Person(null), "Book it", at)

    private fun withUI(id: String) =
        Turn(
            id,
            Turn.Speaker.Agent,
            "Pick a time",
            at,
            ui = TurnUI(format = "openui", isStreaming = false, content = "root = Card()"),
        )

    private fun withCall(id: String, call: String, status: AgentEvent.ToolCallState.Status) =
        Turn(
            id,
            Turn.Speaker.Agent,
            "",
            at,
            steps =
                listOf(
                    TurnStep.ToolCall(
                        AgentEvent.ToolCallState(
                            id = call,
                            tool = "reserve_table",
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
                ),
        )

    @Test
    fun `an agent turn with UI since the call started is waiting`() {
        val turns = listOf(person("p1"), withUI("t1"))

        assertEquals(setOf("t1"), waitingInChat(turns, before = emptySet(), approvals = emptySet()))
    }

    @Test
    fun `a turn from before the call is not`() {
        val turns = listOf(withUI("t0"))

        assertEquals(emptySet(), waitingInChat(turns, before = setOf("t0"), approvals = emptySet()))
    }

    @Test
    fun `a person turn after it clears it`() {
        val turns = listOf(withUI("t1"), person("p1"))

        assertEquals(emptySet(), waitingInChat(turns, before = emptySet(), approvals = emptySet()))
    }

    @Test
    fun `a tool call waiting in the chat counts and one asked on the call screen does not`() {
        val waiting = AgentEvent.ToolCallState.Status.Waiting
        val turns = listOf(withCall("t1", "c1", waiting), withCall("t2", "c2", waiting))

        assertEquals(
            setOf("t2"),
            waitingInChat(turns, before = emptySet(), approvals = setOf("c1")),
        )
        val running = listOf(withCall("t3", "c3", AgentEvent.ToolCallState.Status.InProgress))
        assertEquals(
            emptySet(),
            waitingInChat(running, before = emptySet(), approvals = emptySet()),
            "a running call waits on nobody",
        )
    }

    @Test
    fun `what was there when the chat was opened stops counting`() {
        val turns = listOf(person("p1"), withUI("t1"))
        val seen = waitingInChat(turns, before = emptySet(), approvals = emptySet())

        val later = turns.map { if (it.id == "t1") it.copy(text = "Pick a time for four") else it }

        assertEquals(emptySet(), waitingInChat(later, emptySet(), emptySet()) - seen)
    }

    @Test
    fun `something new after the chat was opened counts again`() {
        val turns = listOf(person("p1"), withUI("t1"))
        val seen = waitingInChat(turns, before = emptySet(), approvals = emptySet())

        val later = turns + withUI("t2")

        assertEquals(setOf("t2"), waitingInChat(later, emptySet(), emptySet()) - seen)
    }
}
