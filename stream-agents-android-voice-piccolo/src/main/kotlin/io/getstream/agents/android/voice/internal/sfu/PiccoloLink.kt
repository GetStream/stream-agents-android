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

import android.content.Context
import android.util.Log
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.transport.CoordinatorJoin
import io.getstream.agents.android.voice.transport.DrainingEdgeException
import io.getstream.agents.android.voice.transport.JoinCredentials
import io.getstream.agents.android.voice.transport.NetworkSignal
import io.getstream.agents.android.voice.transport.RejoinSignal
import io.getstream.agents.android.voice.transport.SfuJoinException
import io.getstream.agents.android.voice.transport.VoiceCall
import io.getstream.agents.android.voice.transport.VoiceMeter
import io.getstream.agents.android.voice.transport.awaitOnline
import io.getstream.piccolo.AudioTap
import io.getstream.piccolo.CallEvent
import io.getstream.piccolo.ConnectionState
import io.getstream.piccolo.DeviceAudioDriver
import io.getstream.piccolo.PiccoloAudioConfig
import io.getstream.piccolo.PiccoloAuth
import io.getstream.piccolo.PiccoloCall
import io.getstream.piccolo.PiccoloCallConfig
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val MAX_RETRIES = 5
/** How long a join waits for the SFU to answer. */
private const val JOIN_ANSWER_MS = 10_000L
private const val LEVEL_INTERVAL_MS = 100L
private const val HTTP_PORT = 80
private const val HTTPS_PORT = 443
private const val MAX_PORT = 65_535
private const val TAG = "StreamAgents"

