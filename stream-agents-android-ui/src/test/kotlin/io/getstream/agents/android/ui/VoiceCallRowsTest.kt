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

import io.getstream.agents.android.core.ActiveVoiceCall
import io.getstream.agents.android.core.AgentSession
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.StreamAgents
import io.getstream.agents.android.core.VoiceCallRecord
import io.getstream.agents.android.core.turnMessages
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Where the "Voice chat" rows go among the messages, and how they follow the session. */
class VoiceCallRowsTest {

    @Test
    fun `a record is placed after the newest message when it is first seen`() {
        val messages = listOf(user("u-1"), reply("a-1"))

        val rows = place(emptyList(), listOf(call("c-1")), messages)

        assertEquals(listOf(VoiceCallRow(call("c-1"), anchorId = "a-1")), rows)
    }

    @Test
    fun `with no messages it goes before the messages`() {
        val rows = place(emptyList(), listOf(call("c-1")), emptyList())

        assertEquals(listOf(VoiceCallRow(call("c-1"), anchorId = VOICE_CALL_ANCHOR_START)), rows)
        assertEquals(rows, arrangeVoiceCallRows(emptyList(), rows).leading)
    }

    @Test
    fun `a record made with no messages stays above the messages that follow`() {
        val made = place(emptyList(), listOf(call("c-1")), emptyList())

        // The person types: the message is on its way, then lands, then the reply comes.
        val sending = place(made, listOf(call("c-1")), listOf(pending()))
        val messages = listOf(user("u-1"), reply("a-1"))
        val landed = place(sending, listOf(call("c-1")), messages)

        assertEquals(listOf(VOICE_CALL_ANCHOR_START), landed.map { it.anchorId })
        val arranged = arrangeVoiceCallRows(messages, landed)
        assertEquals(landed, arranged.leading)
        assertEquals(emptyMap(), arranged.byMessage)
        assertEquals(emptyList(), arranged.end)
    }

    @Test
    fun `a pending message is not an anchor`() {
        val messages = listOf(user("u-1"), reply("a-1"), pending())

        val rows = place(emptyList(), listOf(call("c-1")), messages)

        assertEquals(listOf<String?>(null), rows.map { it.anchorId })
        // Shown at the end meanwhile.
        val arranged = arrangeVoiceCallRows(messages, rows)
        assertEquals(emptyList(), arranged.leading)
        assertEquals(emptyMap(), arranged.byMessage)
        assertEquals(rows, arranged.end)
    }

    @Test
    fun `a record made while the person's message is on its way is placed after that message once it lands`() {
        val waiting = place(emptyList(), listOf(call("c-1")), listOf(reply("a-1"), pending()))

        // The message lands under its own id.
        val landed = place(waiting, listOf(call("c-1")), listOf(reply("a-1"), user("u-2")))

        assertEquals(listOf<String?>("u-2"), landed.map { it.anchorId })
    }

    @Test
    fun `a record keeps its place as messages arrive`() {
        val first = place(emptyList(), listOf(call("c-1")), listOf(user("u-1"), reply("a-1")))
        val messages = listOf(user("u-1"), reply("a-1"), user("u-2"), reply("a-2"))

        val later = place(first, listOf(call("c-1"), call("c-2")), messages)

        assertEquals(
            listOf(
                VoiceCallRow(call("c-1"), anchorId = "a-1"),
                VoiceCallRow(call("c-2"), anchorId = "a-2"),
            ),
            later,
        )
        val arranged = arrangeVoiceCallRows(messages, later)
        assertEquals(setOf("a-1", "a-2"), arranged.byMessage.keys)
        assertEquals(emptyList(), arranged.end)
    }

    @Test
    fun `the call's last lines written after it was recorded go above its row`() {
        val call = call("c-1")
        val atEnd = listOf(user("u-1"), reply("a-1"))
        val made = placeNewRecords(emptyList(), listOf(call), atEnd, now = ENDED + 1.seconds)

        // The person's last words and the agent's last reply land after the record.
        val late = atEnd + user("u-2") + reply("a-2")
        val moved = placeNewRecords(made, listOf(call), late, now = ENDED + 12.seconds)

        assertEquals(listOf<String?>("a-2"), moved.map { it.anchorId })
    }

