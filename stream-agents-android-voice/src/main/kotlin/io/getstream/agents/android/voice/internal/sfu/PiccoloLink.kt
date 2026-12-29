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

package io.getstream.agents.android.voice.internal.sfu

import android.content.Context
import io.getstream.agents.android.voice.AGENT_AUDIBLE
import io.getstream.agents.android.voice.PERSON_AUDIBLE
import io.getstream.agents.android.voice.internal.sfu.coordinator.CoordinatorJoin
import io.getstream.agents.android.voice.internal.sfu.coordinator.JoinCredentials
import io.getstream.agents.android.voice.internal.sfu.coordinator.SfuJoinException
import io.getstream.piccolo.CallEvent
import io.getstream.piccolo.PiccoloAudioConfig
import io.getstream.piccolo.PiccoloAuth
import io.getstream.piccolo.PiccoloCall
import io.getstream.piccolo.PiccoloCallConfig
import io.getstream.piccolo.RemoteMute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException

private const val MAX_RETRIES = 5
private const val ATTACH_TIMEOUT_MS = 10_000L
private const val LEVEL_INTERVAL_MS = 100L
private const val HTTP_PORT = 80
private const val HTTPS_PORT = 443
private const val MAX_PORT = 65_535

/** A single coordinator join and its Piccolo connection, including same-edge reconnects. */
internal class PiccoloLink(
    private val coordinator: CoordinatorJoin,
    private val connectionId: String?,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    onRemoteMute: (PiccoloLink) -> Unit = { link -> link.setMuted(true) },
    private val connect: (String, String, Boolean, () -> String) -> PiccoloConnection,
) : VoiceCall {
    private val job = SupervisorJob()
    private val work = CoroutineScope(job + dispatcher)
    private val closing = Mutex()
    private val current = MutableStateFlow(SfuCallState())
    private val events = PiccoloEvents(current) { onRemoteMute(this) }
    private val target = MutableStateFlow<Boolean?>(null)

    @Volatile private var connection: PiccoloConnection? = null

    override val state = current.asStateFlow()
    override val ended = events.ended
    override val needsRejoin = events.needsRejoin

    constructor(
        context: Context,
        coordinator: CoordinatorJoin,
        connectionId: String?,
        onRemoteMute: (PiccoloLink) -> Unit,
    ) : this(
        coordinator = coordinator,
        connectionId = connectionId,
        onRemoteMute = onRemoteMute,
        connect = { address, cid, muted, token ->
            RealPiccoloConnection(
                context = context,
                address = address,
                cid = cid,
                muted = muted,
                token = token,
            )
        },
    )

    override suspend fun join(
        callType: String,
        callId: String,
        create: Boolean,
        muted: Boolean,
        migratingFrom: String?,
    ) {
        if (!current.compareAndSet(SfuCallState(), SfuCallState(SfuConnection.Joining))) {
            check(events.phase == SfuConnection.Left) { "A Piccolo call joins once" }
            return
        }
        target.compareAndSet(null, muted)
        val joining =
            work.async {
                val credentials =
                    coordinator.join(
                        callType = callType,
                        callId = callId,
                        create = create,
                        connectionId = connectionId,
                        migratingFrom = migratingFrom,
                    )
                attach(credentials, "$callType:$callId")
            }
        var isJoined = false
        try {
            joining.await()
            isJoined = true
        } catch (cancelled: CancellationException) {
            // Giving up this join is local. Cancellation of the caller must still propagate.
            if (job.isActive) {
                throw cancelled
            }
            currentCoroutineContext().ensureActive()
        } finally {
            if (!isJoined) {
                close()
            }
        }
    }

    private suspend fun attach(credentials: JoinCredentials, cid: String) {
        val edge = credentials.edgeName
        events.edge = edge.ifBlank { null }
        val call =
            try {
                connect(credentials.piccoloAddress(), cid, target.value == true) {
                    events.token(credentials.token)
                }
            } catch (failure: LinkageError) {
                throw SfuJoinException(
                    httpStatus = null,
                    code = null,
                    message = "Piccolo is unavailable",
                    cause = failure,
                    isRetryable = false,
                )
            }
        connection = call
        currentCoroutineContext().ensureActive()
        // One writer. A change during a blocking mute replaces the pending target.
        work.launch {
            val requests = target.filterNotNull()
            requests.collect { muted ->
                if (call.isMuted != muted) {
                    call.setMuted(muted)
                }
            }
        }
        call.join(events)
        val attachment = events.attachment
        withTimeoutOrNull(ATTACH_TIMEOUT_MS) { attachment.await() }
            ?: throw IOException("The SFU did not answer the join in 10 seconds")
        work.launch {
            while (events.isConnected) {
                events.updateSpeakers(agentLevel(), personLevel())
                delay(LEVEL_INTERVAL_MS)
            }
        }
    }

    override fun setMuted(muted: Boolean) {
        target.value = muted
    }

    override fun agentLevel(): Float? {
        val rms = connection?.agentRms
        return rms?.takeIf { level -> level > AGENT_AUDIBLE }
    }

    override fun personLevel(): Float? {
        val rms = connection?.personRms
        return rms?.takeIf { level -> level > PERSON_AUDIBLE && target.value == false }
    }

    override fun abandon() {
        current.value = SfuCallState(SfuConnection.Left)
        job.cancel()
    }

    override suspend fun leave(reason: String) {
        close()
    }

    // Wait for synchronous startup and any pending audio operation before freeing the client.
    private suspend fun close() {
        abandon()
        withContext(NonCancellable + dispatcher) {
            job.join()
            closing.withLock {
                val call = connection
                connection = null
                call?.close()
            }
        }
    }
}

