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

package io.getstream.agents.android.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import io.getstream.agents.android.core.AgentSession
import io.getstream.agents.android.core.AgentTool
import io.getstream.agents.android.core.AgentsException
import io.getstream.agents.android.core.CameraFrames
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.SessionOptions
import io.getstream.agents.android.core.SessionSocketState
import io.getstream.agents.android.core.StreamAgents
import io.getstream.agents.android.core.StreamCredentials
import io.getstream.agents.android.voice.internal.camera.AppForeground
import io.getstream.agents.android.voice.internal.camera.Camera2Vision
import io.getstream.agents.android.voice.internal.camera.CameraState
import io.getstream.agents.android.voice.internal.camera.VisionCamera
import io.getstream.agents.android.voice.internal.service.VoiceCallService
import io.getstream.agents.android.voice.internal.sfu.AndroidNetworkSignal
import io.getstream.agents.android.voice.internal.sfu.DrainingEdgeException
import io.getstream.agents.android.voice.internal.sfu.NetworkSignal
import io.getstream.agents.android.voice.internal.sfu.PiccoloLink
import io.getstream.agents.android.voice.internal.sfu.RejoinBudget
import io.getstream.agents.android.voice.internal.sfu.RejoinSignal
import io.getstream.agents.android.voice.internal.sfu.SfuCall
import io.getstream.agents.android.voice.internal.sfu.SfuClientInfo
import io.getstream.agents.android.voice.internal.sfu.SfuDependencies
import io.getstream.agents.android.voice.internal.sfu.VoiceCall
import io.getstream.agents.android.voice.internal.sfu.audio.AudioRouting
import io.getstream.agents.android.voice.internal.sfu.audio.AudioSwitchRouting
import io.getstream.agents.android.voice.internal.sfu.awaitOnline
import io.getstream.agents.android.voice.internal.sfu.coordinator.CoordinatorJoin
import io.getstream.agents.android.voice.internal.sfu.coordinator.CoreCoordinatorLink
import io.getstream.agents.android.voice.internal.sfu.coordinator.LocationHint
import io.getstream.agents.android.voice.internal.sfu.coordinator.RestCoordinatorJoin
import io.getstream.agents.android.voice.internal.sfu.coordinator.SfuJoinException
import io.getstream.agents.android.voice.internal.sfu.piccoloLink
import io.getstream.agents.android.voice.internal.sfu.retryFirstJoin
import io.getstream.agents.android.voice.internal.sfu.rtc.RtcFactory
import io.getstream.agents.android.voice.internal.sfu.unlessTrue
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.dropWhile
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.webrtc.AudioTrack

private const val TAG = "StreamAgents"

/** High-level voice state of the agent on a [VoiceSession] call. */
public enum class VoiceAgentState {
    Idle,
    Connecting,
    Listening,
    Thinking,
    Speaking,
}

/**
 * A spoken conversation: the agent on a call, and this device on the same call.
 *
 * Two things happen, in this order:
 * 1. The router starts a session with voice on, which puts the agent on the session's own call,
 *    `agent:<session id>`.
 * 2. This device joins that call as the user `setUser` named, and audio starts flowing.
 *
 * The call carries audio only. The camera, when it is on, stays on this device: the agent asks for
 * what it showed over the session, and the call never carries it.
 *
 * The transcript comes over the session socket rather than out of the call, so what is said is
 * readable even before anybody is listening to it. That is [session], the same [AgentSession] a
 * text conversation uses. The app must hold `RECORD_AUDIO`, and `CAMERA` for a camera, before
 * [join]: asking for them is a screen's job, not this. While the call is joined, a foreground
 * service with a notification keeps the microphone recording when the app is in the background. The
 * app declares and asks for two more, which the call works without: `POST_NOTIFICATIONS`, or that
 * notification is not shown on Android 13 and later, and `BLUETOOTH_CONNECT`, or a Bluetooth
 * headset is not used on Android 12 and later.
 *
 * Always finish with [leave] or [end]. [end] closes [session]. [leave] closes it for a session this
 * device started, and for one made with [resume] lets go of it with [AgentSession.detach], leaving
 * it running for whoever else follows it; either way [session] stops following the conversation, so
 * its transcript no longer changes. One made with [of] on a chat's own session leaves the call
 * only, and the chat goes on following it. A voice session never left keeps its socket open and
 * stays a watcher on the router.
 */