    @Test
    fun `a message the person writes after the call goes below its row`() {
        val call = call("c-1")
        val atEnd = listOf(user("u-1"), reply("a-1"))
        val made = placeNewRecords(emptyList(), listOf(call), atEnd, now = ENDED + 1.seconds)

        // The person types at once: the message is on its way, then lands, then the reply comes.
        val sending =
            placeNewRecords(made, listOf(call), atEnd + pending(), now = ENDED + 2.seconds)
        val answered = atEnd + user("u-2") + reply("a-2")
        val landed = placeNewRecords(sending, listOf(call), answered, now = ENDED + 4.seconds)

        assertEquals(listOf<String?>("a-1"), landed.map { it.anchorId })
        assertTrue(landed.single().settled)
    }

    @Test
    fun `a message sent during the call and still on its way goes above the row`() {
        val call = call("c-1")
        val made =
            placeNewRecords(
                emptyList(),
                listOf(call),
                listOf(reply("a-1"), pending()),
                now = ENDED + 1.seconds,
            )

        // It lands, and the agent's reply to it comes after the record.
        val landed =
            placeNewRecords(
                made,
                listOf(call),
                listOf(reply("a-1"), user("u-2"), reply("a-2")),
                now = ENDED + 3.seconds,
            )

        assertEquals(listOf<String?>("a-2"), landed.map { it.anchorId })
    }

    @Test
    fun `the next call's lines go below the row once that call starts`() {
        val call = call("c-1", VoiceCallRecord.Outcome.Failed)
        val atEnd = listOf(user("u-1"), reply("a-1"))
        val made = placeNewRecords(emptyList(), listOf(call), atEnd, now = ENDED + 1.seconds)

        // The person calls again at once, and that call's lines land within the first's window.
        val started =
            placeNewRecords(made, listOf(call), atEnd, now = ENDED + 2.seconds, callStarted = true)
        val spoken = atEnd + user("u-2") + reply("a-2")
        val later = placeNewRecords(started, listOf(call), spoken, now = ENDED + 10.seconds)

        assertEquals(listOf<String?>("a-1"), later.map { it.anchorId })
        assertTrue(later.single().settled)
    }

    @Test
    fun `once the call's last lines are in later messages go below its row`() {
        val call = call("c-1")
        val made = placeNewRecords(emptyList(), listOf(call), listOf(reply("a-1")), now = ENDED)

        val later =
            placeNewRecords(
                made,
                listOf(call),
                listOf(reply("a-1"), reply("a-2")),
                now = ENDED + VOICE_CALL_LATE_MESSAGES,
            )

        assertEquals(listOf<String?>("a-1"), later.map { it.anchorId })
    }

    @Test
    fun `a row whose message is on an older page is hidden`() {
        val rows = listOf(VoiceCallRow(call("c-1"), anchorId = "gone"))

        val arranged = arrangeVoiceCallRows(listOf(user("u-1")), rows)

        assertTrue(arranged.isEmpty)
    }

    @Test
    fun `a row stays hidden while only the newest page is kept, and shows once its message is loaded again`() {
        val before = (1..5).map { user("m-$it") }
        val rows = listOf(VoiceCallRow(call("c-1"), anchorId = "m-3"))

        // After a reconnect with more than a page of new messages, only the newest page is kept.
        val newest = (1..3).map { user("n-$it") }
        val kept = keepPlaces(rows, before, newest, olderMessages = true)

        assertEquals(rows, kept)
        assertTrue(arrangeVoiceCallRows(newest, kept).isEmpty)

        // The person scrolls up and the older pages load again.
        val all = before + newest
        val reloaded = keepPlaces(kept, newest, all, olderMessages = false)
        assertEquals(mapOf("m-3" to rows), arrangeVoiceCallRows(all, reloaded).byMessage)
    }

    @Test
    fun `a row whose message was deleted stays after the message before it`() {
        val before = listOf(user("m-1"), reply("m-2"), user("m-3"))
        val rows = listOf(VoiceCallRow(call("c-1"), anchorId = "m-2"))
        val messages = listOf(user("m-1"), user("m-3"))

        val kept = keepPlaces(rows, before, messages, olderMessages = false)

        assertEquals(listOf<String?>("m-1"), kept.map { it.anchorId })
        assertEquals(setOf("m-1"), arrangeVoiceCallRows(messages, kept).byMessage.keys)
    }