/** The token provider runs on its own thread. Only the first reason to leave a link counts. */
internal class PiccoloEvents(
    private val current: MutableStateFlow<SfuCallState>,
    private val onRemoteMute: () -> Unit,
) {
    val attachment = CompletableDeferred<Unit>()
    private val end = Channel<Unit>(Channel.CONFLATED)
    private val rejoin = Channel<RejoinSignal>(Channel.CONFLATED)
    val ended = end.receiveAsFlow()
    val needsRejoin = rejoin.receiveAsFlow()
    var edge: String? = null

    val phase: SfuConnection
        get() {
            val snapshot = current.value
            return snapshot.connection
        }

    val isConnected: Boolean
        get() = phase == SfuConnection.Connected

    @Synchronized
    fun token(initial: String): String {
        if (isConnected) {
            lost("token refresh", edge)
        }
        return if (phase == SfuConnection.Joining) {
            initial
        } else {
            ""
        }
    }

    @Synchronized
    fun attached(mediaCapable: Boolean) {
        if (!mediaCapable) {
            lost("media unavailable")
        } else if (
            current.compareAndSet(
                SfuCallState(SfuConnection.Joining),
                SfuCallState(SfuConnection.Connected),
            )
        ) {
            attachment.complete(Unit)
        }
    }

    @Synchronized
    fun closed(code: String) {
        when (code) {
            "leave",
            "call_ended",
            "kicked",
            "forbidden",
            "unauthorized",
            "call_full",
            "e2ee_required",
            "replaced",
            "invalid" -> refused(code)
            "drain" -> lost(code, edge)
            else -> lost(code)
        }
    }

    @Synchronized
    fun error(code: String) {
        when (code) {
            "e2ee_unsupported",
            "mic_permission_denied",
            "audio_error",
            "audio_start_failed" -> refused(code)
            "media_unavailable",
            "subscribe_failed",
            "transport_failed" -> lost(code)
            "migrate_host_denied" -> lost(code, edge)
        }
    }

    fun muted(mute: RemoteMute) {
        // Piccolo applies remote mutes to all tracks (0) or the microphone (1).
        if (mute.trackId in 0..1 && (phase == SfuConnection.Joining || isConnected)) {
            onRemoteMute()
        }
    }

    private fun refused(code: String) {
        val cause =
            SfuJoinException(
                httpStatus = null,
                code = null,
                message = "The call ended ($code)",
                isRetryable = false,
            )
        if (finish(cause, SfuConnection.Left)) {
            end.trySend(Unit)
        }
    }

    private fun lost(code: String, migratingFrom: String? = null) {
        val cause = IOException("The call lost its connection ($code)")
        if (finish(cause, SfuConnection.Failed(cause))) {
            rejoin.trySend(RejoinSignal(cause, migratingFrom, SfuCall.OFFLINE_LIMIT_MS))
        }
    }

    private fun finish(cause: IOException, end: SfuConnection): Boolean {
        val previous =
            current.getAndUpdate { previousState ->
                val connection = previousState.connection
                if (connection == SfuConnection.Joining || connection == SfuConnection.Connected) {
                    SfuCallState(end)
                } else {
                    previousState
                }
            }
        if (previous.connection == SfuConnection.Joining) {
            attachment.completeExceptionally(cause)
        }
        return previous.connection == SfuConnection.Connected
    }

    fun updateSpeakers(agent: Float?, person: Float?) {
        val speakers =
            mapOf(
                "agent" to speaker("agent", agent, isLocal = false),
                "person" to speaker("person", person, isLocal = true),
            )
        current.update { snapshot ->
            if (snapshot.connection == SfuConnection.Connected) {
                snapshot.copy(participants = speakers)
            } else {
                snapshot
            }
        }
    }
}

