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

package io.getstream.agents.android.voice.internal.sfu.socket

import io.getstream.agents.android.voice.internal.sfu.proto.event.Error as ErrorEvent
import io.getstream.agents.android.voice.internal.sfu.proto.event.HealthCheckRequest
import io.getstream.agents.android.voice.internal.sfu.proto.event.JoinRequest
import io.getstream.agents.android.voice.internal.sfu.proto.event.JoinResponse
import io.getstream.agents.android.voice.internal.sfu.proto.event.ParticipantJoined
import io.getstream.agents.android.voice.internal.sfu.proto.event.SfuEvent
import io.getstream.agents.android.voice.internal.sfu.proto.event.SfuRequest
import io.getstream.agents.android.voice.internal.sfu.proto.models.Error as SfuError
import io.getstream.agents.android.voice.internal.sfu.proto.models.ErrorCode
import io.getstream.agents.android.voice.internal.sfu.proto.models.WebsocketReconnectStrategy
import io.getstream.agents.android.voice.until
import java.net.ServerSocket
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okio.ByteString
import okio.ByteString.Companion.toByteString

class SfuSocketSessionTest {
    private val sfu = FakeSfuSocket()
    private val http = OkHttpClient()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val join = JoinRequest(token = "sfu-token", session_id = "session-1")
    private val joinResponse =
        SfuEvent(join_response = JoinResponse(fast_reconnect_deadline_seconds = 30))

    @AfterTest
    fun tearDown() {
        scope.cancel()
        sfu.close()
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
    }

    private fun session(
        healthIntervalMs: Long = 5_000,
        livenessMs: Long = 15_000,
        joinTimeoutMs: Long = 5_000,
    ) =
        SfuSocketSession(
            wsEndpoint = sfu.endpoint,
            clientHeader = CLIENT_HEADER,
            http = http,
            scope = scope,
            healthIntervalMs = healthIntervalMs,
            livenessMs = livenessMs,
            joinTimeoutMs = joinTimeoutMs,
        )

    private fun participant(n: Int) =
        SfuEvent(participant_joined = ParticipantJoined(call_cid = "default:call-$n"))

    /** Connects and answers the join, returning the session joined. */
    private suspend fun joined(session: SfuSocketSession): SfuSocketSession {
        val connecting = scope.async { session.connect(join) }
        sfu.nextRequest()
        sfu.send(joinResponse)
        assertTrue(connecting.await().isSuccess)
        return session
    }

    @Test
    fun `the join request is the first frame, on the endpoint as given`() =
        runBlocking<Unit> {
            val session = session()
            val connecting = scope.async { session.connect(join) }

            val first = sfu.nextRequest()
            assertEquals(join, first.join_request)
            assertEquals(first, sfu.received.first())
            val handshake = sfu.handshakes.single()
            assertEquals("/ws", handshake.path)
            assertEquals(mapOf("tag" to listOf("kept")), handshake.query)
            assertEquals(CLIENT_HEADER, handshake.header("X-Stream-Client"))
            assertNull(handshake.header("Authorization"))
            assertEquals(SfuSocketState.Connecting, session.state.value)

            sfu.send(joinResponse)
            val response = connecting.await().getOrThrow()

            assertEquals(30, response.fast_reconnect_deadline_seconds)
            assertEquals(SfuSocketState.Joined(response), session.state.value)
            assertTrue(sfu.texts.isEmpty())
        }

    @Test
    fun `events start with the join answer and keep their order`() =
        runBlocking<Unit> {
            val session = joined(session())
            (1..5).forEach { sfu.send(participant(it)) }
            sfu.script.trySend(FakeSfuSocket.Step.Close(1000, "call ended"))

            val events = session.events.toList()

            assertEquals(joinResponse, events.first())
            assertEquals((1..5).map { participant(it) }, events.drop(1))
            assertEquals(
                SfuSocketState.Disconnected(SfuDisconnect.Transport(null, 1000)),
                session.state.value,
            )
        }

