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

import io.getstream.agents.android.voice.internal.sfu.SfuLog
import io.getstream.agents.android.voice.internal.sfu.proto.event.HealthCheckRequest
import io.getstream.agents.android.voice.internal.sfu.proto.event.JoinRequest
import io.getstream.agents.android.voice.internal.sfu.proto.event.JoinResponse
import io.getstream.agents.android.voice.internal.sfu.proto.event.LeaveCallRequest
import io.getstream.agents.android.voice.internal.sfu.proto.event.SfuEvent
import io.getstream.agents.android.voice.internal.sfu.proto.event.SfuRequest
import io.getstream.android.core.api.log.StreamLoggerProvider
import io.getstream.android.core.api.model.config.StreamSocketConfig
import io.getstream.android.core.api.model.value.StreamApiKey
import io.getstream.android.core.api.model.value.StreamHttpClientInfoHeader
import io.getstream.android.core.api.model.value.StreamWsUrl
import io.getstream.android.core.api.socket.StreamWebSocket
import io.getstream.android.core.api.socket.listeners.StreamWebSocketListener
import io.getstream.android.core.api.socket.monitor.StreamHealthMonitor
import io.getstream.android.core.api.subscribe.StreamSubscriptionManager
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Response
import okio.ByteString

/**
 * One WebSocket to one SFU, for one join: it sends the join request, waits for the SFU's
 * `JoinResponse`, keeps the socket alive with health checks, and hands on every other event in
 * order. It is one-shot: once [state] is [SfuSocketState.Disconnected] it stays there, and a
 * reconnect is a new session (the orchestrator builds one per attempt, with `reconnect_details` in
 * its join request).
 *
 * Built on Stream core's socket pieces: [StreamWebSocket] for the connection, [StreamHealthMonitor]
 * for the 5 s health check and the 15 s liveness threshold, and [SfuWebSocketFactory] to open
 * [wsEndpoint] as it is. Every frame that arrives counts as a sign of life. There is no event
 * aggregation: the SFU's events are few and must stay in order.
 *
 * Frames are binary protobuf ([SfuCodec]). A frame that does not decode, or an event of a kind
 * added after these protos, is skipped. An SFU `error` event ends the session as
 * [SfuDisconnect.Refused] with the reconnect strategy the SFU named (an unknown one reads as
 * unspecified); what to do next is the orchestrator's call.
 *
 * Nothing below a warning is logged ([SfuLog]): the join request carries the SFU token, and core
 * logs frames at verbose.
 */
