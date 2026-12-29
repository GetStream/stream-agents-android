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

package io.getstream.agents.android.core

import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

private const val SESSION =
    """{"id":"s1","call_id":"","call_type":"default","user_id":"u1","agent_id":"a1","state":"live","modality":"text","created_at":"2026-09-24T04:03:19Z","text":true}"""

class VoiceCallsTest {
    private val router = TestRouter().apply { answer = { Reply(200, SESSION) } }
    private val agents = StreamAgents(url = router.url, customerId = "acme")

    @AfterTest
    fun stop() {
        agents.close()
        router.close()
    }

    /** A session that is never started, so nothing but these calls changes its state. */
    private suspend fun session(): AgentSession =
        AgentSession(agents.backend, agents.sessions.get("s1"), emptyList())

    private fun call(connectedAt: Long = 1_000L): ActiveVoiceCall =
        ActiveVoiceCall(connectedAt, MutableStateFlow(false), onSetMuted = {}, onHangUp = {})

    @Test
    fun `a session starts with no call and no records`() = runBlocking {
        val chat = session()

        assertNull(chat.activeCall.value)
        assertEquals(emptyList(), chat.voiceCalls.value)
        chat.close()
    }

    @Test
    fun `attaching a call shows it and detaching it clears it`() = runBlocking {
        val chat = session()
        val call = call()

        chat.attachCall(call)
        assertSame(call, chat.activeCall.value)

        chat.detachCall(call)
        assertNull(chat.activeCall.value)
        chat.close()
    }

    @Test
    fun `detaching a call that was replaced keeps the newer one`() = runBlocking {
        val chat = session()
        // Alike in every field, so only being the same object tells them apart.
        val muted = MutableStateFlow(false)
        val onSetMuted: (Boolean) -> Unit = {}
        val onHangUp: () -> Unit = {}
        val first = ActiveVoiceCall(1_000L, muted, onSetMuted, onHangUp)
        val second = ActiveVoiceCall(1_000L, muted, onSetMuted, onHangUp)

        chat.attachCall(first)
        chat.attachCall(second)
        chat.detachCall(first)

        assertSame(second, chat.activeCall.value)
        chat.close()
    }

    @Test
    fun `records are kept oldest first`() = runBlocking {
        val chat = session()
        val ended =
            VoiceCallRecord(
                "c1",
                Instant.parse("2026-12-24T10:00:00Z"),
                42.seconds,
                VoiceCallRecord.Outcome.Ended,
            )
        val failed =
            VoiceCallRecord(
                "c2",
                Instant.parse("2026-12-24T10:05:00Z"),
                null,
                VoiceCallRecord.Outcome.Failed,
            )

        chat.recordCall(ended)
        chat.recordCall(failed)

        assertEquals(listOf(ended, failed), chat.voiceCalls.value)
        chat.close()
    }

    @Test
    fun `records with the same fields are equal and hash alike`() {
        val at = Instant.parse("2026-12-24T10:00:00Z")
        val one = VoiceCallRecord("c1", at, 42.seconds, VoiceCallRecord.Outcome.Ended)
        val same = VoiceCallRecord("c1", at, 42.seconds, VoiceCallRecord.Outcome.Ended)

        assertEquals(one, same)
        assertEquals(one.hashCode(), same.hashCode())
        assertEquals(
            "VoiceCallRecord(id=c1, endedAt=2026-12-24T10:00:00Z, duration=42s, outcome=Ended)",
            one.toString(),
        )
        assertNotEquals(one, VoiceCallRecord("c1", at, 43.seconds, VoiceCallRecord.Outcome.Ended))
        assertNotEquals(one, VoiceCallRecord("c1", at, null, VoiceCallRecord.Outcome.Cancelled))
        assertNotEquals(one, VoiceCallRecord("c2", at, 42.seconds, VoiceCallRecord.Outcome.Ended))
    }

    @Test
    fun `a call's mute and hang-up reach whoever made it`() {
        val muted = MutableStateFlow(false)
        var hungUp = false
        val call =
            ActiveVoiceCall(
                connectedAt = 1_000L,
                isMuted = muted,
                onSetMuted = { muted.value = it },
                onHangUp = { hungUp = true },
            )

        call.setMuted(true)
        assertTrue(call.isMuted.value)
        call.setMuted(false)
        assertFalse(call.isMuted.value)

        call.hangUp()
        assertTrue(hungUp)
    }
}
