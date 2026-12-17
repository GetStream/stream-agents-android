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

import io.getstream.agents.android.voice.Arrived
import io.getstream.agents.android.voice.internal.sfu.proto.event.HealthCheckResponse
import io.getstream.agents.android.voice.internal.sfu.proto.event.SfuEvent
import io.getstream.agents.android.voice.internal.sfu.proto.event.SfuRequest
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.path
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/**
 * A real WebSocket server on 127.0.0.1 standing in for an SFU, the `TestRouter` way: it records
 * what arrived (the handshake, and every binary frame decoded as an `SfuRequest`) and answers with
 * what the test scripted. With [answerHealthChecks] it answers each health check itself, as a live
 * SFU does.
 */
internal class FakeSfuSocket : AutoCloseable {
    /** Something the test tells the socket to do. */
    sealed interface Step {
        data class Send(val event: SfuEvent) : Step

        /** Bytes as they are, for frames that are not a readable `SfuEvent`. */
        class SendBytes(val bytes: ByteArray) : Step

        data class Close(val code: Short, val reason: String) : Step
    }

    val handshakes = CopyOnWriteArrayList<Arrived>()

    /** Every request the client sent, in order, health checks included. */
    val received = CopyOnWriteArrayList<SfuRequest>()

    /** Every request but health checks, in order, to wait on. */
    val requests = Channel<SfuRequest>(Channel.UNLIMITED)

    /** Text frames, which a client of this protocol never sends. */
    val texts = CopyOnWriteArrayList<String>()

    /** What the socket does next, in order. */
    val script = Channel<Step>(Channel.UNLIMITED)

    /** How each socket ended, as the server saw it, or null when it ended without a close frame. */
    val socketsClosed = CopyOnWriteArrayList<CloseReason?>()

    @Volatile var answerHealthChecks: Boolean = false

    private val server: EmbeddedServer<*, *> =
        embeddedServer(CIO, port = 0, host = "127.0.0.1") {
            install(WebSockets)
            routing {
                webSocket("/ws") {
                    handshakes +=
                        Arrived(
                            "GET",
                            call.request.path(),
                            call.request.queryParameters.entries().associate { it.key to it.value },
                            call.request.headers.entries().associate {
                                it.key to it.value.joinToString(",")
                            },
                            "",
                        )
                    val reading = launch {
                        try {
                            for (frame in incoming) {
                                when (frame) {
                                    is Frame.Binary -> {
                                        val request = SfuRequest.ADAPTER.decode(frame.readBytes())
                                        received += request
                                        if (request.health_check_request == null) {
                                            requests.send(request)
                                        } else if (answerHealthChecks) {
                                            outgoing.send(Frame.Binary(true, HEALTHY))
                                        }
                                    }
                                    is Frame.Text -> texts += String(frame.readBytes())
                                    else -> Unit
                                }
                            }
                        } catch (_: Exception) {
                            // The connection ended without a close handshake.
                        }
                        closeReason.invokeOnCompletion { failed ->
                            @OptIn(ExperimentalCoroutinesApi::class)
                            socketsClosed +=
                                if (failed == null) closeReason.getCompleted() else null
                        }
                    }
                    for (step in script) {
                        when (step) {
                            is Step.Send ->
                                outgoing.send(
                                    Frame.Binary(true, SfuEvent.ADAPTER.encode(step.event))
                                )
                            is Step.SendBytes -> outgoing.send(Frame.Binary(true, step.bytes))
                            is Step.Close -> {
                                close(CloseReason(step.code, step.reason))
                                break
                            }
                        }
                    }
                    reading.join()
                }
            }
        }

    /** Where the client connects: the endpoint as the SFU's join answer would name it. */
    val endpoint: String

    init {
        server.start(wait = false)
        val port = runBlocking { server.engine.resolvedConnectors().first().port }
        endpoint = "ws://127.0.0.1:$port/ws?tag=kept"
    }

    /** The next request (not a health check) the client sent, waiting for it. */
    suspend fun nextRequest(): SfuRequest = withTimeout(5.seconds) { requests.receive() }

    fun send(event: SfuEvent) {
        script.trySend(Step.Send(event))
    }

    override fun close() {
        script.close()
        server.stop(0, 0)
    }

    private companion object {
        val HEALTHY: ByteArray =
            SfuEvent.ADAPTER.encode(
                SfuEvent(
health_check_response = HealthCheckResponse()
                )
            )
    }
}
