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

package io.getstream.agents.android.voice.internal.sfu

import com.squareup.wire.Message
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.internal.sfu.proto.event.Error as SfuErrorEvent
import io.getstream.agents.android.voice.internal.sfu.proto.event.HealthCheckResponse
import io.getstream.agents.android.voice.internal.sfu.proto.event.JoinRequest
import io.getstream.agents.android.voice.internal.sfu.proto.event.JoinResponse
import io.getstream.agents.android.voice.internal.sfu.proto.event.SfuEvent
import io.getstream.agents.android.voice.internal.sfu.proto.event.SfuRequest
import io.getstream.agents.android.voice.internal.sfu.proto.models.CallState
import io.getstream.agents.android.voice.internal.sfu.proto.models.Error as SfuError
import io.getstream.agents.android.voice.internal.sfu.proto.models.ErrorCode
import io.getstream.agents.android.voice.internal.sfu.proto.models.ICETrickle
import io.getstream.agents.android.voice.internal.sfu.proto.models.Participant
import io.getstream.agents.android.voice.internal.sfu.proto.models.TrackType
import io.getstream.agents.android.voice.internal.sfu.proto.models.WebsocketReconnectStrategy
import io.getstream.agents.android.voice.internal.sfu.proto.signal.ICERestartRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.ICERestartResponse
import io.getstream.agents.android.voice.internal.sfu.proto.signal.ICETrickleResponse
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SendAnswerRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SendAnswerResponse
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SetPublisherRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SetPublisherResponse
import io.getstream.agents.android.voice.internal.sfu.proto.signal.UpdateMuteStatesRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.UpdateMuteStatesResponse
import io.getstream.agents.android.voice.internal.sfu.rtc.FakeSignalClient
import io.getstream.agents.android.voice.transport.CoordinatorJoin
import io.getstream.agents.android.voice.transport.JoinCredentials
import io.getstream.agents.android.voice.until
import io.ktor.http.ContentType
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receive
import io.ktor.server.response.respondBytes
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * A whole SFU on 127.0.0.1, with the coordinator that hands it out, for [SfuCall]: a real WebSocket
 * server that answers each join itself, as the agent's call would, and a real Twirp API that
 * answers every signalling call the way the SFU does. It keeps everything that reached it.
 *
 * The test drives the socket the device is on now: [send] an event on it, [kill] it, or have the
 * next joins [refuseJoins] by closing as soon as they arrive.
 */
internal class FakeSfu : AutoCloseable {
    /** Each join request, one per socket, in order. */
    val joins = CopyOnWriteArrayList<JoinRequest>()

    /** Every request the device sent on any socket, health checks left out. */
    val requests = CopyOnWriteArrayList<SfuRequest>()

    /** Each signalling call by its RPC name, in order. */
    val rpcs = CopyOnWriteArrayList<Pair<String, Message<*, *>>>()

    /** The device's port each signalling call came from, in order: one per connection. */
    val rpcPorts = CopyOnWriteArrayList<Int>()

    /** How many joins the coordinator was asked for. */
    val coordinatorJoins = AtomicInteger()

    /** How many of the next joins close their socket instead of answering. */
    val refuseJoins = AtomicInteger()

    /** How many of the next joins the SFU takes and never answers, its socket left open. */
    val stallJoins = AtomicInteger()

    /** How many of the next joins the SFU answers with an error of its own. */
    val errorJoins = AtomicInteger()

    /** How long the SFU says it keeps a session for a fast reconnect; 0 says nothing. */
    @Volatile var fastReconnectDeadlineSeconds = 0

    /** The participant the agent is, on the call before the device. */
    val agent =
        Participant(
            user_id = "agent",
            session_id = "agent-session",
            track_lookup_prefix = "agentprefix",
            published_tracks = listOf(TrackType.TRACK_TYPE_AUDIO),
        )

    /** What the open socket sends next. Replaced for each socket. */
    @Volatile private var current: Channel<Frame>? = null

    private val server: EmbeddedServer<*, *> =
        embeddedServer(CIO, port = 0, host = "127.0.0.1") {
            install(WebSockets)
            routing {
                webSocket("/ws") {
                    val out = Channel<Frame>(Channel.UNLIMITED)
                    val reading = launch {
                        try {
                            for (frame in incoming) {
                                if (frame !is Frame.Binary) continue
                                val request = SfuRequest.ADAPTER.decode(frame.readBytes())
                                if (request.health_check_request != null) {
                                    out.send(Frame.Binary(true, HEALTHY))
                                    continue
                                }
                                requests += request
                                val join = request.join_request ?: continue
                                joins += join
                                if (refuseJoins.getAndUpdate { (it - 1).coerceAtLeast(0) } > 0) {
                                    out.send(Frame.Close(CloseReason(4001, "refused")))
                                    continue
                                }
                                if (stallJoins.getAndUpdate { (it - 1).coerceAtLeast(0) } > 0) {
                                    continue
                                }
                                if (errorJoins.getAndUpdate { (it - 1).coerceAtLeast(0) } > 0) {
                                    out.send(Frame.Binary(true, SfuEvent.ADAPTER.encode(REFUSED)))
                                    continue
                                }
                                current = out
                                out.send(Frame.Binary(true, SfuEvent.ADAPTER.encode(joined(join))))
                            }
                        } catch (_: Exception) {
                            // The connection ended without a close handshake.
                        }
                        out.close()
                    }
                    for (frame in out) {
                        if (frame is Frame.Close) {
                            close(CloseReason(4001, "refused"))
                            break
                        }
                        outgoing.send(frame)
                    }
                    reading.cancel()
                }
                post("/twirp/stream.video.sfu.signal.SignalServer/{rpc}") {
                    val rpc = call.parameters["rpc"].orEmpty()
                    val body = call.receive<ByteArray>()
                    val (request, answer) = answer(rpc, body)
                    rpcPorts += call.request.local.remotePort
                    rpcs += rpc to request
                    call.respondBytes(answer.encode(), PROTOBUF)
                }
            }
        }