public class VoiceSession
private constructor(
    suppliedContext: Context,
    /** The conversation: the transcript, and what the agent is doing. */
    public val session: AgentSession,
    /** How [session] came, which says what leaving does to it. */
    private val holding: Holding,
    /** How this device joins and rejoins the call. */
    public val signaling: VoiceSignaling,
) {
    private val context = suppliedContext.applicationContext ?: suppliedContext

    /** How a voice session holds its [AgentSession], which says what [leave] does to it. */
    private enum class Holding {
        /** [start] opened it: leaving closes it, ending the session. */
        Owned,

        /**
         * [resume] opened a socket of its own on a session something else holds: leaving detaches
         * it.
         */
        Watching,

        /**
         * Handed over by whoever holds it, such as a chat moved onto its call: leaving leaves the
         * call only.
         */
        Handed,
    }

    private val detachedHolding =
        if (holding == Holding.Handed) {
            Holding.Handed
        } else {
            Holding.Watching
        }

    private val joined = MutableStateFlow<VoiceCall?>(null)
    private val muted = MutableStateFlow(false)
    private val cameraOn = MutableStateFlow(false)
    private val stoppedBy = MutableStateFlow<AgentsException?>(null)

    /** Whether this device left the call, by [leave], [end] or the session ending under it. */
    private val left = MutableStateFlow(false)

    /** What the camera showed lately, while it is on, for the agent to look at. */
    private val frames = CameraFrames()

    /** This device's camera, built the first time it is turned on. */
    private val vision: VisionCamera by lazy { Camera2Vision(context, frames) }

    /** Turns the camera off when the app goes to the background. Main thread only. */
    private val foreground by lazy { AppForeground { setCameraEnabled(false) } }

    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** The level of what the agent says, from the call's remote audio. */
    private val agentMeter = VoiceMeter(audible = AGENT_AUDIBLE)

    /** The level of what this device's microphone records. */
    private val personMeter = VoiceMeter(audible = PERSON_AUDIBLE)

    /**
     * Whether the call is being joined, is joined or was left. Joins and leaves arrive from any
     * thread, so it is replaced only under [lock], together with what it publishes.
     */
    @Volatile private var phase = CallPhase()
    private val lock = Any()

    /** Where [following] and [watching] run, for as long as the call is joined. */
    private val watch = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** The call being joined, which a mute reaches before it is [joined]. Set under [lock]. */
    private var pending: VoiceCall? = null

    /** Follows [session] while the call is joined, to hang up when it ends. Set under [lock]. */
    private var following: Job? = null

    /**
     * Follows the joined call: its end, a rejoin it needs and its remote audio. Set under [lock].
     */
    private var watching: Job? = null

    /** Keeps a call that cannot stay up from being joined again without end. */
    private val rejoins = RejoinBudget()

    /** The device resources used by each join and rejoin. */
    internal var device = VoiceDevice(context)

    /** Where this device is, asked once and kept for every join and rejoin of this session. */
    private val location by lazy { LocationHint(session.backend.streamHttp) }

    /** Leaves the call when the app is swiped away from the recent apps, as [leave] does. */
    private val swipedAway: () -> Unit = { watch.launch { leaveCall(holding) } }

    /** Turns the camera off when it fails. Set under [lock]. */
    private var cameraWatch: Job? = null

    /** Where the joined call's audio plays, held until the call is left. Set under [lock]. */
    private var capture: Capture? = null

    // Installed after credentials and before touching the device. All concurrent leaves wait
    // for the same owner to finish, including when a join has not committed yet.
    private var deviceCleanup: Capture? = null

    /** Whether this device has joined the call and not left it. */
    internal val isJoined: StateFlow<Boolean> =
        joined.map { it != null }.stateIn(watch, SharingStarted.Eagerly, false)

    /** Whether this session has committed at least one join. */
    @Volatile
    internal var hasJoined: Boolean = false
        private set

    /** This device's camera, for [VoiceCameraPreview]. */
    internal val camera: VisionCamera
        get() = vision

    /**
     * Whether this device is muted. WebRTC mutes the microphone. Piccolo suppresses transmission
     * while capture may continue.
     */
    public val isMuted: StateFlow<Boolean> = muted.asStateFlow()

    /**
     * Whether this device's camera is on. It goes off by itself when the app goes to the
     * background, or when the camera fails or is taken by another app.
     */
    public val isCameraEnabled: StateFlow<Boolean> = cameraOn.asStateFlow()

    /**
     * Why joining failed, or why the session stopped under the joined call, or null. Set rather
     * than thrown, since joining runs in an effect. A session that ended normally while the call
     * was joined leaves the call and says so here; one whose socket dropped keeps the call, since
     * the agent may still be on it, and its failure shows here. What the call or the device failed
     * with is an [AgentsException.Transport], with it as the cause. A call that was lost and could
     * not be joined again is over for this device, and [agentState] is idle: finish with [leave] or
     * [end], which takes the agent off it, before starting another.
     */
    public val failure: StateFlow<AgentsException?> = stoppedBy.asStateFlow()

    /** The participants speaking now, by whether each is this device (`true`) or not. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val speakers: StateFlow<List<Boolean>> =
        joined
            .flatMapLatest { call -> call?.speakers ?: flowOf(emptyList()) }
            .stateIn(watch, SharingStarted.Eagerly, emptyList())

    /** Whether somebody else on the call, the agent, is speaking now, as the call measures it. */
    public val isAgentSpeaking: StateFlow<Boolean> =
        speakers.map { list -> list.any { !it } }.stateIn(watch, SharingStarted.Eagerly, false)

    /** Whether the person at this device is speaking now, as the call measures it. */
    public val isPersonSpeaking: StateFlow<Boolean> =
        speakers.map { list -> list.any { it } }.stateIn(watch, SharingStarted.Eagerly, false)

    /**
     * What the agent is doing on the call: connecting until this device has joined, then speaking
     * or listening as the call's speakers say, and between turns thinking while the session works
     * on a reply. Speaking comes from the call, since a reply is written before it is spoken. Idle
     * once [failure] is set or this device has left the call.
     */
    public val agentState: StateFlow<VoiceAgentState> =
        combine(
                combine(failure, left) { failure, left -> failure != null || left },
                joined,
                speakers,
                session.socketState,
            ) { over, call, speakers, socketState ->
                voiceAgentState(over, call != null, speakers, socketState.state)
            }
            .stateIn(watch, SharingStarted.WhileSubscribed(), VoiceAgentState.Connecting)

    // Keep the constructor accessor used by the original companion.
    private constructor(
        context: Context,
        session: AgentSession,
        holding: Holding,
    ) : this(context, session, holding, VoiceSignaling.Default)

    /**
     * The agent's recent audio level from 0 to 1, or null while quiet or off the call. Read it
     * every frame or so. WebRTC measures the samples since the last read.
     */
    public fun agentLevel(): Float? {
        val call = joined.value
        return if (call is SfuCall) {
            agentMeter.read()
        } else {
            call?.agentLevel()
        }
    }

    /**
     * The microphone's recent audio level from 0 to 1, or null while quiet or off the call. Read it
     * as [agentLevel].
     */
    public fun personLevel(): Float? {
        val call = joined.value
        return if (call is SfuCall) {
            personMeter.read()
        } else {
            call?.personLevel()
        }
    }

    /**
     * Joins the call from this device.
     *
     * The agent is already there: it joined when the session was created. The microphone is on,
     * unless [setMuted] turned it off before, and the call plays through the speaker unless a
     * headset is connected. The camera is turned on once the call is joined when [camera] is true,
     * on the back lens, since what an agent is shown is whatever the caller is pointing at: see
     * [setCameraEnabled].
     *
     * It joins with the agents' key, user and token. A join while one is under way, or after the
     * call is joined, does nothing. One after [leave] or [end], which are for good, joins nothing
     * either, and says so in [failure]. Leaving while it is under way wins: whatever it joined is
     * left again. A join that failed or was cancelled leaves what it joined too, and can be tried
     * again.
     */
    public suspend fun join(camera: Boolean = false) {
        val generation = beginJoin() ?: return
        // The call from when it starts. Unless it became [joined], because joining failed, was
        // cancelled or lost to a leave, it is left again rather than kept open with its
        // microphone on and nobody to hang it up. The service and routing go with it.
        var joining: VoiceCall? = null
        var reserved: Capture? = null
        var error: Exception? = null
        try {
            val credentials = session.backend.streamCredentials()
            if (!phase.isCurrent(generation)) return
            if (!granted(Manifest.permission.RECORD_AUDIO)) {
                throw AgentsException.Configuration(
                    "a voice call needs the RECORD_AUDIO permission: ask for it before joining"
                )
            }
            awaitMicrophone(generation)
            val owner =
                synchronized(lock) {
                    if (!phase.isCurrent(generation)) {
                        return
                    }
                    Capture.reserve(signaling).also { deviceCleanup = it }
                }
            reserved = owner
            VoiceCallService.whenTaskRemoved += swipedAway
            device.startService()
            val audio = device.routing()
            owner.routing = audio
            audio.start(preferSpeaker = true)
            val call = joinFirst(generation, credentials, audio) { joining = it }
            synchronized(lock) {
                val on = phase.joined(generation) ?: return
                keep(call)
                phase = on
                stoppedBy.value = null
                capture = owner
                reserved = null
                joining = null
                following = watch.launch { hangUpWhenEnded(generation) }
            }
            Log.i(TAG, "The call is joined.")
            // Only after joining: a join that fails opens no camera.
            if (camera) setCameraEnabled(true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The coordinator, the SFU, WebRTC and the host's token provider throw what they
            // throw; all of it is a call that did not start, which is what `failure` reports.
            error = e
            Log.w(TAG, "The call could not be joined: ${e.javaClass.simpleName}")
        } finally {
            synchronized(lock) {
                if (pending === joining) {
                    pending = null
                }
            }
            try {
                withContext(NonCancellable) { release(reserved, joining, "join failed") }
            } finally {
                // A join a leave overtook reports nothing.
                synchronized(lock) {
                    phase.failed(generation)?.let { idle ->
                        phase = idle
                        AgentsException.reporting(error)?.let { stoppedBy.value = it }
                    }
                }
            }
        }
    }

    /**
     * Mutes or unmutes this device. Piccolo suppresses transmission while muted. A change before or
     * during a join applies to that call, and the agent stays on the call either way.
     */
    public fun setMuted(muted: Boolean) {
        // Under the lock, so a leave on another thread takes the call first or after, never
        // between: a left call is not muted or unmuted.
        synchronized(lock) {
            (pending ?: joined.value)?.setMuted(muted)
            this.muted.value = muted
        }
    }

    /**
     * Turns this device's camera on or off, while the call is joined. It uses the back lens, or the
     * front one on a device with no back camera.
     *
     * While it is on, the agent can look through it: its vision skill asks for what the camera
     * showed when a question was put, and [session] answers with those frames, sampled twice a
     * second from the device's camera. They are kept on this device until asked for, and never sent
     * on the call. Turned off, what it showed is forgotten. It goes off by itself when the app goes
     * to the background, or when the camera fails, and stays off until turned on again.
     */
    public fun setCameraEnabled(enabled: Boolean) {
        // Under the lock: a camera turned on for a call already left would stay on for good.
        synchronized(lock) {
            if (!enabled) {
                stopLooking()
                return
            }
            if (joined.value == null || cameraOn.value) return
            session.cameraFrames = frames
            cameraOn.value = true
            vision.start()
            main.post { foreground.start() }
            cameraWatch =
                watch.launch {
                    // A failure from a camera turned on before is not this one's.
                    val failed =
                        vision.state
                            .dropWhile { it is CameraState.Failed }
                            .first { it is CameraState.Failed } as CameraState.Failed
                    Log.w(TAG, "The camera went off: ${failed.reason}")
                    synchronized(lock) { stopLooking() }
                }
        }
    }

    /**
     * Leaves this device's call. Closes the router session if this device started it; an attached
     * device navigating away lets go of it with [AgentSession.detach], leaving it running, and its
     * transcript stops changing here; one handed over with [of] is left as it was, still followed,
     * since whoever handed it over carries on with it. After leaving, [join] does nothing: another
     * call needs another [VoiceSession].
     */
    public suspend fun leave() {
        leaveCall(holding)
    }

    /**
     * Says that a [leave] or an [end] is on its way, so a call that needs the microphone waits for
     * it rather than fails.
     */
    internal fun expectLeave() {
        synchronized(lock) { deviceCleanup?.isLeaving = true }
    }

    /**
     * Hangs up: leaves the call and ends the agent session, whoever started it. After hanging up,
     * [join] does nothing: another call needs another [VoiceSession].
     */
    public suspend fun end() {
        leaveCall(Holding.Owned)
    }

    /** Turns the camera off and forgets what it showed. Under [lock]. */
    private fun stopLooking() {
        cameraWatch?.cancel()
        cameraWatch = null
        if (!cameraOn.value) return
        vision.stop()
        frames.clear()
        session.cameraFrames = null
        cameraOn.value = false
        main.post { foreground.stop() }
    }

    private fun beginJoin(): Int? =
        synchronized(lock) {
            val next = phase.join()
            if (next != null) {
                phase = next
            } else if (phase.step == CallPhase.Step.Leaving || phase.step == CallPhase.Step.Ended) {
                stoppedBy.value =
                    AgentsException.Configuration(
                        "this voice session has left its call; start or attach a voice session again"
                    )
            }
            next?.generation
        }

    /** A mute or leave during either join must reach the new call before it publishes audio. */
    private suspend fun VoiceCall.joinSession(generation: Int, migratingFrom: String? = null) {
        synchronized(lock) {
            if (!phase.isCurrent(generation)) {
                return
            }
            pending = this
        }
        val conversation = session.session
        join(
            callType = conversation.callType,
            callId = conversation.callId,
            create = true,
            muted = muted.value,
            migratingFrom = migratingFrom,
        )
    }

    /**
     * Waits, for [VoiceDevice.handoverLimitMs] at most, while the microphone this call needs is
     * held only by calls on their way out. One still in use is not waited for: reserving says so.
     */
    private suspend fun awaitMicrophone(generation: Int) {
        withTimeoutOrNull(device.handoverLimitMs) {
            while (phase.isCurrent(generation)) {
                val leaving = Capture.leaving(signaling) ?: break
                left.unlessTrue { leaving.await() }
            }
        }
    }

    /** Publishes a successful join or rejoin under [lock]. */
    private fun keep(call: VoiceCall) {
        call.setMuted(muted.value)
        call.commit()
        pending = null
        hasJoined = true
        joined.value = call
        watching?.cancel()
        watching = watch.launch { follow(call) }
    }

    /** Joins a new call, handing each one it makes to [made] before joining it. */
    private suspend fun joinFirst(
        generation: Int,
        credentials: StreamCredentials,
        audio: AudioRouting,
        made: (VoiceCall) -> Unit,
    ): VoiceCall {
        var call = newCall(credentials, audio).also(made)
        if (!call.joinsOnce) {
            call.joinSession(generation)
            return call
        }
        var isUsed = false
        retryFirstJoin(device.network, stopped = left) { migratingFrom ->
            if (isUsed) call = newCall(credentials, audio).also(made)
            isUsed = true
            call.joinSession(generation, migratingFrom)
        }
        return call
    }

    private fun granted(permission: String): Boolean =
        context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /**
     * Creates a call for the signed-in user. The session owns audio routing for both transports.
     */
    private fun newCall(credentials: StreamCredentials, audio: AudioRouting): VoiceCall {
        val backend = session.backend
        val http = backend.streamHttp
        // The token the coordinator refused is refreshed, as for any other Stream client.
        val held = AtomicReference(credentials.token)
        val coordinator =
            RestCoordinatorJoin(
                http = http,
                apiKey = credentials.apiKey,
                token = { refused ->
                    if (refused == null) held.get()
                    else backend.refreshedStreamToken(refused).also(held::set)
                },
                clientHeader = SfuClientInfo.longHeader(),
                location = location,
            )
        return when (signaling) {
            VoiceSignaling.Piccolo -> {
                val call = device.piccolo(coordinator, backend.coordinatorConnectionId())
                call.onRemoteMute = {
                    synchronized(lock) {
                        if ((pending ?: joined.value) === call) {
                            setMuted(true)
                        }
                    }
                }
                call
            }
            VoiceSignaling.WebRtc -> {
                val dependencies =
                    SfuDependencies(
                        http = http,
                        join = coordinator,
                        link = CoreCoordinatorLink(backend),
                        peers = RtcFactory(context),
                        audio = audio,
                        clientHeaderLong = SfuClientInfo.longHeader(),
                        clientHeaderShort = SfuClientInfo.twirpHeader(),
                        network = device.network,
                    )
                device.webRtc(watch, dependencies, personMeter)
            }
        }
    }

    /**
     * Follows the joined [call]: meters the agent's audio, hangs up when the call ends, and joins
     * once more when the call can't come back by itself.
     */
    private suspend fun follow(call: VoiceCall) = coroutineScope {
        val metering = launch {
            if (call is SfuCall) {
                meterAgent(call)
            }
        }
        val ending = launch {
            val ended = call.ended
            val cause = ended.first()
            // Leaving waits for this collector, so run it in the parent scope.
            watch.launch {
                val reason = "the call has ended; start or attach a voice session again"
                leaveCall(
                    detachedHolding,
                    AgentsException.reporting(cause) ?: AgentsException.Configuration(reason),
                    expected = call,
                )
            }
        }
        val requests = call.needsRejoin
        val signal = requests.first()
        // Remove the meter's sinks before leaving frees the remote tracks.
        metering.cancelAndJoin()
        rejoin(call, signal)
        ending.cancel()
    }

    /** Keeps [agentMeter] on the call's remote audio while [call] is the one joined. */
    private suspend fun meterAgent(call: SfuCall) {
        val metered = HashSet<AudioTrack>()
        try {
            call.remoteAudio.collect { tracks ->
                if (joined.value !== call) return@collect
                val now = tracks.values.toSet()
                for (gone in metered - now) runCatching { gone.removeSink(agentMeter.sink) }
                for (added in now - metered) runCatching { added.addSink(agentMeter.sink) }
                metered.retainAll(now)
                metered.addAll(now)
            }
        } finally {
            for (track in metered) runCatching { track.removeSink(agentMeter.sink) }
            metered.clear()
        }
    }

    /**
     * [lost] could not come back by itself: if the agent is still on the call, the call is left and
     * joined again, as the same user with the same microphone. A join that failed for want of an
     * answer is tried again after [REJOIN_WAIT_MS], once the device has a network, since the first
     * moments after a network returns are when a join fails most. When the agent has gone, the join
     * was refused, no network came back within [SfuCall.OFFLINE_LIMIT_MS] or there were more
     * rejoins than [RejoinBudget] allows, there is no call any more: the failure is shown and what
     * the call held is let go of, see [dropCall]. The camera stays as it was through a rejoin: it
     * is this device's, not the call's.
     */
    private suspend fun rejoin(lost: VoiceCall, signal: RejoinSignal) {
        val generation = phase.generation
        val audio =
            synchronized(lock) { capture?.routing?.takeIf { joined.value === lost } } ?: return
        val failure = finishing("leave the lost call") { lost.leave("rejoin") }
        val last =
            failure
                ?: retryJoin(lost = lost, signal = signal, audio = audio, generation = generation)
        last?.let { dropCall(lost, it) }
    }

    private suspend fun retryJoin(
        lost: VoiceCall,
        signal: RejoinSignal,
        audio: AudioRouting,
        generation: Int,
    ): Throwable? {
        var last: Throwable? = signal.cause
        var nextMigratingFrom = signal.migratingFrom
        var wait = signal.networkWaitMs
        while (mayRejoin(lost, wait)) {
            last =
                rejoinOnce(
                    audio = audio,
                    generation = generation,
                    migratingFrom = nextMigratingFrom,
                    networkFailure = signal.networkFailure,
                )
            val refused = last is SfuJoinException && !last.isRetryable
            if (last == null || refused || !canContinue()) {
                break
            }
            if (last is DrainingEdgeException) {
                nextMigratingFrom = last.edge
            }
            delay(REJOIN_WAIT_MS)
            wait = SfuCall.OFFLINE_LIMIT_MS
        }
        return last
    }

    private fun canContinue(): Boolean = session.isOnCall && session.failure.value == null

    private suspend fun mayRejoin(lost: VoiceCall, wait: Long): Boolean =
        when {
            joined.value !== lost || !canContinue() -> {
                false
            }
            !rejoins.allows(SystemClock.elapsedRealtime()) -> {
                Log.w(TAG, "Too many attempts to rejoin the call.")
                false
            }
            else -> {
                device.network.awaitOnline(wait) && joined.value === lost && canContinue()
            }
        }

    /**
     * Replaces the lost call once the new call joins. Returns what the join failed with, or null
     * when there is nothing more to do: it joined, or this device left meanwhile.
     */
    private suspend fun rejoinOnce(
        audio: AudioRouting,
        generation: Int,
        migratingFrom: String?,
        networkFailure: Boolean,
        io: CoroutineDispatcher = Dispatchers.IO,
    ): Exception? {
        var again: VoiceCall? = null
        return try {
            // Connections kept across a network change may be dead.
            val backend = session.backend
            if (signaling == VoiceSignaling.WebRtc || networkFailure) {
                val pool = backend.streamHttp.connectionPool
                withContext(io) { pool.evictAll() }
            }
            val credentials = backend.streamCredentials()
            currentCoroutineContext().ensureActive()
            check(canContinue()) { "Voice stopped while rejoining" }
            val call = newCall(credentials, audio)
            again = call
            call.joinSession(generation, migratingFrom)
            synchronized(lock) {
                if (phase.isCurrent(generation)) {
                    check(canContinue()) { "Voice stopped while rejoining" }
                    keep(call)
                    again = null
                    Log.i(TAG, "The call is joined again.")
                }
            }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "The call could not be joined again: ${e.javaClass.simpleName}")
            e
        } finally {
            synchronized(lock) {
                if (pending === again) {
                    pending = null
                }
            }
            withContext(NonCancellable) { finishing("leave the call") { again?.leave() } }
        }
    }

    /**
     * [lost] is gone and no call replaces it: shows [cause] in [failure], and lets go of what the
     * call held, which are the camera, the audio routing and the foreground service. The session is
     * left as it is, as it is after a join that failed: the agent may still be on the call, and
     * whoever holds this voice session finishes with [leave] or [end], as always.
     */
    private suspend fun dropCall(lost: VoiceCall, cause: Throwable) {
        val owner =
            synchronized(lock) {
                if (joined.value !== lost) {
                    return
                }
                stoppedBy.value = AgentsException.Transport(CallLost(cause))
                stopLooking()
                joined.value = null
                capture.also { capture = null }
            }
        withContext(NonCancellable) { release(owner) }
    }

    /**
     * Waits for [session] to stop following the conversation under the joined call. Ended normally,
     * such as closed from another screen or ended by the router, the conversation is over and so is
     * the call: it is left, and [failure] says why. A socket that drops is opened again, and one
     * that stopped for good, such as when the router went down or refused it back, is not proof of
     * that, since the call may go on, so the call is kept and only the failure is shown. The agent
     * moving between the call and writing sends a `left` that ends [SessionSocketState.state] but
     * not the session, and is not this.
     */
    private suspend fun hangUpWhenEnded(generation: Int) {
        val dropped = session.awaitStop()
        if (dropped != null) {
            synchronized(lock) {
                if (phase.isCurrent(generation) && joined.value != null) {
                    stoppedBy.value = dropped
                }
            }
        } else {
            leaveCall(
                detachedHolding,
                because =
                    AgentsException.Configuration(
                        "this session has ended; start or attach a voice session again"
                    ),
                generation = generation,
            )
        }
    }

    /**
     * Leaves the call and lets go of the session as [held] says. Never from inside [watching]: it
     * waits for that to stop.
     */
    private suspend fun leaveCall(
        held: Holding,
        because: AgentsException? = null,
        expected: VoiceCall? = null,
        generation: Int? = null,
    ) {
        var watched: Job? = null
        val cleanup: Job?
        val (call, owner) =
            synchronized(lock) {
                val stale =
                    generation != null && (!phase.isCurrent(generation) || joined.value == null)
                if (stale || (expected != null && joined.value !== expected)) {
                    return
                }
                // A leave of its own is not the session ending under the call. Cancelling it from
                // inside itself is harmless: detaching lets go whether or not it is cancelled, and
                // the phase below is reached either way.
                following?.cancel()
                following = null
                // A join still waiting, for a network or between two tries, is given up now rather
                // than when its wait is over.
                val joining = pending
                pending = null
                joining?.abandon()
                cleanup = deviceCleanup?.also { it.isLeaving = true }?.done
                watched = watching
                watching?.cancel()
                watching = null
                phase = phase.leave()
                stopLooking()
                because?.let { stoppedBy.value = it }
                left.value = true
                (joined.value to capture).also {
                    joined.value = null
                    capture = null
                }
            }
        try {
            // Whole, even from a coroutine that leaving cancelled: the SFU is told and WebRTC
            // freed.
            withContext(NonCancellable) {
                // Cancelled is not stopped: the meter takes its sink off the agent's track as it
                // stops, and the call frees that track. One after the other, never both at once.
                watched?.join()
                release(owner, call)
                cleanup?.join()
                // Neither throws for the router being out of reach: closing tells it as a best
                // effort.
                when (held) {
                    Holding.Owned -> session.close()
                    Holding.Watching -> session.detach()
                    Holding.Handed -> Unit
                }
            }
        } finally {
            synchronized(lock) { phase = phase.left() }
        }
    }

    private suspend fun release(owner: Capture?, call: VoiceCall? = null, reason: String = "user") {
        if (owner == null) {
            return
        }
        owner.isLeaving = true
        try {
            finishing("leave the call") { call?.leave(reason) }
        } finally {
            try {
                finishing("stop audio routing") { owner.routing?.stop() }
            } finally {
                VoiceCallService.whenTaskRemoved -= swipedAway
                try {
                    finishing("stop the call service") { device.stopService() }
                } finally {
                    owner.release()
                }
            }
        }
    }

    /** Runs one step of a hang-up, logging rather than throwing what it failed with. */
    private suspend fun finishing(what: String, step: suspend () -> Unit): Exception? =
        try {
            step()
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not $what: ${e.javaClass.simpleName}")
            e
        }

    public companion object {
        /** How long after a join that failed the call is joined again. */
        private const val REJOIN_WAIT_MS = 2_000L

        /**
         * Starts an agent on the new session's own call, `agent:<session id>`, and prepares to join
         * it using [signaling].
         */
        public suspend fun start(
            context: Context,
            agents: StreamAgents,
            options: SessionOptions = SessionOptions(),
            signaling: VoiceSignaling = VoiceSignaling.Default,
        ): VoiceSession =
            VoiceSession(
                suppliedContext = context,
                session = agents.voice(options),
                holding = Holding.Owned,
                signaling = signaling,
            )

        /** Starts a session with the default signaling. */
        @Deprecated(message = "Kept for binary compatibility.", level = DeprecationLevel.HIDDEN)
        public suspend fun start(
            context: Context,
            agents: StreamAgents,
            options: SessionOptions = SessionOptions(),
        ): VoiceSession = VoiceSession(context, agents.voice(options), Holding.Owned)

        /**
         * Joins a call an agent is already on, without creating a session. [signaling] selects how
         * this device connects.
         *
         * [sessionId] is the id the router holds the session by. A session this caller did not open
         * is not found, since reading one is reading a conversation.
         */
        public suspend fun resume(
            context: Context,
            agents: StreamAgents,
            sessionId: String,
            tools: List<AgentTool> = emptyList(),
            signaling: VoiceSignaling = VoiceSignaling.Default,
        ): VoiceSession =
            VoiceSession(
                suppliedContext = context,
                session = agents.sessions.resume(sessionId, tools),
                holding = Holding.Watching,
                signaling = signaling,
            )

        /** Resumes a session with the default signaling. */
        @Deprecated(message = "Kept for binary compatibility.", level = DeprecationLevel.HIDDEN)
        public suspend fun resume(
            context: Context,
            agents: StreamAgents,
            sessionId: String,
            tools: List<AgentTool> = emptyList(),
        ): VoiceSession =
            resume(
                context = context,
                agents = agents,
                sessionId = sessionId,
                tools = tools,
                signaling = VoiceSignaling.Default,
            )

        /**
         * Joins the call of a session that already has voice on, on that session: a chat moved onto
         * its call with [AgentSession.startVoice]. There is no second socket: the chat's runs its
         * tools and holds its approvals, and is opened again after a drop as a text session's is,
         * since the conversation outlives the call. [leave] leaves the call only, and the session
         * goes on being followed; [end] closes it. Throws [AgentsException.Configuration] for a
         * session held in writing, which has no call to join. [signaling] selects how this device
         * connects.
         */
        public fun of(
            context: Context,
            session: AgentSession,
            signaling: VoiceSignaling = VoiceSignaling.Default,
        ): VoiceSession {
            if (session.session.callId.isEmpty()) {
                throw AgentsException.Configuration(
                    "this conversation is held in writing, so there is no call to join: start voice with " +
                        "session.startVoice() first"
                )
            }
            return VoiceSession(
                suppliedContext = context,
                session = session,
                holding = Holding.Handed,
                signaling = signaling,
            )
        }

        /** Joins an existing session with the default signaling. */
        @Deprecated(message = "Kept for binary compatibility.", level = DeprecationLevel.HIDDEN)
        public fun of(context: Context, session: AgentSession): VoiceSession =
            of(context, session, VoiceSignaling.Default)
    }
}