    @Test
    fun `a join with no answer times out and closes the socket`() =
        runBlocking<Unit> {
            val session = session(joinTimeoutMs = 300)

            val result = session.connect(join)

            val failure = assertIs<SfuSocketClosed>(result.exceptionOrNull())
            assertEquals(SfuDisconnect.JoinTimeout, failure.disconnect)
            assertEquals(
                SfuSocketState.Disconnected(SfuDisconnect.JoinTimeout),
                session.state.value,
            )
            until { sfu.socketsClosed.isNotEmpty() }
            assertEquals(1000, sfu.socketsClosed.single()?.code?.toInt())
        }

    @Test
    fun `a health check goes out every interval and answers keep it joined`() =
        runBlocking<Unit> {
            sfu.answerHealthChecks = true
            val session = joined(session(healthIntervalMs = 100, livenessMs = 400))

            until { sfu.received.count { it.health_check_request != null } >= 8 }

            assertIs<SfuSocketState.Joined>(session.state.value)
            session.close()
            // Health check answers are consumed: only the join answer reached the events.
            assertEquals(listOf(joinResponse), session.events.toList())
        }

    @Test
    fun `no health check goes out before the join is answered`() =
        runBlocking<Unit> {
            val session = session(healthIntervalMs = 50, livenessMs = 200, joinTimeoutMs = 2_000)
            scope.async { session.connect(join) }
            sfu.nextRequest()

            delay(400)

            assertEquals(1, sfu.received.size)
            assertEquals(SfuSocketState.Connecting, session.state.value)
        }

    @Test
    fun `silence past the liveness threshold is unhealthy`() =
        runBlocking<Unit> {
            val session = joined(session(healthIntervalMs = 100, livenessMs = 400))

            until { session.state.value is SfuSocketState.Disconnected }

            assertEquals(SfuSocketState.Disconnected(SfuDisconnect.Unhealthy), session.state.value)
            assertTrue(sfu.received.count { it.health_check_request != null } >= 2)
            until { sfu.socketsClosed.isNotEmpty() }
            assertEquals(1000, sfu.socketsClosed.single()?.code?.toInt())
        }

    @Test
    fun `an error event before the answer refuses the join with its strategy`() =
        runBlocking<Unit> {
            val session = session()
            val connecting = scope.async { session.connect(join) }
            sfu.nextRequest()
            val error =
                SfuError(
                    code = ErrorCode.ERROR_CODE_CALL_NOT_FOUND,
                    message = "no call",
                    should_retry = false,
                )
            sfu.send(
                SfuEvent(
                    error =
                        ErrorEvent(
                            error = error,
                            reconnect_strategy =
                                WebsocketReconnectStrategy.WEBSOCKET_RECONNECT_STRATEGY_REJOIN,
                        )
                )
            )

            val failure = assertIs<SfuSocketClosed>(connecting.await().exceptionOrNull())

            val refused =
                SfuDisconnect.Refused(
                    WebsocketReconnectStrategy.WEBSOCKET_RECONNECT_STRATEGY_REJOIN,
                    error,
                )
            assertEquals(refused, failure.disconnect)
            assertEquals(SfuSocketState.Disconnected(refused), session.state.value)
        }

    @Test
    fun `an error event after the join ends the session, events read first`() =
        runBlocking<Unit> {
            val session = joined(session())
            sfu.send(participant(1))
            sfu.send(
                SfuEvent(
                    error =
                        ErrorEvent(
                            reconnect_strategy =
                                WebsocketReconnectStrategy.WEBSOCKET_RECONNECT_STRATEGY_FAST
                        )
                )
            )

            val events = session.events.toList()

            assertEquals(listOf(joinResponse, participant(1)), events)
            assertEquals(
                SfuSocketState.Disconnected(
                    SfuDisconnect.Refused(
                        WebsocketReconnectStrategy.WEBSOCKET_RECONNECT_STRATEGY_FAST,
                        null,
                    )
                ),
                session.state.value,
            )
        }

