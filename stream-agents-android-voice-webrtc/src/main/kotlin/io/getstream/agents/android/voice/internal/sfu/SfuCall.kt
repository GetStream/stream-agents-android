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

import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.internal.sfu.proto.event.JoinRequest
import io.getstream.agents.android.voice.internal.sfu.proto.event.SfuEvent
import io.getstream.agents.android.voice.internal.sfu.proto.models.ICETrickle
import io.getstream.agents.android.voice.internal.sfu.proto.models.PeerType
import io.getstream.agents.android.voice.internal.sfu.proto.models.TrackType
import io.getstream.agents.android.voice.internal.sfu.proto.signal.TrackMuteState
import io.getstream.agents.android.voice.internal.sfu.proto.signal.UpdateMuteStatesRequest
import io.getstream.agents.android.voice.internal.sfu.rtc.IceState
import io.getstream.agents.android.voice.internal.sfu.rtc.LocalAudio
import io.getstream.agents.android.voice.internal.sfu.rtc.Publisher
import io.getstream.agents.android.voice.internal.sfu.rtc.PublisherPeer
import io.getstream.agents.android.voice.internal.sfu.rtc.RemoteAudioEvent
import io.getstream.agents.android.voice.internal.sfu.rtc.RtcPeer
import io.getstream.agents.android.voice.internal.sfu.rtc.Subscriber
import io.getstream.agents.android.voice.internal.sfu.rtc.SubscriberPeer
import io.getstream.agents.android.voice.internal.sfu.rtc.rtcWarn
import io.getstream.agents.android.voice.internal.sfu.socket.SfuDisconnect
import io.getstream.agents.android.voice.internal.sfu.socket.SfuSocketClosed
import io.getstream.agents.android.voice.internal.sfu.socket.SfuSocketSession
import io.getstream.agents.android.voice.internal.sfu.socket.SfuSocketState
import io.getstream.agents.android.voice.internal.sfu.socket.described
import io.getstream.agents.android.voice.internal.sfu.twirp.SfuSignalException
import io.getstream.agents.android.voice.internal.sfu.twirp.SignalClient
import io.getstream.agents.android.voice.internal.sfu.twirp.TwirpSignalClient
import io.getstream.agents.android.voice.transport.JoinCredentials
import io.getstream.agents.android.voice.transport.NetworkSignal
import io.getstream.agents.android.voice.transport.RejoinSignal
import io.getstream.agents.android.voice.transport.SfuJoinException
import io.getstream.agents.android.voice.transport.VoiceCall
import io.getstream.agents.android.voice.transport.VoiceMeter
import io.getstream.agents.android.voice.transport.awaitOnline
import java.io.IOException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.webrtc.AudioTrack
import org.webrtc.AudioTrackSink