private fun speaker(id: String, level: Float?, isLocal: Boolean) =
    SfuParticipant(
        sessionId = id,
        userId = id,
        trackLookupPrefix = "",
        publishesAudio = true,
        audioLevel = level ?: 0f,
        isSpeaking = level != null,
        isLocal = isLocal,
    )

/** The native client is constructed only for a real connection. */
internal interface PiccoloConnection {
    val isMuted: Boolean
    val agentRms: Float?
    val personRms: Float?

    suspend fun join(events: PiccoloEvents)

    suspend fun setMuted(muted: Boolean)

    suspend fun close()
}

private class RealPiccoloConnection(
    context: Context,
    address: String,
    cid: String,
    muted: Boolean,
    token: () -> String,
) : PiccoloConnection {
    private val config =
        PiccoloCallConfig(
            url = address,
            callCid = cid,
            maxRetries = MAX_RETRIES,
            auth = PiccoloAuth.provider(token),
            audio = PiccoloAudioConfig(dtx = false, startMuted = muted, manageAudioFocus = false),
        )

    private val call = PiccoloCall(config, context)
    private val audio = call.audio
    private val levels = audio.levels
    private var unsubscribe: (() -> Unit)? = null

    override val isMuted: Boolean
        get() = audio.isMuted

    override val agentRms: Float?
        get() = levels?.outRms

    override val personRms: Float?
        get() = levels?.micRms

    override suspend fun join(events: PiccoloEvents) {
        withContext(Dispatchers.Main) {
            unsubscribe =
                call.onCallEvent { event ->
                    when (event) {
                        is CallEvent.Attached -> events.attached(event.mediaCapable)
                        is CallEvent.Closed -> events.closed(event.code)
                        is CallEvent.Error -> events.error(event.code)
                        is CallEvent.RemoteMuted -> events.muted(event.mute)
                        is CallEvent.StateChanged,
                        is CallEvent.StateUpdated,
                        is CallEvent.GrantsChanged,
                        is CallEvent.CustomEvent -> Unit
                    }
                }
            call.join()
        }
    }

    override suspend fun setMuted(muted: Boolean) {
        withContext(Dispatchers.Main) { audio.setMuted(muted) }
    }

    override suspend fun close() {
        // DeviceAudio shares the main thread with call events. Native shutdown can block.
        try {
            withContext(Dispatchers.Main) {
                unsubscribe?.invoke()
                val driver = audio.driver
                driver?.stop()
            }
        } finally {
            call.close()
        }
    }
}

/** Piccolo expects only the SFU host and port, without a path or query. */
internal fun JoinCredentials.piccoloAddress(): String =
    address(wsEndpoint)
        ?: address(sfuUrl)
        ?: throw SfuJoinException(null, null, "The SFU has no valid address")

private fun address(endpoint: String): String? {
    val uri =
        try {
            URI(endpoint)
        } catch (_: URISyntaxException) {
            null
        }
    return uri?.authorityAddress()
}

private fun URI.authorityAddress(): String? =
    host?.let { host ->
        val name =
            if (':' in host && !host.startsWith('[')) {
                "[$host]"
            } else {
                host
            }
        val port = effectivePort()
        "$name:$port".takeIf { port in 1..MAX_PORT }
    }

private fun URI.effectivePort(): Int =
    when {
        port != -1 -> port
        scheme?.lowercase() in setOf("http", "ws") -> HTTP_PORT
        else -> HTTPS_PORT
    }