    @Test
    fun `a row after the first message stays first when that message is deleted`() {
        val before = listOf(user("m-1"), reply("m-2"))
        val rows = listOf(VoiceCallRow(call("c-1"), anchorId = "m-1"))

        val kept = keepPlaces(rows, before, listOf(reply("m-2")), olderMessages = false)

        assertEquals(listOf<String?>(VOICE_CALL_ANCHOR_START), kept.map { it.anchorId })
    }

    @Test
    fun `no row is placed before the first messages are in`() = runBlocking {
        val server = LocalAgentServer()
        val agents = StreamAgents(url = server.url, customerId = "acme")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val session = agents.agent("orders").chat()
            val messages = MutableStateFlow<List<AIMessage>?>(null)
            val rows = MutableStateFlow<List<VoiceCallRow>>(emptyList())
            followVoiceCalls(
                MutableStateFlow<AgentSession?>(session),
                messages,
                MutableStateFlow(false),
                rows,
                scope,
                now = { LATER },
            )

            session.recordCall(call("c-1"))
            delay(200)
            assertEquals(emptyList(), rows.value)

            messages.value = listOf(user("u-1"), reply("a-1"))
            val placed = withTimeout(TIMEOUT_MS) { rows.first { it.isNotEmpty() } }
            assertEquals(listOf<String?>("a-1"), placed.map { it.anchorId })
            session.close()
        } finally {
            scope.cancel()
            agents.close()
            server.close()
        }
    }

    @Test
    fun `a call recorded before the state follows the session goes after the newest message`() =
        runBlocking {
            val server = LocalAgentServer()
            val agents = StreamAgents(url = server.url, customerId = "acme")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                // A session with one turn and one call recorded, wrapped afterwards.
                val session = agents.agent("orders").chat()
                withTimeout(TIMEOUT_MS) { server.socketReady.await() }
                server.send(
                    """{"type":"heard","turn_id":"u1","text":"Where is my order?","participant":{"id":"u1","user_id":"u1","name":"Thierry"}}""",
                    """{"type":"responding","turn_id":"t1"}""",
                    """{"type":"response_delta","turn_id":"t1","text":"On its way."}""",
                    """{"type":"responded","turn_id":"t1","text":"On its way."}""",
                )
                withTimeout(TIMEOUT_MS) {
                    session.turnMessages.first { turns -> turns.any { it.id == "t1" } }
                }
                session.recordCall(call("c-1"))

                val state = AgentSessionState.fromSession(session = session, scope = scope)

                val rows = withTimeout(TIMEOUT_MS) { state.voiceCallRows.first { it.isNotEmpty() } }
                assertEquals(listOf<String?>("t1"), rows.map { it.anchorId })
                state.close()
                session.close()
            } finally {
                scope.cancel()
                agents.close()
                server.close()
            }
        }

    @Test
    fun `rows stay when the state moves to a new session`() = runBlocking {
        val server = LocalAgentServer()
        val agents = StreamAgents(url = server.url, customerId = "acme")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val first = agents.agent("orders").chat()
            val second = agents.agent("orders").chat()
            val session = MutableStateFlow<AgentSession?>(first)
            val messages = MutableStateFlow<List<AIMessage>?>(listOf(user("u-1"), reply("a-1")))
            val rows = MutableStateFlow<List<VoiceCallRow>>(emptyList())
            followVoiceCalls(session, messages, MutableStateFlow(false), rows, scope) { LATER }

            first.recordCall(call("c-1"))
            withTimeout(TIMEOUT_MS) { rows.first { it.size == 1 } }

            // A retry opens another session, which has no calls of its own yet.
            messages.value = listOf(user("u-1"), reply("a-1"), user("u-2"), reply("a-2"))
            session.value = second
            second.recordCall(call("c-2"))

            val both = withTimeout(TIMEOUT_MS) { rows.first { it.size == 2 } }
            assertEquals(
                listOf(
                    VoiceCallRow(call("c-1"), anchorId = "a-1"),
                    VoiceCallRow(call("c-2"), anchorId = "a-2"),
                ),
                both,
            )
            first.close()
            second.close()
        } finally {
            scope.cancel()
            agents.close()
            server.close()
        }
    }

    @Test
    fun `a row stays above the next call's lines when that call starts within its window`() =
        runBlocking {
            val server = LocalAgentServer()
            val agents = StreamAgents(url = server.url, customerId = "acme")
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val session = agents.agent("orders").chat()
                val messages = MutableStateFlow<List<AIMessage>?>(listOf(user("u-1"), reply("a-1")))
                val rows = MutableStateFlow<List<VoiceCallRow>>(emptyList())
                val clock = MutableStateFlow(ENDED + 1.seconds)
                followVoiceCalls(
                    MutableStateFlow<AgentSession?>(session),
                    messages,
                    MutableStateFlow(false),
                    rows,
                    scope,
                    now = { clock.value },
                )

                // Joining fails, and the person calls again at once.
                session.recordCall(call("c-1", VoiceCallRecord.Outcome.Failed))
                withTimeout(TIMEOUT_MS) { rows.first { it.size == 1 } }
                val second = activeCall()
                session.attachCall(second)
                delay(200)

                // The second call's lines land while the first is still in its window.
                clock.value = ENDED + 10.seconds
                messages.value = listOf(user("u-1"), reply("a-1"), user("u-2"), reply("a-2"))

                // The second call ends and gets its own row.
                session.detachCall(second)
                session.recordCall(call("c-2"))
                // Its row may show a moment before the lines it follows.
                val both =
                    withTimeout(TIMEOUT_MS) {
                        rows.first { it.size == 2 && it.last().anchorId == "a-2" }
                    }
                assertEquals(
                    listOf("c-1" to "a-1", "c-2" to "a-2"),
                    both.map { it.record.id to it.anchorId },
                )
                session.close()
            } finally {
                scope.cancel()
                agents.close()
                server.close()
            }
        }

    @Test
    fun `a call the session records shows as a row on the state`() = runBlocking {
        val server = LocalAgentServer()
        val agents = StreamAgents(url = server.url, customerId = "acme")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val state = AgentSessionState.create(scope = scope) { agents.agent("orders").chat() }
            withTimeout(TIMEOUT_MS) {
                state.connection.first { it is SessionConnectionState.Ready }
            }

            state.session.value!!.recordCall(call("c-1"))

            val rows = withTimeout(TIMEOUT_MS) { state.voiceCallRows.first { it.isNotEmpty() } }
            assertEquals(listOf(call("c-1")), rows.map { it.record })
            state.close()
        } finally {
            scope.cancel()
            agents.close()
            server.close()
        }
    }

    /** [placeNewRecords] long after the calls ended, when the rows no longer move. */
    private fun place(
        rows: List<VoiceCallRow>,
        records: List<VoiceCallRecord>,
        messages: List<AIMessage>,
    ): List<VoiceCallRow> = placeNewRecords(rows, records, messages, now = LATER)

    private fun call(
        id: String,
        outcome: VoiceCallRecord.Outcome = VoiceCallRecord.Outcome.Ended,
    ): VoiceCallRecord =
        VoiceCallRecord(
            id = id,
            endedAt = ENDED,
            duration = if (outcome == VoiceCallRecord.Outcome.Ended) 272.seconds else null,
            outcome = outcome,
        )

    private fun activeCall() =
        ActiveVoiceCall(
            connectedAt = 0L,
            isMuted = MutableStateFlow(false),
            onSetMuted = {},
            onHangUp = {},
        )

    private fun user(id: String) = AIMessage(id = id, role = MessageRole.User, text = id)

    private fun reply(id: String) = AIMessage(id = id, role = MessageRole.Assistant, text = id)

    private fun pending() =
        AIMessage(id = "$PENDING_MESSAGE_ID-0", role = MessageRole.User, text = "On its way")

    private companion object {
        const val TIMEOUT_MS = 5_000L
        /** When every call here ended: in the past, so a state's own clock is past its window. */
        val ENDED: Instant = Instant.fromEpochSeconds(1_700_000_000L)
        val LATER: Instant = ENDED + 1.hours
    }
}
