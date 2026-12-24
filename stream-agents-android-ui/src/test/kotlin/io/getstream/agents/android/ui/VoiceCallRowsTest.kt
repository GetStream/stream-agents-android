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

import io.getstream.agents.android.core.AgentSession
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.StreamAgents
import io.getstream.agents.android.core.VoiceCallRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Where the "Voice chat" rows go among the messages, and how they follow the session. */
class VoiceCallRowsTest {

    @Test
    fun `a record is placed after the newest message when it is first seen`() {
        val messages = listOf(user("u-1"), reply("a-1"))

        val rows = placeNewRecords(emptyList(), listOf(call("c-1")), messages)

        assertEquals(listOf(VoiceCallRow(call("c-1"), anchorId = "a-1")), rows)
    }

    @Test
    fun `with no messages it goes before the messages`() {
        val rows = placeNewRecords(emptyList(), listOf(call("c-1")), emptyList())

        assertEquals(listOf(VoiceCallRow(call("c-1"), anchorId = VOICE_CALL_ANCHOR_START)), rows)
        assertEquals(rows, arrangeVoiceCallRows(emptyList(), rows).leading)
    }

    @Test
    fun `a record made with no messages stays above the messages that follow`() {
        val made = placeNewRecords(emptyList(), listOf(call("c-1")), emptyList())

        // The person types: the message is on its way, then lands, then the reply comes.
        val sending = placeNewRecords(made, listOf(call("c-1")), listOf(pending()))
        val messages = listOf(user("u-1"), reply("a-1"))
        val landed = placeNewRecords(sending, listOf(call("c-1")), messages)

        assertEquals(made, sending)
        assertEquals(made, landed)
        val arranged = arrangeVoiceCallRows(messages, landed)
        assertEquals(landed, arranged.leading)
        assertEquals(emptyMap(), arranged.byMessage)
        assertEquals(emptyList(), arranged.end)
    }

    @Test
    fun `a pending message is not an anchor`() {
        val messages = listOf(user("u-1"), reply("a-1"), pending())

        val rows = placeNewRecords(emptyList(), listOf(call("c-1")), messages)

        assertEquals(listOf(VoiceCallRow(call("c-1"), anchorId = null)), rows)
        // Shown at the end meanwhile.
        val arranged = arrangeVoiceCallRows(messages, rows)
        assertEquals(emptyList(), arranged.leading)
        assertEquals(emptyMap(), arranged.byMessage)
        assertEquals(rows, arranged.end)
    }

    @Test
    fun `a record made while the person's message is on its way is placed after that message once it lands`() {
        val waiting =
            placeNewRecords(emptyList(), listOf(call("c-1")), listOf(reply("a-1"), pending()))

        // The message lands under its own id.
        val landed =
            placeNewRecords(waiting, listOf(call("c-1")), listOf(reply("a-1"), user("u-2")))

        assertEquals(listOf(VoiceCallRow(call("c-1"), anchorId = "u-2")), landed)
    }

    @Test
    fun `a record keeps its place as messages arrive`() {
        val first =
            placeNewRecords(emptyList(), listOf(call("c-1")), listOf(user("u-1"), reply("a-1")))
        val messages = listOf(user("u-1"), reply("a-1"), user("u-2"), reply("a-2"))

        val later = placeNewRecords(first, listOf(call("c-1"), call("c-2")), messages)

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
    fun `a row whose message is gone is arranged at the end`() {
        val rows = listOf(VoiceCallRow(call("c-1"), anchorId = "gone"))

        val arranged = arrangeVoiceCallRows(listOf(user("u-1")), rows)

        assertEquals(emptyMap(), arranged.byMessage)
        assertEquals(rows, arranged.end)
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
            val messages = MutableStateFlow(listOf(user("u-1"), reply("a-1")))
            val rows = MutableStateFlow<List<VoiceCallRow>>(emptyList())
            followVoiceCalls(session, messages, rows, scope)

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

    private fun call(id: String): VoiceCallRecord =
        VoiceCallRecord(
            id = id,
            endedAt = Instant.fromEpochSeconds(1_800_000_000L),
            duration = 272.seconds,
            outcome = VoiceCallRecord.Outcome.Ended,
        )

    private fun user(id: String) = AIMessage(id = id, role = MessageRole.User, text = id)

    private fun reply(id: String) = AIMessage(id = id, role = MessageRole.Assistant, text = id)

    private fun pending() =
        AIMessage(id = "$PENDING_MESSAGE_ID-0", role = MessageRole.User, text = "On its way")

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}