/**
 * One device on one audio call through Stream's SFU: asks the coordinator for an SFU, joins it as a
 * new session, sends the microphone and plays everybody else's audio, and keeps the session up.
 *
 * Losing the SFU, a change of network, or ICE failing or disconnected for [ICE_GRACE_MS] reconnects
 * fast: a new socket to the same SFU as the same session, then an ICE restart on both peer
 * connections. So does an offer of the SFU's that could not be answered, or an ICE restart it asked
 * for that could not be made. With no network there is nothing to try: the reconnect waits for one,
 * without spending a try, for [SfuDependencies.offlineLimitMs] at most. When fast reconnects keep
 * failing (see [Reconnector]), or the SFU was lost for longer than it keeps a session for one, or
 * the SFU asks for a rejoin or a migration, [needsRejoin] says so, and joining again is the
 * caller's to do with a new [SfuCall]. An SFU that says not to reconnect has taken this device off
 * the call: that is [ended], and is not for joining again.
 *
 * One-shot: it joins once, and [leave] frees everything, the WebRTC of [SfuDependencies.peers]
 * included. Everything it does in the background runs one piece at a time on one thread.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class SfuCall(scope: CoroutineScope, private val deps: SfuDependencies) : VoiceCall {
    private val job = SupervisorJob(scope.coroutineContext[Job])
    private val work =
        CoroutineScope(scope.coroutineContext + job + Dispatchers.Default.limitedParallelism(1))

    private val _state = MutableStateFlow(SfuCallState())

    /** Where the call is, and who is on it. */
    val state: StateFlow<SfuCallState> = _state.asStateFlow()

    override val speakers: Flow<List<Boolean>> =
        state.map { snapshot ->
            snapshot.participants.values.filter { it.isSpeaking }.map { it.isLocal }
        }

    private val _remoteAudio = MutableStateFlow<Map<String, AudioTrack>>(emptyMap())

    /** The audio each other participant sends, by their session id, while it plays. */
    val remoteAudio: StateFlow<Map<String, AudioTrack>> = _remoteAudio.asStateFlow()

    /** The level of what the agent says, from the call's remote audio. */
    private val agentMeter = VoiceMeter(audible = VoiceCall.AGENT_AUDIBLE)
    private val agentSink = AudioTrackSink { audio, bitsPerSample, _, _, _, _ ->
        if (bitsPerSample == 16) agentMeter.measure(audio)
    }

    /** The level of what this device's microphone records. */
    private val personMeter = VoiceMeter(audible = VoiceCall.PERSON_AUDIBLE)

    private val rejoin = Channel<RejoinSignal>(Channel.UNLIMITED)

    /**
     * Why this SFU session cannot go on, once reconnecting gave up. One collector. The call is
     * [SfuConnection.Failed] by then; leave it, and join again with a new [SfuCall].
     */
    override val needsRejoin: Flow<RejoinSignal> = rejoin.receiveAsFlow()

    private val endedHere = Channel<Unit>(Channel.UNLIMITED)
    private val coordinator = deps.link

    /**
     * One item when the call is over for this device: the SFU, or the coordinator, says it ended,
     * or the SFU disconnected this device and wants no reconnect. One collector.
     */
    override val ended: Flow<Throwable?> =
        merge(endedHere.receiveAsFlow(), coordinator.callEnded).map { null }

    private val started = AtomicBoolean(false)
    private val leaving = AtomicBoolean(false)
    private val freed = AtomicBoolean(false)
    private val reconnector = Reconnector()
    private val unifiedSessionId = UUID.randomUUID().toString()

    /** Whether whoever joins gave the join up while it waited; see [abandon]. */
    @Volatile private var abandoned = false

    /**
     * The network the socket the call is on was opened over, as [NetworkSignal.current] named it.
     */
    @Volatile private var socketNetwork: Any? = null

    /** The latest mute to tell the SFU about; only the last one counts. */
    private val muteStates = Channel<Boolean>(Channel.CONFLATED)

    /**
     * Whether the microphone is off. A state, not an event: it is put on the track and the audio
     * device under [muteLock] every time either comes to be, and the SFU is told it again every
     * time the call's audio starts or starts again, so no order of a mute and the call coming up
     * ends with the three apart.
     */
    @Volatile private var muted = false
    private val muteLock = Any()

    /** Whether [setMuted] said how the call is muted, which then outranks what [join] was told. */
    private var muteSaid = false
    private var joinAttempt: Job? = null

    @Volatile private var sessionId = ""
    @Volatile private var credentials: JoinCredentials? = null
    @Volatile private var signal: SignalClient? = null
    @Volatile private var socket: SfuSocketSession? = null
    @Volatile private var following: Job? = null
    @Volatile private var publisherPeer: PublisherPeer? = null
    @Volatile private var subscriberPeer: SubscriberPeer? = null
    @Volatile private var publisher: Publisher? = null
    @Volatile private var subscriber: Subscriber? = null
    @Volatile private var microphone: LocalAudio? = null

    /** How long the SFU keeps this session for a fast reconnect, as its last answer said. */
    @Volatile private var fastDeadlineMs = FAST_DEADLINE_MS

    /** The fast reconnect under way. Read and written on [work] only. */
    private var reconnecting: Job? = null

    /**
     * An exchange of descriptions that failed while a fast reconnect was under way, which that
     * reconnect then did not mend. Read and written on [work] only.
     */
    private var unrecovered: Exception? = null

    /** Remote audio by media stream id. Read and written on [work] only. */
    private val streams = LinkedHashMap<String, AudioTrack>()

    init {
        deps.peers.onMicSamples { samples, _, _ -> personMeter.measure(samples) }
    }

    /**
     * Joins [callType]:[callId], creating it first when [create], with the microphone [muted] or
     * not, and returns once the SFU answered and the microphone is offered.
     *
     * Throws what stopped it: `SfuJoinException` from the coordinator, [SfuSocketClosed] from the
     * SFU's socket, `SfuSignalException` or `RtcException` from the offer. What it built is freed
     * then, and the call is [SfuConnection.Failed]. A [leave] while it joins wins: the join returns
     * without throwing.
     */
    override suspend fun join(
        callType: String,
        callId: String,
        create: Boolean,
        muted: Boolean,
        migratingFrom: String?,
    ) {
        check(started.compareAndSet(false, true)) { "An SFU call joins once" }
        // A mute that reached this call before the join did is the later word.
        synchronized(muteLock) { if (!muteSaid) this.muted = muted }
        deps.peers.onRecordingStarted { muteStates.trySend(this.muted) }
        _state.update { it.copy(connection = SfuConnection.Joining) }
        var joined = false
        var attempt: Job? = null
        try {
            // Not on the caller's thread, which is often the main one: WebRTC loads its native
            // library and builds its audio device the first time it is asked for anything.
            val deferred =
                synchronized(muteLock) {
                    if (stopped()) {
                        _state.update { it.copy(connection = SfuConnection.Left) }
                        return
                    }
                    work
                        .async(Dispatchers.Default, start = CoroutineStart.LAZY) {
                            joinHere(callType, callId, create)
                        }
                        .also {
                            joinAttempt = it
                            attempt = it
                        }
                }
            deferred.start()
            joined = deferred.await()
            if (!joined && stopped()) {
                _state.update { it.copy(connection = SfuConnection.Left) }
            }
        } catch (e: CancellationException) {
            _state.update { it.copy(connection = SfuConnection.Left) }
            if (stopped() && currentCoroutineContext().isActive) return
            throw e
        } catch (e: Exception) {
            if (stopped()) {
                _state.update { it.copy(connection = SfuConnection.Left) }
                return
            }
            _state.update { it.copy(connection = SfuConnection.Failed(e)) }
            throw e
        } finally {
            synchronized(muteLock) {
                if (joinAttempt === attempt) {
                    joinAttempt = null
                }
            }
            if (!joined) {
                attempt?.cancel()
                job.cancelChildren()
                withContext(NonCancellable) {
                    attempt?.join()
                    job.children.forEach { it.join() }
                }
                free()
            }
        }
    }

    /** The join itself; false when a [leave] came while it ran. */
    private suspend fun joinHere(callType: String, callId: String, create: Boolean): Boolean {
        val (credentials, socket) = joinFirst(callType, callId, create) ?: return false
        this.credentials = credentials
        val signal =
            TwirpSignalClient(
                deps.http,
                credentials.sfuUrl,
                { credentials.token },
                deps.clientHeaderShort,
            )
        this.signal = signal
        if (stopped()) return false

        val publisherPeer = deps.peers.publisher(credentials.iceServers)
        this.publisherPeer = publisherPeer
        val subscriberPeer = deps.peers.subscriber(credentials.iceServers)
        this.subscriberPeer = subscriberPeer
        val publisher = Publisher(publisherPeer, signal) { sessionId }
        this.publisher = publisher
        subscriber = Subscriber(subscriberPeer, signal) { sessionId }
        val microphone = deps.peers.localAudio()
        synchronized(muteLock) {
            this.microphone = microphone
            muteHere()
            if (stopped()) {
                return false
            }
        }
        publisherPeer.addAudio(microphone)

        follow(socket)
        followPeer(publisherPeer, PeerType.PEER_TYPE_PUBLISHER_UNSPECIFIED)
        followPeer(subscriberPeer, PeerType.PEER_TYPE_SUBSCRIBER)
        work.launch { subscriberPeer.remoteAudio.collect { heard(it) } }

        if (stopped()) {
            return false
        }
        publisher.negotiate(muted = this.muted)
        if (stopped()) {
            return false
        }
        work.launch { for (off in muteStates) tellMuted(off) }
        if (this.muted) muteStates.trySend(true)
        work.launch {
            deps.network.changes.collect {
                // Only when the network the socket is on is gone: the device gaining or losing
                // another one leaves a socket that works, and replacing that has the SFU take
                // this device off the call.
                val on = socketNetwork
                if (on == null || deps.network.isGone(on)) reconnect("the network changed")
            }
        }
        _state.update {
            if (it.connection == SfuConnection.Joining) {
                it.copy(connection = SfuConnection.Connected)
            } else {
                it
            }
        }
        // A socket that ended while the call was joining was not acted on then.
        work.launch {
            val ended = endedMeanwhile() ?: return@launch
            if (_state.value.connection == SfuConnection.Connected) lost(ended)
        }
        return true
    }

    /**
     * Turns the microphone off or on: silence on the track, the audio device muted, and the SFU
     * told. Before the microphone exists it is only remembered, and [join]'s own `muted` decides
     * how the call starts.
     */
    override fun setMuted(muted: Boolean) {
        synchronized(muteLock) {
            muteSaid = true
            this.muted = muted
            muteHere()
        }
        // Read by nobody before the call has offered its microphone, and then read first.
        muteStates.trySend(muted)
    }

    /** Meters the agent from here on: a call that never becomes the session's has no listener. */
    override fun commit() {
        work.launch { meterAgent() }
    }

    override fun agentLevel(): Float? = agentMeter.read()

    override fun personLevel(): Float? = personMeter.read()

    /** Keeps [agentMeter] on the call's remote audio until the call is left. */
    private suspend fun meterAgent() {
        val metered = HashSet<AudioTrack>()
        try {
            remoteAudio.collect { tracks ->
                val now = tracks.values.toSet()
                for (gone in metered - now) runCatching { gone.removeSink(agentSink) }
                for (added in now - metered) runCatching { added.addSink(agentSink) }
                metered.retainAll(now)
                metered.addAll(now)
            }
        } finally {
            // Before leaving frees the tracks: it waits for this to finish.
            for (track in metered) runCatching { track.removeSink(agentSink) }
            metered.clear()
        }
    }

    /**
     * Gives up an in-flight [join]: cancels any active join attempt and marks the call abandoned so
     * it returns without throwing, with nothing joined and everything freed.
     */
    override fun abandon() {
        val attempt =
            synchronized(muteLock) {
                abandoned = true
                muteHere()
                joinAttempt.also { joinAttempt = null }
            }
        attempt?.cancel()
    }

    /**
     * Leaves the call: tells the SFU this session is leaving ([reason]), closes the socket and both
     * peer connections, and frees the call's WebRTC, after everything the call was doing in the
     * background has stopped. Idempotent. Never touches audio routing. Not to be called from the
     * call's own background work.
     */
    override suspend fun leave(reason: String) {
        if (!leaving.compareAndSet(false, true)) return
        job.cancelChildren()
        val socket = socket
        val id = sessionId
        withContext(NonCancellable) {
            if (socket != null && id.isNotEmpty()) socket.leave(id, reason)
            // Cancelled is not stopped: a piece of work past its last suspension point may be
            // inside a WebRTC call, and the peer connections are freed only once it is out.
            job.children.forEach { it.join() }
        }
        free()
        _remoteAudio.value = emptyMap()
        _state.update { it.copy(connection = SfuConnection.Left, participants = emptyMap()) }
        job.cancel()
    }

    /**
     * The first half of a join: asks the coordinator for an SFU and joins it as a new session.
     *
     * One failure for want of an answer is not the join refused: no answer from the coordinator, or
     * an SFU socket that failed, timed out or was closed before the SFU answered, is tried again,
     * [JOIN_TRIES] times in all and each as a session of its own, since the SFU may have taken the
     * one before. With no network there is nothing to try: the join waits for one, and what failed
     * while there was none is not counted. All of it within [SfuDependencies.joinLimitMs], after
     * which it fails with what it failed with last, or with having had no network at all. What the
     * coordinator or the SFU refused with an answer of its own is thrown at once.
     *
     * Null when a [leave] or an [abandon] came meanwhile.
     */
    private suspend fun joinFirst(
        callType: String,
        callId: String,
        create: Boolean,
    ): Pair<JoinCredentials, SfuSocketSession>? {
        val startedAt = nowMs()
        var tries = 0
        var last: Exception? = null
        while (true) {
            val left = deps.joinLimitMs - (nowMs() - startedAt)
            if (!awaitNetwork(left)) {
                if (stopped()) return null
                // Nothing was asked, so nothing went unanswered: there was no network to ask over.
                throw last ?: SfuJoinException(null, null, NO_NETWORK)
            }
            val failure =
                try {
                    return withTimeout(left) { joinOnce(callType, callId, create) }
                } catch (e: TimeoutCancellationException) {
                    throw last ?: SfuJoinException(null, null, NO_ANSWER, e)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    e
                }
            if (!isForWantOfAnAnswer(failure)) throw failure
            last = failure
            // What failed with no network says nothing about the coordinator or the SFU.
            if (deps.network.isOnline() && ++tries >= JOIN_TRIES) throw failure
            rtcWarn("The join had no answer (${failure.javaClass.simpleName}); again.")
            val wait = if (tries <= 1) FIRST_JOIN_WAIT_MS else JOIN_WAIT_MS
            if (nowMs() - startedAt + wait >= deps.joinLimitMs) throw failure
            delay(wait)
            if (stopped()) return null
        }
    }

    /** One try of [joinFirst]. */
    private suspend fun joinOnce(
        callType: String,
        callId: String,
        create: Boolean,
    ): Pair<JoinCredentials, SfuSocketSession> {
        val credentials = deps.join.join(callType, callId, create, deps.link.connectionId.value)
        val id = UUID.randomUUID().toString()
        sessionId = id
        _state.update { it.copy(localSessionId = id) }
        val request =
            JoinRequests.first(
                token = credentials.token,
                sessionId = id,
                unifiedSessionId = unifiedSessionId,
                subscriberSdp = deps.peers.throwawayOffer(publisher = false),
                publisherSdp = deps.peers.throwawayOffer(publisher = true),
            )
        return credentials to connect(credentials, request)
    }

    /** Whether [failure] is a join that got no answer, rather than one that was refused. */
    private fun isForWantOfAnAnswer(failure: Exception): Boolean =
        when (failure) {
            is SfuJoinException -> failure.isRetryable
            is SfuSocketClosed ->
                failure.disconnect !is SfuDisconnect.Refused &&
                    failure.disconnect != SfuDisconnect.ByUs
            else -> false
        }

    /**
     * Waits for the device to have a network, for [limitMs] at most; false when there is none by
     * then, or when the join was stopped meanwhile.
     */
    private suspend fun awaitNetwork(limitMs: Long): Boolean {
        var waited = 0L
        var said = false
        while (!stopped()) {
            if (deps.network.isOnline()) return true
            if (waited >= limitMs) return false
            if (!said) rtcWarn("No network: the join waits for one.")
            said = true
            delay(NetworkSignal.POLL_MS)
            waited += NetworkSignal.POLL_MS
        }
        return false
    }

    private fun stopped(): Boolean = leaving.get() || abandoned

    /**
     * Closes the idle connections [SfuDependencies.http] keeps, so what a reconnect asks the SFU
     * goes over new ones. A connection made on a network the device has left stays in the pool,
     * dead: a call on it gets no answer until it times out, and OkHttp keeps an HTTP/2 connection
     * after that, so the next try waits on it again. Connections in use are left alone.
     */
    private suspend fun freshConnections() {
        withContext(Dispatchers.IO) { deps.http.connectionPool.evictAll() }
    }

    /** Opens a socket to the SFU and sends [request] on it; throws [SfuSocketClosed] if refused. */
    private suspend fun connect(
        credentials: JoinCredentials,
        request: JoinRequest,
        answerWithinMs: Long = JOIN_ANSWER_MS,
    ): SfuSocketSession {
        val socket =
            SfuSocketSession(
                credentials.wsEndpoint,
                deps.clientHeaderLong,
                deps.http,
                work,
                joinTimeoutMs = answerWithinMs,
            )
        this.socket = socket
        socketNetwork = deps.network.current()
        val answer = socket.connect(request).getOrThrow()
        if (answer.fast_reconnect_deadline_seconds > 0) {
            fastDeadlineMs = answer.fast_reconnect_deadline_seconds * 1_000L
        }
        return socket
    }

    /**
     * Handles [socket]'s events in order until it ends, then reconnects if it ended other than by
     * this side. Replaces whatever followed the socket before.
     */
    private fun follow(socket: SfuSocketSession) {
        following?.cancel()
        following =
            work.launch {
                socket.events.collect { handle(it) }
                val ended = socket.state.value as? SfuSocketState.Disconnected ?: return@launch
                if (socket === this@SfuCall.socket) lost(ended.cause)
            }
    }

    /** Sends [peer]'s candidates to the SFU, and reconnects when its ICE stays down. */
    private fun followPeer(peer: RtcPeer, type: PeerType) {
        work.launch {
            peer.localCandidates.collect { candidate ->
                quietly("send an ICE candidate") {
                    signal?.iceTrickle(
                        ICETrickle(
                            peer_type = type,
                            ice_candidate = candidate,
                            session_id = sessionId,
                        )
                    )
                }
            }
        }
        work.launch {
            peer.iceState.collectLatest { ice ->
                // The microphone's audio starts to flow, or flows again: what the SFU was told
                // about the mute before then it may have taken for a track it did not yet have.
                if (peer === publisherPeer && ice == IceState.CONNECTED) muteStates.trySend(muted)
                if (ice == IceState.FAILED || ice == IceState.DISCONNECTED) {
                    delay(ICE_GRACE_MS)
                    reconnect("ICE stayed ${ice.name.lowercase()}")
                }
            }
        }
    }

    private suspend fun handle(event: SfuEvent) {
        _state.update { it.reduce(event) }
        publishRemoteAudio()
        event.subscriber_offer?.let { offer ->
            recovering("answer the SFU's offer") { subscriber?.onOffer(offer.sdp) }
        }
        event.ice_trickle?.let { trickle ->
            val peer =
                if (trickle.peer_type == PeerType.PEER_TYPE_SUBSCRIBER) subscriberPeer
                else publisherPeer
            quietly("add an ICE candidate") { peer?.addRemoteCandidate(trickle.ice_candidate) }
        }
        event.ice_restart?.let { restart ->
            recovering("restart ICE") {
                if (restart.peer_type == PeerType.PEER_TYPE_SUBSCRIBER) {
                    subscriber?.restartIce()
                } else {
                    publisher?.negotiate(iceRestart = true, muted = muted)
                }
            }
        }
        event.track_published?.let { published ->
            // The SFU says this device's microphone is on while it is muted: it is told again.
            val mine = published.session_id == sessionId
            if (mine && published.type == TrackType.TRACK_TYPE_AUDIO && muted) {
                muteStates.trySend(true)
            }
        }
        if (event.call_ended != null) endedHere.trySend(Unit)
    }

    private fun heard(event: RemoteAudioEvent) {
        when (event) {
            is RemoteAudioEvent.Added -> streams[event.streamId] = event.track
            is RemoteAudioEvent.Removed -> streams.remove(event.streamId)
        }
        publishRemoteAudio()
    }

    /** Puts each remote stream under the participant whose track lookup prefix names it. */
    private fun publishRemoteAudio() {
        val everyone = _state.value.participants.values
        _remoteAudio.value = buildMap {
            for ((stream, track) in streams) {
                val prefix = stream.substringBefore(':')
                everyone
                    .firstOrNull { !it.isLocal && it.trackLookupPrefix == prefix }
                    ?.let { put(it.sessionId, track) }
            }
        }
    }

    /**
     * Puts [muted] on the microphone's track and on the audio device, once there is a microphone.
     * Under [muteLock], so of a mute and the microphone coming to be, whichever is second applies
     * the mute as it then is.
     */
    private fun muteHere() {
        val microphone = microphone ?: return
        val silent = muted || stopped()
        microphone.setEnabled(!silent)
        deps.peers.setMicMuted(silent)
    }

    private suspend fun tellMuted(muted: Boolean) {
        quietly("tell the SFU about the microphone") {
            signal?.updateMuteStates(
                UpdateMuteStatesRequest(
                    session_id = sessionId,
                    mute_states =
                        listOf(
                            TrackMuteState(track_type = TrackType.TRACK_TYPE_AUDIO, muted = muted)
                        ),
                )
            )
        }
    }

    /** What to do about the socket ending for [cause]. On [work]. */
    private fun lost(cause: SfuDisconnect) {
        when (reconnector.onDisconnect(cause)) {
            null -> Unit
            Reconnector.Decision.Fast -> reconnect(described(cause))
            Reconnector.Decision.Rejoin -> giveUp(SfuSocketClosed(cause))
            Reconnector.Decision.End -> end(SfuSocketClosed(cause))
        }
    }

    /** Starts a fast reconnect, unless one is under way or the call is not up. On [work]. */
    private fun reconnect(why: String) {
        if (leaving.get() || reconnecting?.isActive == true) return
        if (_state.value.connection != SfuConnection.Connected) return
        rtcWarn("Reconnecting to the SFU: $why.")
        reconnecting = work.launch { reconnectFast() }
    }

    private suspend fun reconnectFast() {
        val lostAt = nowMs()
        var last: Exception? = null
        while (true) {
            if (!deps.network.isOnline()) {
                // Over no network a try can only fail, and three of those would end the session
                // within seconds of a loss that a little patience outlasts.
                rtcWarn("No network: the reconnect waits for one.")
                _state.update {
                    if (it.connection is SfuConnection.Reconnecting) it
                    else it.copy(connection = SfuConnection.Reconnecting(reconnector.attempts + 1))
                }
                val left = deps.offlineLimitMs - (nowMs() - lostAt)
                if (!deps.network.awaitOnline(left)) {
                    giveUp(last ?: SfuLostTooLong("the network did not come back"))
                    return
                }
            }
            if (nowMs() - lostAt > fastDeadlineMs) {
                // The SFU has let go of the session by now: only a new join gets back on the call.
                giveUp(last ?: SfuLostTooLong("the SFU was out of reach for too long"))
                return
            }
            val attempt = reconnector.started()
            _state.update { it.copy(connection = SfuConnection.Reconnecting(attempt)) }
            unrecovered = null
            val failure =
                try {
                    reconnectOnce(attempt)
                    // A new socket that ended while ICE was restarted is a reconnect that failed:
                    // the signalling calls go over HTTP, and succeed without it. So is one whose
                    // new offer from the SFU could not be answered meanwhile.
                    endedMeanwhile()?.let { SfuSocketClosed(it) } ?: unrecovered
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    e
                }
            if (failure == null) {
                rtcWarn("Reconnected to the SFU.")
                muteStates.trySend(muted)
                _state.update {
                    if (it.connection is SfuConnection.Reconnecting) {
                        it.copy(connection = SfuConnection.Connected)
                    } else {
                        it
                    }
                }
                return
            }
            val asked =
                (failure as? SfuSocketClosed)?.let { reconnector.onDisconnect(it.disconnect) }
            if (asked == Reconnector.Decision.End) {
                end(failure)
                return
            }
            val refused = asked == Reconnector.Decision.Rejoin
            if (refused || reconnector.failed(nowMs()) == Reconnector.Decision.Rejoin) {
                giveUp(failure)
                return
            }
            rtcWarn("A fast reconnect failed: ${failure.javaClass.simpleName}.")
            last = failure
            delay(reconnector.waitMs())
        }
    }

    /**
     * One fast reconnect: a new socket, the same session, the tracks it announced; then new ICE on
     * both peer connections.
     */
    private suspend fun reconnectOnce(attempt: Int) {
        val credentials = checkNotNull(credentials)
        val publisher = checkNotNull(publisher)
        val subscriber = checkNotNull(subscriber)
        socket?.close()
        freshConnections()
        val request =
            JoinRequests.fast(
                token = credentials.token,
                sessionId = sessionId,
                unifiedSessionId = unifiedSessionId,
                subscriberSdp = deps.peers.throwawayOffer(publisher = false),
                publisherSdp = deps.peers.throwawayOffer(publisher = true),
                announced = publisher.announcedTracks(muted),
                attempt = attempt,
                fromSfuId = credentials.edgeName,
            )
        // Not as long as a first join waits: a socket that opened and says nothing is given up,
        // and the next try made, well within the time the SFU keeps the session.
        val socket = connect(credentials, request, deps.reconnectAnswerMs)
        follow(socket)
        publisher.negotiate(iceRestart = true, muted = muted)
        subscriber.restartIce()
    }

    /**
     * Why the socket the call is on has ended, or null while it is up. A loss seen while the call
     * joins or reconnects starts nothing, so both look here once they are through. On [work].
     */
    private fun endedMeanwhile(): SfuDisconnect? =
        (socket?.state?.value as? SfuSocketState.Disconnected)?.cause

    /** Ends this SFU session for [cause], and asks for a rejoin. On [work]. */
    private fun giveUp(cause: Throwable) {
        rtcWarn("The SFU session cannot go on: ${cause.javaClass.simpleName}.")
        _state.update { it.copy(connection = SfuConnection.Failed(cause)) }
        socket?.close()
        // A rejoin mostly follows a change of network, and connections kept from before are dead.
        rejoin.trySend(RejoinSignal(cause, dropConnections = true))
    }

    /** Ends the call for this device for [cause], with no rejoin asked for. On [work]. */
    private fun end(cause: Throwable) {
        rtcWarn("The SFU took this device off the call.")
        _state.update { it.copy(connection = SfuConnection.Failed(cause)) }
        socket?.close()
        endedHere.trySend(Unit)
    }

    /** Closes the socket and both peer connections and frees the call's WebRTC, once. */
    private fun free() {
        if (!freed.compareAndSet(false, true)) return
        synchronized(muteLock) { microphone = null }
        job.cancelChildren()
        socket?.close()
        publisherPeer?.close()
        subscriberPeer?.close()
        deps.peers.dispose()
    }

    /**
     * Runs [block], logging rather than throwing what WebRTC or the SFU refused: one signalling
     * call failing is not the call failing, and a reconnect follows if the connection is gone.
     */
    private suspend fun quietly(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            rtcWarn("Could not $what: ${e.javaClass.simpleName}.")
        }
    }

    /**
     * Runs [block], an exchange of descriptions the call's audio depends on. One that failed leaves
     * the call silent while its socket and its ICE look well, so nothing else would bring it back:
     * it is logged, and the call reconnects, which makes the exchange again. A session the SFU no
     * longer has, or exchanges that keep failing as fast reconnects may (see [Reconnector]), end in
     * a rejoin. On [work].
     */
    private suspend fun recovering(what: String, block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            rtcWarn("Could not $what: ${e.javaClass.simpleName}.")
            if (leaving.get() || _state.value.connection is SfuConnection.Failed) return
            val fatal = e is SfuSignalException && e.isSessionFatal
            when {
                fatal -> giveUp(e)
                // The reconnect under way takes it as its own failure, and tries again.
                reconnecting?.isActive == true -> unrecovered = e
                reconnector.failed(nowMs()) == Reconnector.Decision.Rejoin -> giveUp(e)
                else -> reconnect("could not $what")
            }
        }
    }

    private fun nowMs(): Long = System.nanoTime() / 1_000_000

    companion object {
        /** How long ICE may stay failed or disconnected before the call reconnects. */
        const val ICE_GRACE_MS: Long = 3_000

        /** How long a first join waits for the SFU's answer on an open socket, as Stream Video. */
        const val JOIN_ANSWER_MS: Long = 10_000

        /** How long a reconnect waits for it: half the time the SFU keeps a session by default. */
        const val RECONNECT_ANSWER_MS: Long = 5_000

        /** How often a first join is tried, as Stream Video tries a join three times. */
        const val JOIN_TRIES: Int = VoiceCall.FIRST_JOIN_TRIES

        /** How long a first join may take with its tries and its waits, as Stream Video's. */
        const val JOIN_LIMIT_MS: Long = VoiceCall.FIRST_JOIN_LIMIT_MS

        private const val NO_ANSWER = "the join had no answer"
        private const val NO_NETWORK = "the device had no network"

        /** How long after the first failed try of a join the second starts, and the third. */
        const val FIRST_JOIN_WAIT_MS: Long = VoiceCall.SECOND_TRY_WAIT_MS
        const val JOIN_WAIT_MS: Long = VoiceCall.THIRD_TRY_WAIT_MS

        /** How long the SFU keeps a session for a fast reconnect, unless its answer says. */
        const val FAST_DEADLINE_MS: Long = 10_000
    }
}

/** The call lost the SFU for longer than it can come back from by the way it was trying. */
internal class SfuLostTooLong(message: String) : IOException(message)
