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

import io.getstream.agents.android.core.ActiveVoiceCall
import io.getstream.agents.android.core.AgentSession
import io.getstream.agents.android.core.AgentsException
import io.getstream.agents.android.core.StreamAgents
import io.getstream.agents.android.core.VoiceCallRecord
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

private const val CALL =
    """{"id":"s1","call_id":"s1","call_type":"agent","user_id":"john","agent_id":"a1","state":"live","modality":"voice","created_at":"2026-09-24T04:03:19Z","text":false}"""

class VoiceCallBookTest {

    @Test
    fun `a call that connects is shown on its session until it is left`() = onSession { session ->
        val joined = MutableStateFlow(false)
        val failure = MutableStateFlow<Throwable?>(null)
        val recording = VoiceCallRecorder()
        val connectedAt = MutableStateFlow<Long?>(null)
        follow(session, recording, connectedAt, joined, failure)
        assertNull(session.activeCall.value, "shown before it connected")

        joined.value = true

        until { session.activeCall.value != null }
        assertEquals(session.activeCall.value?.connectedAt, connectedAt.value)
        val shown = assertNotNull(recording.leaving())
        assertSame(session.activeCall.value, shown)
        assertEquals(VoiceCallRecord.Outcome.Ended, recording.left(now(), 0L)?.outcome)
    }

    @Test
    fun `a call whose socket stopped for good stays shown while joined and is recorded once it drops`() =
        onSession { session ->
            val joined = MutableStateFlow(true)
            val failure = MutableStateFlow<Throwable?>(null)
            val connectedAt = MutableStateFlow<Long?>(null)
            follow(session, VoiceCallRecorder(), connectedAt, joined, failure)
            until { session.activeCall.value != null }

            // As VoiceSession does when the session's socket stops for good: the call goes on.
            failure.value = AgentsException.SocketClosed(1012, "the router is restarting")
            delay(300)
            assertNotNull(session.activeCall.value, "the call was taken off while still joined")
            assertNotNull(connectedAt.value)
            assertEquals(emptyList(), session.voiceCalls.value)

            joined.value = false

            until { session.voiceCalls.value.isNotEmpty() }
            val record = session.voiceCalls.value.single()
            assertEquals(VoiceCallRecord.Outcome.Ended, record.outcome)
            assertNotNull(record.duration, "a call that connected has a length")
            assertNull(session.activeCall.value)
            assertNull(connectedAt.value)
        }

    @Test
    fun `a call that failed before it connected is recorded as failed and never shown`() =
        onSession { session ->
            val connectedAt = MutableStateFlow<Long?>(null)
            follow(
                session,
                VoiceCallRecorder(),
                connectedAt,
                MutableStateFlow(false),
                MutableStateFlow(AgentsException.Transport(IllegalStateException("no key"))),
            )

            until { session.voiceCalls.value.isNotEmpty() }
            assertEquals(VoiceCallRecord.Outcome.Failed, session.voiceCalls.value.single().outcome)
            assertNull(session.voiceCalls.value.single().duration)
            assertNull(session.activeCall.value)
            assertNull(connectedAt.value)
        }

    private lateinit var scope: CoroutineScope

    private fun follow(
        session: AgentSession,
        recording: VoiceCallRecorder,
        connectedAt: MutableStateFlow<Long?>,
        joined: MutableStateFlow<Boolean>,
        failure: MutableStateFlow<Throwable?>,
    ) {
        val book =
            VoiceCallBook(session, recording, Any(), connectedAt, isCurrent = { true }) { at ->
                ActiveVoiceCall(at, MutableStateFlow(false), onSetMuted = {}, onHangUp = {})
            }
        scope.launch { book.follow(joined, failure) }
    }

    private fun now() = kotlin.time.Clock.System.now()

    /** Runs [test] on a session a router answers as one on a call. */
    private fun onSession(test: suspend (AgentSession) -> Unit) = runBlocking {
        val router = TestRouter().apply { answer = { Reply(200, CALL) } }
        val agents = StreamAgents(url = router.url, customerId = "acme")
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        try {
            test(agents.sessions.resume("s1"))
        } finally {
            scope.cancel()
            agents.close()
            router.close()
        }
    }
}