    private val port: Int

    init {
        server.start(wait = false)
        port = runBlocking { server.engine.resolvedConnectors().first().port }
    }

    /** The coordinator: every join gets this SFU. */
    val coordinator: CoordinatorJoin =
        object : CoordinatorJoin {
            override suspend fun join(
                callType: String,
                callId: String,
                create: Boolean,
                connectionId: String?,
                migratingFrom: String?,
            ): JoinCredentials {
                coordinatorJoins.incrementAndGet()
                return JoinCredentials(
                    sfuUrl = "http://127.0.0.1:$port",
                    wsEndpoint = "ws://127.0.0.1:$port/ws",
                    edgeName = EDGE,
                    token = TOKEN,
                    iceServers = emptyList(),
                )
            }
        }

    /** Sends [event] on the socket the device is on now. */
    fun send(event: SfuEvent) {
        checkNotNull(current) { "no socket is joined" }
            .trySend(Frame.Binary(true, SfuEvent.ADAPTER.encode(event)))
    }

    /** Closes the socket the device is on now, as an SFU going away does. */
    fun kill() {
        checkNotNull(current) { "no socket is joined" }
            .trySend(Frame.Close(CloseReason(4001, "killed")))
    }

    /** The signalling calls named [rpc] so far, as their requests. */
    inline fun <reified T> sent(rpc: String): List<T> =
        rpcs.filter { it.first == rpc }.map { it.second }.filterIsInstance<T>()

    /** Waits until [count] signalling calls named [rpc] arrived, and returns them. */
    suspend inline fun <reified T> await(rpc: String, count: Int = 1): List<T> {
        until(10) { sent<T>(rpc).size >= count }
        return sent(rpc)
    }

    override fun close() {
        current?.close()
        server.stop(0, 0)
    }

    private fun joined(join: JoinRequest): SfuEvent {
        val me =
            Participant(
                user_id = "juno-owner",
                session_id = join.session_id,
                track_lookup_prefix = "meprefix",
                published_tracks = listOf(TrackType.TRACK_TYPE_AUDIO),
            )
        return SfuEvent(
            join_response =
                JoinResponse(
                    call_state = CallState(participants = listOf(agent, me)),
                    reconnected = join.reconnect_details != null,
                    fast_reconnect_deadline_seconds = fastReconnectDeadlineSeconds,
                )
        )
    }

    private fun answer(rpc: String, body: ByteArray): Pair<Message<*, *>, Message<*, *>> =
        when (rpc) {
            "SetPublisher" -> {
                val request = SetPublisherRequest.ADAPTER.decode(body)
                request to
                    SetPublisherResponse(
                        sdp = FakeSignalClient.PUBLISHER_ANSWER,
                        session_id = request.session_id,
                    )
            }
            "SendAnswer" -> SendAnswerRequest.ADAPTER.decode(body) to SendAnswerResponse()
            "IceTrickle" -> ICETrickle.ADAPTER.decode(body) to ICETrickleResponse()
            "UpdateMuteStates" ->
                UpdateMuteStatesRequest.ADAPTER.decode(body) to UpdateMuteStatesResponse()
            "IceRestart" -> ICERestartRequest.ADAPTER.decode(body) to ICERestartResponse()
            else -> error("no such RPC: $rpc")
        }

    companion object {
        const val TOKEN = "sfu-token"
        const val EDGE = "sfu-fake-edge"
        private val PROTOBUF = ContentType("application", "protobuf")

        /** The SFU's own refusal of a join. */
        private val REFUSED =
            SfuEvent(
                error =
                    SfuErrorEvent(
                        error =
                            SfuError(
                                code = ErrorCode.ERROR_CODE_PERMISSION_DENIED,
                                message = "not allowed on this call",
                            ),
                        reconnect_strategy =
                            WebsocketReconnectStrategy.WEBSOCKET_RECONNECT_STRATEGY_DISCONNECT,
                    )
            )
        private val HEALTHY: ByteArray =
            SfuEvent.ADAPTER.encode(SfuEvent(health_check_response = HealthCheckResponse()))
    }
}