/**
 * What the agent is doing on a call: whether the call is [over] for this device, failed or left,
 * whether this device has [joined], which of the call's active [speakers] are this device (`true`)
 * or someone else, the agent, and what the session is doing. Connecting only before the first join:
 * a call left is idle.
 */
internal fun voiceAgentState(
    over: Boolean,
    joined: Boolean,
    speakers: List<Boolean>,
    state: SessionSocketState.State,
): VoiceAgentState =
    when {
        over -> VoiceAgentState.Idle
        !joined -> VoiceAgentState.Connecting
        speakers.any { !it } -> VoiceAgentState.Speaking
        speakers.any { it } -> VoiceAgentState.Listening
        else ->
            when (state) {
                SessionSocketState.State.Listening -> VoiceAgentState.Listening
                SessionSocketState.State.Responding,
                is SessionSocketState.State.Working -> VoiceAgentState.Thinking
                else -> VoiceAgentState.Idle
            }
    }

/** The joined call was lost and could not be joined again; [cause] is what stopped it last. */
private class CallLost(cause: Throwable) :
    IOException("the call was lost and could not be joined again", cause)

/** One reservation from device startup through the last call's teardown, including rejoins. */
private class Capture private constructor(private val signaling: VoiceSignaling) {
    val done = CompletableDeferred<Unit>()
    var routing: AudioRouting? = null