internal class SfuSocketSession(
    private val wsEndpoint: String,
    clientHeader: String,
    http: OkHttpClient,
    private val scope: CoroutineScope,
    log: StreamLoggerProvider = SfuLog,
    private val healthIntervalMs: Long = 5_000,
    private val livenessMs: Long = 15_000,
    // As long as Stream Video waits for the answer: a slow SFU is not a refused join.
    private val joinTimeoutMs: Long = 10_000,
) {
    private val logger = log.taggedLogger("SfuSocket")

    private val socket =
        StreamWebSocket(
            logger,
            SfuWebSocketFactory(http, clientHeader),
            StreamSubscriptionManager<StreamWebSocketListener>(logger),
        )

    private val health = StreamHealthMonitor(logger, scope, healthIntervalMs, livenessMs)

    private val _state = MutableStateFlow<SfuSocketState>(SfuSocketState.Idle)

    /** Where this session is. */
    val state: StateFlow<SfuSocketState> = _state.asStateFlow()

    private val queue = Channel<SfuEvent>(Channel.UNLIMITED)

    /**
     * Every event the SFU sent, in order, starting with the one that carries the `JoinResponse`.
     * Health check answers are consumed here, and an `error` event ends the session instead (see
     * [SfuDisconnect.Refused]). Completes once the session is disconnected, after what it holds is
     * read. One collector only: the events are not shared between collectors.
     */
    val events: Flow<SfuEvent> = queue.receiveAsFlow()

    /** The join's outcome: the SFU's answer, or how the socket ended before it. */
    private val joined = CompletableDeferred<Result<JoinResponse>>()

    /** Completes when the connection has closed or failed, so a leave can wait for its frame. */
    private val transportDone = CompletableDeferred<Unit>()

    private val started = AtomicBoolean(false)
    private val lock = Any()
    private var joinTimer: Job? = null

    /** Whether core has a socket to close; closing one it never opened logs an error. */
    @Volatile private var opened = false

    /** Kept here as well as by core, so it is never collected while the socket is open. */
    private val listener =
        object : StreamWebSocketListener {
            override fun onOpen(response: Response) {
                synchronized(lock) {
                    if (_state.value != SfuSocketState.Connecting) return
                    // OkHttp bounds the connect and the upgrade; nothing bounds the wait for the
                    // join's answer on an open socket but this.
                    joinTimer =
                        scope.launch {
                            delay(joinTimeoutMs)
                            finish(SfuDisconnect.JoinTimeout)
                        }
                }
            }

            override fun onMessage(bytes: ByteString) {
                received(bytes)
            }

            override fun onMessage(text: String) {
                // The SFU speaks protobuf only. A text frame is still a sign of life.
                health.acknowledgeHeartbeat()
                logger.w { "A text frame from the SFU was ignored" }
            }

            override fun onClosing(code: Int, reason: String) {
                finish(SfuDisconnect.Transport(null, code))
            }

            override fun onClosed(code: Int, reason: String) {
                finish(SfuDisconnect.Transport(null, code))
                transportDone.complete(Unit)
            }

            override fun onFailure(t: Throwable, response: Response?) {
                finish(SfuDisconnect.Transport(t, null))
                transportDone.complete(Unit)
            }
        }

    /**
     * Opens the socket, sends [join] as its first frame, and returns the SFU's `JoinResponse`, or a
     * failure with [SfuSocketClosed] saying how the socket ended first. Health checks start once
     * the SFU has answered. Only the first call connects; any after it fail at once.
     *
     * A caller cancelled while waiting closes the session.
     */
    suspend fun connect(join: JoinRequest): Result<JoinResponse> {
        if (!started.compareAndSet(false, true)) {
            return Result.failure(IllegalStateException("An SFU socket session connects once"))
        }
        val closedFirst =
            synchronized(lock) {
                // A close() that came in between stands.
                (_state.value is SfuSocketState.Disconnected).also {
                    if (!it) _state.value = SfuSocketState.Connecting
                }
            }
        if (closedFirst) return joined.await()
        socket.subscribe(
            listener,
            StreamSubscriptionManager.Options(
                StreamSubscriptionManager.Options.Retention.KEEP_UNTIL_CANCELLED
            ),
        )
        val config =
            try {
                StreamSocketConfig.custom(
                    url = StreamWsUrl.fromString(wsEndpoint),
                    // Required by core's config, never sent: the SFU reads the join's token.
                    apiKey = StreamApiKey.fromString(UNUSED),
                    authType = UNUSED,
                    clientInfoHeader = UNUSED_HEADER,
                    healthCheckIntervalMs = healthIntervalMs,
                    livenessThresholdMs = livenessMs,
                )
            } catch (_: IllegalArgumentException) {
                // Its message quotes the endpoint.
                finish(SfuDisconnect.Transport(IllegalArgumentException("Not a URL"), null))
                return joined.await()
            }
        socket.open(config).onFailure {
            finish(SfuDisconnect.Transport(it, null))
            return joined.await()
        }
        opened = true
        // OkHttp queues it until the socket is open, so it is the first frame either way.
        socket.send(SfuCodec.encode(SfuRequest(join_request = join))).onFailure {
            finish(SfuDisconnect.Transport(it, null))
        }
        var settled = false
        try {
            return joined.await().also { settled = true }
        } finally {
            if (!settled) close()
        }
    }

    /**
     * Sends [request] once the socket exists. Returns whether OkHttp took it: false before
     * [connect], after the session ended, or when its queue is full.
     */
    fun send(request: SfuRequest): Boolean {
        val now = _state.value
        if (now !is SfuSocketState.Connecting && now !is SfuSocketState.Joined) return false
        return socket.send(SfuCodec.encode(request)).isSuccess
    }

    /**
     * Tells the SFU this participant is leaving ([sessionId], [reason]), then closes the socket
     * with 1000. Waits up to [LEAVE_FLUSH_MS] for the connection to close, so the leave is on the
     * wire before the caller tears anything else down.
     */
    suspend fun leave(sessionId: String, reason: String) {
        val leave = LeaveCallRequest(session_id = sessionId, reason = reason)
        val sent = send(SfuRequest(leave_call_request = leave))
        close()
        if (sent) withTimeoutOrNull(LEAVE_FLUSH_MS) { transportDone.await() }
    }

    /** Closes the socket with 1000 and ends the session as [SfuDisconnect.ByUs]. Idempotent. */
    fun close() {
        // A session closed before it connected never connects.
        started.set(true)
        finish(SfuDisconnect.ByUs)
    }

    private fun received(bytes: ByteString) {
        health.acknowledgeHeartbeat()
        val event = SfuCodec.decode(bytes)
        if (event == null) {
            logger.w { "An SFU frame that does not decode was skipped" }
            return
        }
        val error = event.error
        val response = event.join_response
        when {
            event.health_check_response != null -> Unit
            error != null -> finish(SfuDisconnect.Refused(error.reconnect_strategy, error.error))
            response != null -> {
                synchronized(lock) {
                    if (_state.value != SfuSocketState.Connecting) return
                    joinTimer?.cancel()
                    _state.value = SfuSocketState.Joined(response)
                    queue.trySend(event)
                    health.onHeartbeat {
                        send(SfuRequest(health_check_request = HealthCheckRequest()))
                    }
                    health.onUnhealthy { finish(SfuDisconnect.Unhealthy) }
                    health.acknowledgeHeartbeat()
                    health.start()
                }
                joined.complete(Result.success(response))
            }
            else ->
                synchronized(lock) {
                    if (_state.value !is SfuSocketState.Disconnected) queue.trySend(event)
                }
        }
    }

    /**
     * Ends the session for [cause], once: the first cause stands. Stops the health checks, closes
     * the socket with 1000, completes [events] after what they hold, and fails a join still
     * waiting.
     */
    private fun finish(cause: SfuDisconnect) {
        synchronized(lock) {
            if (_state.value is SfuSocketState.Disconnected) return
            _state.value = SfuSocketState.Disconnected(cause)
            joinTimer?.cancel()
            queue.close()
        }
        if (cause != SfuDisconnect.ByUs) logger.w { "SFU socket ended: ${described(cause)}" }
        health.stop()
        joined.complete(Result.failure(SfuSocketClosed(cause)))
        // Fails harmlessly when the socket is already gone.
        if (opened) socket.close(NORMAL_CLOSURE, cause.closeReason())
    }

    private fun SfuDisconnect.closeReason(): String =
        when (this) {
            SfuDisconnect.ByUs -> "client leaving"
            SfuDisconnect.Unhealthy -> "unhealthy"
            SfuDisconnect.JoinTimeout -> "join timeout"
            is SfuDisconnect.Transport -> "transport"
            is SfuDisconnect.Refused -> "refused"
        }

    private companion object {
        const val NORMAL_CLOSURE = 1000
        const val LEAVE_FLUSH_MS = 1_000L
        const val UNUSED = "sfu"
        val UNUSED_HEADER: StreamHttpClientInfoHeader =
            StreamHttpClientInfoHeader.create(
                product = "stream-agents-android",
                productVersion = "0",
                os = "Android",
                apiLevel = 0,
                deviceModel = "unused",
            )
    }
}