/** A single coordinator join and its Piccolo connection, including same-edge reconnects. */
internal class PiccoloLink(
    private val coordinator: CoordinatorJoin,
    private val connectionId: String?,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
    network: NetworkSignal,
    private val connect: (String, String, () -> String) -> PiccoloConnection,
) : VoiceCall {
    override val joinsOnce = true
    private val job = SupervisorJob()
    private val work = CoroutineScope(job + dispatcher)
    private val closing = Mutex()
    private val main = CoroutineScope(job + mainDispatcher)

    // The session installs its identity check before publishing this link as pending.
    var onRemoteMute: () -> Unit = { setMuted(true) }
    private val events =
        PiccoloEvents(
            work = work,
            network = network,
            reconcile = ::reconcile,
            onRemoteMute = { onRemoteMute() },
            transport = { connection?.transport },
        )
    private val target = MutableStateFlow<Boolean?>(null)
    private val initialToken = AtomicBoolean(true)
    private val agentMeter = VoiceMeter(audible = VoiceCall.AGENT_AUDIBLE)
    private val personMeter = VoiceMeter(audible = VoiceCall.PERSON_AUDIBLE)

    // Runs on Piccolo's real-time audio threads, with the buffer it plays or sends: it must not
    // block, allocate or throw. The microphone may still be on for a moment after a mute.
    private val tap = AudioTap { isAgent, samples, count ->
        if (isAgent) {
            agentMeter.measure(samples, count)
        } else if (target.value == false) {
            personMeter.measure(samples, count)
        }
    }

    @Volatile private var committed = false

    @Volatile private var connection: PiccoloConnection? = null

    override val speakers = events.speakers
    override val ended = events.ended
    override val needsRejoin = events.needsRejoin

    override suspend fun join(
        callType: String,
        callId: String,
        create: Boolean,
        muted: Boolean,
        migratingFrom: String?,
    ) {
        if (!events.begin()) {
            check(events.phase == PiccoloPhase.Left) { "A Piccolo call joins once" }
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
        var primary: Throwable? = null
        try {
            joining.await()
            isJoined = true
        } catch (cancelled: CancellationException) {
            // Giving up this join is local. Cancellation of the caller must still propagate.
            if (job.isActive || !currentCoroutineContext().isActive) {
                primary = cancelled
                throw cancelled
            }
            currentCoroutineContext().ensureActive()
        } catch (failure: Throwable) {
            primary = failure
            throw failure
        } finally {
            if (!isJoined) {
                try {
                    leave()
                } catch (closeFailure: Throwable) {
                    val cause = primary
                    if (cause != null) {
                        cause.addSuppressed(closeFailure)
                    } else {
                        throw closeFailure
                    }
                }
            }
        }
    }

    private suspend fun attach(credentials: JoinCredentials, cid: String) {
        events.edge = credentials.edgeName.ifBlank { null }
        currentCoroutineContext().ensureActive()
        try {
            val call = connect(credentials.piccoloAddress(), cid) { token(credentials.token) }
            connection = call
            currentCoroutineContext().ensureActive()
            call.tap = tap
            withContext(mainDispatcher) { call.join(events) }
        } catch (failure: LinkageError) {
            throw SfuJoinException(
                httpStatus = null,
                code = null,
                message = "Piccolo is unavailable",
                cause = failure,
                isRetryable = false,
            )
        }
        val attachment = events.attachment
        withTimeoutOrNull(JOIN_ANSWER_MS) { attachment.await() }
            ?: run {
                Log.w(TAG, "Piccolo join timed out (transport=${connection?.transport ?: "none"})")
                throw IOException("The SFU did not answer the join in 10 seconds")
            }
        work.launch {
            while (events.isConnected) {
                // Not the levels: reading one takes it from the voice UI.
                val isPersonSpeaking = target.value == false && personMeter.isSpeaking
                events.updateSpeakers(agentMeter.isAudible, isPersonSpeaking)
                delay(LEVEL_INTERVAL_MS)
            }
        }
    }

    private fun token(initial: String): String =
        when {
            !events.isActive -> {
                ""
            }
            initialToken.compareAndSet(true, false) -> {
                initial
            }
            else -> {
                // A pending Attached must be handled before the refresh. Only the first one counts.
                main.launch { events.lost("token refresh") }
                ""
            }
        }

    override fun setMuted(muted: Boolean) {
        // What was said before the mute is not heard again after it.
        if (!muted && target.value != false) personMeter.reset()
        target.value = muted
        main.launch { reconcile() }
    }

    override fun commit() {
        committed = true
        if (events.isActive) {
            main.launch { reconcile() }
        }
    }

    // Main also delivers remote mutes. Stay muted until the session commits this link.
    private fun reconcile() {
        val call = connection
        if (call != null && events.isActive) {
            val desired = target.value ?: return
            val effective = if (committed) desired else true
            if (call.isMuted != effective) {
                call.setMuted(effective)
            }
        }
    }

    override fun agentLevel(): Float? = if (events.isConnected) agentMeter.read() else null

    override fun personLevel(): Float? =
        if (events.isConnected && target.value == false) personMeter.read() else null

    override fun abandon() {
        events.retire()
        job.cancel()
    }

    // Wait for synchronous startup and any pending audio operation before freeing the client.
    override suspend fun leave(reason: String) {
        abandon()
        withContext(NonCancellable + dispatcher) {
            job.join()
            closing.withLock {
                val call = connection
                connection = null
                call?.tap = null
                call?.close()
            }
        }
    }
}

/** Where a Piccolo call is. */
internal enum class PiccoloPhase {
    Idle,
    Joining,
    Connected,
    Failed,
    Left,
}

/** Native events arrive on Main. Token requests and retirement can come from other threads. */
internal class PiccoloEvents(
    private val work: CoroutineScope,
    private val network: NetworkSignal,
    private val reconcile: () -> Unit,
    private val onRemoteMute: () -> Unit,
    private val transport: () -> String? = { null },
) {
    val attachment = CompletableDeferred<Unit>()
    private val end = Channel<Throwable?>(Channel.CONFLATED)
    private val rejoin = Channel<RejoinSignal>(Channel.CONFLATED)
    val ended = end.receiveAsFlow()
    val needsRejoin = rejoin.receiveAsFlow()
    private val talking = MutableStateFlow(NOBODY)
    val speakers = talking.asStateFlow()
    private var deadline: Job? = null
    // Only the audio device's events use it, on Main.
    private var hadMicrophone = false
    var edge: String? = null

    @Volatile
    var phase: PiccoloPhase = PiccoloPhase.Idle
        private set

    val isConnected: Boolean
        get() = phase == PiccoloPhase.Connected

    val isActive: Boolean
        get() = phase.isActive

    @Synchronized
    fun begin(): Boolean {
        val idle = phase == PiccoloPhase.Idle
        if (idle) {
            phase = PiccoloPhase.Joining
        }
        return idle
    }

    fun attached(mediaCapable: Boolean) {
        val connected =
            synchronized(this) {
                deadline?.cancel()
                deadline = null
                if (mediaCapable && isActive) {
                    phase = PiccoloPhase.Connected
                    true
                } else {
                    false
                }
            }
        if (!mediaCapable) {
            lost("media unavailable")
        } else if (connected) {
            reconcile()
            attachment.complete(Unit)
        }
    }

    fun stateChanged(to: String) {
        val watcher =
            synchronized(this) {
                if (to != "reconnecting" || !isConnected || deadline != null) {
                    return
                }
                work
                    .launch(start = CoroutineStart.LAZY) {
                        // Until the next attachment: the network can also go once this has begun.
                        while (network.awaitOnline(VoiceCall.OFFLINE_LIMIT_MS)) {
                            delay(NetworkSignal.POLL_MS)
                        }
                        lost("offline", networkWaitMs = 0, watcher = coroutineContext[Job])
                    }
                    .also { deadline = it }
            }
        watcher.start()
    }

    fun closed(code: String) {
        when (code) {
            "leave",
            "call_ended" -> refused(code, normal = true)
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

    /**
     * An overflow asks for a fresh join. One that [mayHideMute] mutes first, for good: a mute by
     * someone else may be among what was dropped, and nothing tells the new join about it.
     */
    fun error(code: String, mayHideMute: Boolean = true) {
        if (code == "event_overflow" && mayHideMute && synchronized(this) { isActive }) {
            onRemoteMute()
            reconcile()
        }
        when (code) {
            "e2ee_unsupported",
            "mic_permission_denied",
            "audio_start_failed" -> refused(code)
            // Piccolo restarts its audio after this one. audioChanged hears when that fails.
            "audio_error" -> {
                if (synchronized(this) { isActive }) {
                    Log.w(
                        TAG,
                        "Piccolo audio error: code=$code, transport=${transport() ?: "none"}",
                    )
                }
            }
            "migrate_host_denied" -> lost(code, edge)
            else -> lost(code)
        }
    }

    /**
     * What Piccolo's audio device reports. After a failure it restarts, at first with the
     * microphone and then without it, and gives up after a few. Piccolo sends no error for either,
     * so the call would stay connected in silence: a fresh join starts the audio again. A call that
     * has no microphone from the start is refused, since the agent would never hear the person.
     * [isClosed] is for the stop that comes with the end of the call, whose reason follows it.
     */
    fun audioChanged(event: String, hasMicrophone: Boolean, isClosed: Boolean) {
        if (isClosed) return
        when (event) {
            "started" ->
                when {
                    hasMicrophone -> hadMicrophone = true
                    hadMicrophone -> lost("microphone_stopped")
                    else -> refused("microphone_unavailable")
                }
            "stopped" -> lost("audio_stopped")
        }
    }

    fun muted(trackId: Int) {
        // Track 0 means all tracks, 1 means the microphone.
        if (trackId in 0..1 && synchronized(this) { isActive }) {
            onRemoteMute()
        }
    }

    private fun refused(code: String, normal: Boolean = false) {
        val cause =
            SfuJoinException(
                httpStatus = null,
                code = null,
                message = "The call ended ($code)",
                isRetryable = false,
            )
        val previous = retire(cause)
        if (!normal && previous.isActive) {
            Log.w(TAG, "Piccolo call refused: code=$code, transport=${transport() ?: "none"}")
        }
        if (previous == PiccoloPhase.Connected) {
            end.trySend(cause.takeIf { !normal })
        }
    }

    /**
     * A [watcher] counts only while it is the current one: an attachment may just have ended it.
     */
    fun lost(
        code: String,
        migratingFrom: String? = null,
        networkWaitMs: Long = VoiceCall.OFFLINE_LIMIT_MS,
        watcher: Job? = null,
    ) {
        val cause = IOException("The call lost its connection ($code)")
        val previous =
            synchronized(this) {
                if (watcher != null && (watcher !== deadline || !watcher.isActive)) return
                val failure =
                    if (phase == PiccoloPhase.Joining && migratingFrom != null) {
                        DrainingEdgeException(migratingFrom, cause)
                    } else {
                        cause
                    }
                retire(failure, PiccoloPhase.Failed)
            }
        if (previous.isActive) {
            Log.w(TAG, "Piccolo connection lost: code=$code, transport=${transport() ?: "none"}")
        }
        if (previous == PiccoloPhase.Connected) {
            rejoin.trySend(
                RejoinSignal(
                    cause = cause,
                    migratingFrom = migratingFrom,
                    networkWaitMs = networkWaitMs,
                    dropConnections =
                        code == "offline" || code == "transport_failed" || code == "unavailable",
                )
            )
        }
    }

    @Synchronized
    fun retire(cause: IOException? = null, end: PiccoloPhase = PiccoloPhase.Left): PiccoloPhase {
        val previous = phase
        if (cause == null || isActive) {
            phase = end
        }
        deadline?.cancel()
        deadline = null
        talking.value = NOBODY
        if (previous == PiccoloPhase.Joining && cause != null) {
            attachment.completeExceptionally(cause)
        }
        return previous
    }

    @Synchronized
    fun updateSpeakers(agent: Boolean, person: Boolean) {
        val active =
            when {
                !isConnected -> NOBODY
                agent && person -> BOTH
                agent -> AGENT
                person -> PERSON
                else -> NOBODY
            }
        if (talking.value !== active) {
            talking.value = active
        }
    }

    private companion object {
        val NOBODY = emptyList<Boolean>()
        val AGENT = listOf(false)
        val PERSON = listOf(true)
        val BOTH = listOf(false, true)
    }
}

private val PiccoloPhase.isActive: Boolean
    get() = this == PiccoloPhase.Connected || this == PiccoloPhase.Joining

/** The native client is constructed only for a real connection. */
internal interface PiccoloConnection {
    val isMuted: Boolean

    /** Hears each 10 ms of the agent and of the microphone, while the microphone is on. */
    var tap: AudioTap?
    val transport: String?
        get() = null

    suspend fun join(events: PiccoloEvents)

    fun setMuted(muted: Boolean)

    suspend fun close()
}

internal fun piccoloLink(
    context: Context,
    coordinator: CoordinatorJoin,
    connectionId: String?,
    network: NetworkSignal,
): PiccoloLink =
    PiccoloLink(
        coordinator = coordinator,
        connectionId = connectionId,
        network = network,
        connect = { address, cid, token ->
            RealPiccoloConnection(context = context, address = address, cid = cid, token = token)
        },
    )

private class RealPiccoloConnection(
    context: Context,
    address: String,
    cid: String,
    token: () -> String,
) : PiccoloConnection {
    private val config =
        PiccoloCallConfig(
            url = address,
            callCid = cid,
            maxRetries = MAX_RETRIES,
            auth = PiccoloAuth.provider(token),
            audio = PiccoloAudioConfig(dtx = false, startMuted = true, manageAudioFocus = false),
        )

    private val call = PiccoloCall(config, context)
    private val audio = call.audio

    // Piccolo makes this driver itself for a config that brings no driver of its own.
    private val device = (audio.driver as DeviceAudioDriver).deviceAudio
    private var unsubscribe: (() -> Unit)? = null

    override val isMuted: Boolean
        get() = audio.isMuted

    override var tap: AudioTap?
        get() = device.tap
        set(value) {
            device.tap = value
        }

    override val transport: String?
        get() = call.transport?.name?.lowercase()

    override suspend fun join(events: PiccoloEvents) {
        unsubscribe =
            call.onCallEvent { event ->
                when (event) {
                    is CallEvent.Attached -> events.attached(event.mediaCapable)
                    is CallEvent.Closed -> events.closed(event.code)
                    is CallEvent.Error -> events.error(event.code, event.mayHideMute())
                    is CallEvent.RemoteMuted -> events.muted(event.mute.trackId)
                    is CallEvent.StateChanged -> events.stateChanged(event.to)
                    is CallEvent.StateUpdated,
                    is CallEvent.GrantsChanged,
                    is CallEvent.CustomEvent -> Unit
                }
            }
        // Piccolo's driver listens here too, and passes on only errors and routes.
        val driverListener = device.onEvent
        device.onEvent = { event, info ->
            driverListener?.invoke(event, info)
            events.audioChanged(
                event = event,
                hasMicrophone = info["capture"] == true,
                isClosed = call.connection == ConnectionState.CLOSED,
            )
        }
        call.join()
    }

    override fun setMuted(muted: Boolean) {
        audio.setMuted(muted)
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

/**
 * Whether an overflow may have dropped a remote mute, which Piccolo queues as a critical event. Its
 * native queue says how many of those it dropped, so only its exact message without a count rules
 * it out. Its Kotlin queue sends the same words with no JSON, and only after dropping one.
 */
internal fun CallEvent.Error.mayHideMute(): Boolean =
    rawJson.isEmpty() || message != "event queue overflowed; fetch snapshot to resync state"

/** Piccolo expects only the SFU host and port, without a path or query. */
internal fun JoinCredentials.piccoloAddress(): String =
    address(wsEndpoint)
        ?: address(sfuUrl)
        ?: throw SfuJoinException(null, null, "The SFU has no valid address", isRetryable = false)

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
    host?.let { name ->
        val port = effectivePort()
        val invalid = rawUserInfo != null || rawAuthority.endsWith(':') || '%' in name
        // An IPv6 host keeps its brackets.
        "$name:$port".takeIf { !invalid && port in 1..MAX_PORT }
    }

private fun URI.effectivePort(): Int {
    val default =
        when (scheme?.lowercase()) {
            "http",
            "ws" -> HTTP_PORT
            "https",
            "wss" -> HTTPS_PORT
            else -> null
        }
    return when {
        default == null -> -1
        port == -1 -> default
        else -> port
    }
}