    /** Whether its call is on its way out, so another may wait for [done]. */
    @Volatile var isLeaving = false

    fun release() {
        synchronized(owners) { owners.remove(this) }
        done.complete(Unit)
    }

    companion object {
        private val owners = mutableSetOf<Capture>()

        /** The owners a call with [signaling] cannot share the microphone with. */
        private fun conflicting(signaling: VoiceSignaling): List<Capture> =
            owners.filter {
                signaling == VoiceSignaling.Piccolo || it.signaling == VoiceSignaling.Piccolo
            }

        /** What to wait for before [reserve], or null when it is free or a call is using it. */
        fun leaving(signaling: VoiceSignaling): Deferred<Unit>? =
            synchronized(owners) {
                    conflicting(signaling).takeIf { all -> all.all { it.isLeaving } }?.firstOrNull()
                }
                ?.done

        fun reserve(signaling: VoiceSignaling): Capture =
            synchronized(owners) {
                if (conflicting(signaling).isNotEmpty()) {
                    throw AgentsException.Configuration(
                        "a Piccolo call needs the microphone to itself: leave the other call first"
                    )
                }
                Capture(signaling).also { owners.add(it) }
            }
    }
}

/** Android resources and call factories used by a voice session. */
internal open class VoiceDevice(private val context: Context) {
    open val network: NetworkSignal by lazy { AndroidNetworkSignal(context) }

    /** How long a join waits for a call on its way out to let go of the microphone. */
    open val handoverLimitMs: Long = 10_000

    open fun startService() = VoiceCallService.start(context, title = "")

    open fun stopService() = VoiceCallService.stop(context)

    open fun routing(): AudioRouting = AudioSwitchRouting(context)

    open fun piccolo(coordinator: CoordinatorJoin, connectionId: String?): PiccoloLink =
        piccoloLink(
            context = context,
            coordinator = coordinator,
            connectionId = connectionId,
            network = network,
        )

    open fun webRtc(
        scope: CoroutineScope,
        dependencies: SfuDependencies,
        meter: VoiceMeter,
    ): VoiceCall =
        SfuCall(scope, dependencies).also { call ->
            call.onMicSamples { samples, _, _ -> meter.measure(samples) }
        }
}