    @Test
    fun `a garbage frame and an unknown event are skipped`() =
        runBlocking<Unit> {
            val session = joined(session())
            val events =
                scope.async(start = CoroutineStart.UNDISPATCHED) { session.events.toList() }
            sfu.script.trySend(FakeSfuSocket.Step.SendBytes(GARBAGE))
            sfu.script.trySend(FakeSfuSocket.Step.SendBytes(UNKNOWN_EVENT))
            sfu.send(participant(1))
            sfu.script.trySend(FakeSfuSocket.Step.Close(1000, "done"))

            assertEquals(listOf(joinResponse, participant(1)), events.await())
        }

    @Test
    fun `leave sends the leave request, then closes with 1000`() =
        runBlocking<Unit> {
            val session = joined(session())

            session.leave("session-1", "user")

            val leave = assertNotNull(sfu.nextRequest().leave_call_request)
            assertEquals("session-1", leave.session_id)
            assertEquals("user", leave.reason)
            until { sfu.socketsClosed.isNotEmpty() }
            assertEquals(1000, sfu.socketsClosed.single()?.code?.toInt())
            assertEquals(SfuSocketState.Disconnected(SfuDisconnect.ByUs), session.state.value)
            assertFalse(session.send(healthRequest()))
        }

    @Test
    fun `a session connects once`() =
        runBlocking<Unit> {
            val closed = session()
            closed.close()

            assertIs<IllegalStateException>(closed.connect(join).exceptionOrNull())
            assertEquals(SfuSocketState.Disconnected(SfuDisconnect.ByUs), closed.state.value)
            assertTrue(sfu.handshakes.isEmpty())
        }

    @Test
    fun `a socket the SFU closes is a transport end with its code`() =
        runBlocking<Unit> {
            val session = joined(session())

            sfu.script.trySend(FakeSfuSocket.Step.Close(4001, "gone"))
            until { session.state.value is SfuSocketState.Disconnected }

            assertEquals(
                SfuSocketState.Disconnected(SfuDisconnect.Transport(null, 4001)),
                session.state.value,
            )
        }

    @Test
    fun `an endpoint nobody listens on fails the join as transport`() =
        runBlocking<Unit> {
            val port = ServerSocket(0).use { it.localPort }
            val session = SfuSocketSession("ws://127.0.0.1:$port/ws", CLIENT_HEADER, http, scope)

            val failure = assertIs<SfuSocketClosed>(session.connect(join).exceptionOrNull())

            val transport = assertIs<SfuDisconnect.Transport>(failure.disconnect)
            assertNotNull(transport.error)
        }

    @Test
    fun `the codec reads what it writes and skips what it cannot read`() {
        val bytes = SfuCodec.encode(healthRequest())

        assertEquals(healthRequest(), SfuRequest.ADAPTER.decode(bytes))
        assertEquals(
            joinResponse,
            SfuCodec.decode(SfuEvent.ADAPTER.encode(joinResponse).toByteString()),
        )
        assertNull(SfuCodec.decode(GARBAGE.toByteString()))
        assertNull(SfuCodec.decode(UNKNOWN_EVENT.toByteString()))
        assertNull(SfuCodec.decode(ByteString.EMPTY))
    }

    private fun healthRequest() = SfuRequest(health_check_request = HealthCheckRequest())

    private companion object {
        const val CLIENT_HEADER =
            "stream-agents-android-v0.9.3|os=Android 14|api_version=34|device_model=test"

        /** A field 1 whose length runs past the end: not protobuf. */
        val GARBAGE = byteArrayOf(0x0a, 0x7f, 0x01)

        /** An `SfuEvent` whose only field, 99, is a payload added after these protos. */
        val UNKNOWN_EVENT = byteArrayOf(0x9a.toByte(), 0x06, 0x00)
    }
}
