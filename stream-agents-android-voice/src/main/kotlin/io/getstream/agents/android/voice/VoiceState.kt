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

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.ui.res.stringResource
import io.getstream.agents.android.core.ActiveVoiceCall
import io.getstream.agents.android.core.AgentEvent
import io.getstream.agents.android.core.AgentSession
import io.getstream.agents.android.core.AgentsException
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.SessionSocketState
import io.getstream.agents.android.core.ToolApprovalRequest
import io.getstream.agents.android.core.Turn
import io.getstream.agents.android.voice.internal.sfu.coordinator.SfuJoinException
import java.io.IOException
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Visualization style rendered by [VoiceIndicator]. */
@Immutable
public enum class VoiceVisual {
    /** Stream's layered audio-reactive shader orb ([VoiceGlow]). */
    Glow,

    /** Stream's audio-reactive waveform ([VoiceWave]). */
    Wave,
}

/**
 * Interactive approval prompt shown during a voice call by [VoiceToolApprovalCard].
 *
 * @property arguments What the call will send, as the JSON the agent wrote, so nothing is allowed
 *   blind; null when it sends none.
 */
@Immutable
public data class VoiceToolApproval(
    public val id: String = "",
    public val title: String,
    public val message: String = "",
    public val reason: String? = null,
    public val allowTitle: String = "",
    public val declineTitle: String = "",
    public val isSending: Boolean = false,
    public val failed: Boolean = false,
    public val arguments: String? = null,
)

/** High-level voice session phase with debounced transitions. */
@Immutable
public sealed interface CallConnectionState {
    public data object Idle : CallConnectionState

    public data object Connecting : CallConnectionState

    public data object Ready : CallConnectionState

    public data object Listening : CallConnectionState

    public data object Thinking : CallConnectionState

    public data class Working(public val skills: List<String>) : CallConnectionState

    public data object Speaking : CallConnectionState

    public data object Failed : CallConnectionState

    public val isActive: Boolean
        get() = this != Idle && this != Failed

    @Composable
    public fun statusLabel(): String =
        when (this) {
            Idle,
            Failed -> ""
            Connecting -> stringResource(R.string.stream_ai_voice_status_connecting)
            Ready -> stringResource(R.string.stream_ai_voice_status_ready)
            Listening -> stringResource(R.string.stream_ai_voice_status_listening)
            Thinking -> stringResource(R.string.stream_ai_voice_status_thinking)
            is Working ->
                if (skills.isEmpty()) {
                    stringResource(R.string.stream_ai_voice_status_working)
                } else {
                    val separator = stringResource(R.string.stream_ai_voice_list_conjunction)
                    val formatted = skills.joinToString(separator) { it.replace('_', ' ') }
                    stringResource(R.string.stream_ai_voice_status_working_on, formatted)
                }
            Speaking -> stringResource(R.string.stream_ai_voice_status_speaking)
        }
}

/**
 * User-facing voice trouble reported on [VoiceState.error], resolved to localized text at render
 * time via [message].
 */
@Immutable
public sealed interface VoiceTrouble {
    public data object Offline : VoiceTrouble

    public data object StartFailed : VoiceTrouble

    public data object SpeechRecognition : VoiceTrouble

    public data object Model : VoiceTrouble

    public data object VoiceSynthesis : VoiceTrouble

    public data object Agent : VoiceTrouble

    public data class Custom(public val detail: String) : VoiceTrouble

    @Composable
    public fun message(): String =
        when (this) {
            Offline -> stringResource(R.string.stream_ai_voice_error_offline)
            StartFailed -> stringResource(R.string.stream_ai_voice_error_start_failed)
            SpeechRecognition -> stringResource(R.string.stream_ai_voice_error_stt)
            Model -> stringResource(R.string.stream_ai_voice_error_model)
            VoiceSynthesis -> stringResource(R.string.stream_ai_voice_error_tts)
            Agent -> stringResource(R.string.stream_ai_voice_error_agent)
            is Custom -> detail.ifBlank { stringResource(R.string.stream_ai_voice_error_agent) }
        }
}

/**
 * `@Stable` state holder owning a [VoiceSession], audio metering, debounced voice phase
 * transitions, synchronized captions, the tools the agent calls, and voice tool approvals.
 *
 * Designed to live inside **your own** `ViewModel` via [VoiceState.create] or
 * [VoiceState.forSession] (using `viewModelScope`), or retained automatically across configuration
 * changes via [rememberVoiceState].
 */
@Stable
public class VoiceState
internal constructor(
    public val phase: StateFlow<CallConnectionState>,
    public val isActive: StateFlow<Boolean>,
    public val isMuted: StateFlow<Boolean>,
    public val isCallJoined: StateFlow<Boolean>,
    public val caption: StateFlow<VoiceCaption?>,
    public val pendingApproval: StateFlow<VoiceToolApproval?>,
    /**
     * The tool calls of the agent's answer on the call, as the chat shows them: all of them until
     * the agent starts to talk; then only those running, waiting on the person, or failed; none
     * once the answer is done.
     */
    public val toolCalls: StateFlow<List<VoiceToolCall>>,
    public val error: StateFlow<VoiceTrouble?>,
    public val audioLevel: StateFlow<Float?>,
    /**
     * When this device's call connected, as `SystemClock.elapsedRealtime()`, or null while it isn't
     * connected. A rejoin keeps it.
     */
    public val connectedAt: StateFlow<Long?>,
    /**
     * Whether the agent has put something in the chat since the person last spoke, typed or tapped:
     * interactive UI on a reply, or a tool call waiting on the person there. Cleared by
     * [chatOpened] or any turn of the person's, and when the call is left.
     */
    public val hasWaitingInChat: StateFlow<Boolean>,
    private val startAction: () -> Unit,
    private val setMutedAction: (Boolean) -> Unit,
    private val hangUpAction: () -> Unit,
    private val endAction: () -> Unit,
    private val decideToolAction: (toolCallId: String, allowed: Boolean) -> Unit,
    private val chatOpenedAction: () -> Unit,
    private val closeAction: () -> Unit,
) {
    /** Starts and joins the voice call. Call after `RECORD_AUDIO` permission is granted. */
    public fun start(): Unit = startAction()

    /** Mutes or unmutes the local microphone. */
    public fun setMuted(muted: Boolean): Unit = setMutedAction(muted)

    /** Toggles the local microphone mute state. */
    public fun toggleMute(): Unit = setMutedAction(!isMuted.value)

    /**
     * Leaves the call (and closes the session if this device started it). The tool approval the
     * call screen shows ([pendingApproval]) is declined first.
     */
    public fun hangUp(): Unit = hangUpAction()

    /** Ends the voice session for all participants. */
    public fun end(): Unit = endAction()

    /** Answers a tool approval request raised during the voice session. */
    public fun decideTool(toolCallId: String, allowed: Boolean): Unit =
        decideToolAction(toolCallId, allowed)

    /**
     * Says the person opened the chat: [hasWaitingInChat] stays false until the agent puts
     * something new there. Call it when the person opens the chat and again when they come back
     * from it.
     */
    public fun chatOpened(): Unit = chatOpenedAction()

    /** Releases audio meters, collectors, and leaves any active call as [hangUp] does. */
    public fun close(): Unit = closeAction()

    public companion object {
        /**
         * Creates a [VoiceState] bound to [scope] that calls [createVoiceSession] when [start] is
         * invoked (for example, once `RECORD_AUDIO` permission is granted).
         */
        public fun create(
            scope: CoroutineScope,
            createVoiceSession: suspend () -> VoiceSession,
        ): VoiceState = createInternal(scope) { createVoiceSession() }

        /**
         * Creates a [VoiceState] that upgrades an existing [AgentSession] (such as
         * `sessionState.session` from `stream-agents-android-ui`) onto a live voice call so text
         * and voice share one conversation.
         *
         * When [start] is called, it waits for [session] to become non-null, calls
         * [AgentSession.startVoice] if not already on a call, and joins via [VoiceSession.of] using
         * [signaling]. Leaving the call calls [AgentSession.stopVoice] while keeping the text
         * session open.
         */
        public fun forSession(
            scope: CoroutineScope,
            session: StateFlow<AgentSession?>,
            context: Context? = null,
            signaling: VoiceSignaling = VoiceSignaling.Default,
        ): VoiceState {
            val explicitContext = context?.applicationContext ?: context
            val controller =
                LiveVoiceController(
                    scope = scope,
                    conversation = { session.value },
                    onLeave = { activeSession, startedByUs ->
                        if (activeSession != null && (activeSession.isOnCall || startedByUs)) {
                            try {
                                activeSession.stopVoice()
                            } catch (_: AgentsException) {
                                // The chat may already be closed or offline.
                            }
                        }
                    },
                ) { pending ->
                    val activeSession = session.value ?: session.filterNotNull().first()
                    pending.conversation = activeSession
                    // A session whose socket stopped for good cannot follow the call: the agent is
                    // not put on it, and why shows as the start failing, until the chat opens
                    // another.
                    activeSession.failure.value?.let { throw it }
                    val resolvedContext =
                        explicitContext
                            ?: activeSession.backend.appContext
                            ?: throw IllegalStateException(
                                "VoiceState needs an Android Context: pass context = applicationContext " +
                                    "when creating StreamAgents, or pass context to VoiceState.forSession()."
                            )
                    if (
                        activeSession.session.callId.isEmpty() ||
                            !activeSession.socketState.value.isOnCall
                    ) {
                        pending.startedByUs = true
                        withContext(NonCancellable) { activeSession.startVoice() }
                        currentCoroutineContext().ensureActive()
                    }
                    VoiceSession.of(resolvedContext, activeSession, signaling)
                }
            return controller.toPublicState()
        }

        /** Upgrades a chat with the default signaling. */
        @Deprecated(message = "Kept for binary compatibility.", level = DeprecationLevel.HIDDEN)
        public fun forSession(
            scope: CoroutineScope,
            session: StateFlow<AgentSession?>,
            context: Context? = null,
        ): VoiceState =
            forSession(
                scope = scope,
                session = session,
                context = context,
                signaling = VoiceSignaling.Default,
            )

        /**
         * [conversation] is the session a start that never made a voice session is recorded on, as
         * it is when the start begins, or null when there is none to record on.
         */
        internal fun createInternal(
            scope: CoroutineScope,
            conversation: (() -> AgentSession?)? = null,
            onLeave: (suspend (AgentSession?) -> Unit)? = null,
            createVoiceSession: suspend (Pending) -> VoiceSession,
        ): VoiceState {
            val controller =
                LiveVoiceController(
                    scope = scope,
                    conversation = conversation,
                    onLeave = onLeave?.let { fn -> { session, _ -> fn(session) } },
                    createVoiceSession = createVoiceSession,
                )
            return controller.toPublicState()
        }

        /** Creates a pure in-memory [VoiceState] for `@Preview` and Compose UI tests. */
        public fun preview(
            phase: CallConnectionState = CallConnectionState.Speaking,
            isMuted: Boolean = false,
            isCallJoined: Boolean = phase.isActive,
            caption: VoiceCaption? =
                if (phase == CallConnectionState.Speaking) {
                    VoiceCaption("I checked your order and it arrives tomorrow.", isUser = false)
                } else {
                    null
                },
            pendingApproval: VoiceToolApproval? = null,
            toolCalls: List<VoiceToolCall> = emptyList(),
            error: VoiceTrouble? = null,
            audioLevel: Float? = 0.55f,
            connectedAt: Long? = if (isCallJoined) SystemClock.elapsedRealtime() else null,
            hasWaitingInChat: Boolean = false,
            onStart: () -> Unit = {},
            onHangUp: () -> Unit = {},
            onDecideTool: (toolCallId: String, allowed: Boolean) -> Unit = { _, _ -> },
        ): VoiceState {
            val phaseFlow = MutableStateFlow(phase)
            val isActiveFlow = MutableStateFlow(phase.isActive)
            val isMutedFlow = MutableStateFlow(isMuted)
            val isCallJoinedFlow = MutableStateFlow(isCallJoined)
            val captionFlow = MutableStateFlow(caption)
            val pendingApprovalFlow = MutableStateFlow(pendingApproval)
            val toolCallsFlow = MutableStateFlow(toolCalls)
            val errorFlow = MutableStateFlow(error)
            val audioLevelFlow = MutableStateFlow(audioLevel)
            val connectedAtFlow = MutableStateFlow(connectedAt)
            val hasWaitingInChatFlow = MutableStateFlow(hasWaitingInChat)
            val leave = {
                phaseFlow.value = CallConnectionState.Idle
                isActiveFlow.value = false
                isCallJoinedFlow.value = false
                captionFlow.value = null
                audioLevelFlow.value = null
                connectedAtFlow.value = null
                hasWaitingInChatFlow.value = false
                onHangUp()
            }
            return VoiceState(
                phase = phaseFlow.asStateFlow(),
                isActive = isActiveFlow.asStateFlow(),
                isMuted = isMutedFlow.asStateFlow(),
                isCallJoined = isCallJoinedFlow.asStateFlow(),
                caption = captionFlow.asStateFlow(),
                pendingApproval = pendingApprovalFlow.asStateFlow(),
                toolCalls = toolCallsFlow.asStateFlow(),
                error = errorFlow.asStateFlow(),
                audioLevel = audioLevelFlow.asStateFlow(),
                connectedAt = connectedAtFlow.asStateFlow(),
                hasWaitingInChat = hasWaitingInChatFlow.asStateFlow(),
                startAction = {
                    phaseFlow.value = CallConnectionState.Listening
                    isActiveFlow.value = true
                    isCallJoinedFlow.value = true
                    errorFlow.value = null
                    if (connectedAtFlow.value == null) {
                        connectedAtFlow.value = SystemClock.elapsedRealtime()
                    }
                    onStart()
                },
                setMutedAction = { muted -> isMutedFlow.value = muted },
                hangUpAction = leave,
                endAction = leave,
                decideToolAction = onDecideTool,
                chatOpenedAction = { hasWaitingInChatFlow.value = false },
                closeAction = {},
            )
        }

        @Deprecated(message = "Kept for binary compatibility.", level = DeprecationLevel.HIDDEN)
        public fun preview(
            phase: CallConnectionState = CallConnectionState.Speaking,
            isMuted: Boolean = false,
            isCallJoined: Boolean = phase.isActive,
            caption: VoiceCaption? =
                if (phase == CallConnectionState.Speaking) {
                    VoiceCaption("I checked your order and it arrives tomorrow.", isUser = false)
                } else {
                    null
                },
            pendingApproval: VoiceToolApproval? = null,
            toolCalls: List<VoiceToolCall> = emptyList(),
            error: VoiceTrouble? = null,
            audioLevel: Float? = 0.55f,
            onStart: () -> Unit = {},
            onHangUp: () -> Unit = {},
            onDecideTool: (toolCallId: String, allowed: Boolean) -> Unit = { _, _ -> },
        ): VoiceState =
            preview(
                phase = phase,
                isMuted = isMuted,
                isCallJoined = isCallJoined,
                caption = caption,
                pendingApproval = pendingApproval,
                toolCalls = toolCalls,
                error = error,
                audioLevel = audioLevel,
                onStart = onStart,
                onHangUp = onHangUp,
                onDecideTool = onDecideTool,
            )
    }
}

internal fun resolveVoiceTargetPhase(
    agentIsAudible: Boolean,
    personSpeaking: Boolean,
    conversationState: SessionSocketState.State,
    latestTurnIsUser: Boolean,
    awaitingVoiceForReply: Boolean,
): CallConnectionState =
    when {
        agentIsAudible -> CallConnectionState.Speaking
        personSpeaking || conversationState is SessionSocketState.State.Listening ->
            CallConnectionState.Listening
        conversationState is SessionSocketState.State.Working ->
            CallConnectionState.Working(conversationState.skills)
        conversationState is SessionSocketState.State.Responding -> CallConnectionState.Thinking
        latestTurnIsUser -> CallConnectionState.Thinking
        awaitingVoiceForReply -> CallConnectionState.Thinking
        else -> CallConnectionState.Ready
    }

internal fun filterLiveVoiceTurn(turns: List<Turn>, preExistingTurnIds: Set<String>): Turn? =
    turns.lastOrNull()?.takeUnless { it.id in preExistingTurnIds }

internal fun voiceTroubleForContext(context: String): VoiceTrouble =
    when (context) {
        "stt" -> VoiceTrouble.SpeechRecognition
        "llm",
        "sts" -> VoiceTrouble.Model
        "tts" -> VoiceTrouble.VoiceSynthesis
        else -> VoiceTrouble.Agent
    }

/** The conversation selected by one start, even if the chat changes during its request. */
internal class Pending(@Volatile var conversation: AgentSession?) {
    val voice = CompletableDeferred<VoiceSession?>()
    var job: Job? = null
    @Volatile var startedByUs: Boolean = false
}

@OptIn(ExperimentalCoroutinesApi::class)
private class LiveVoiceController(
    private val scope: CoroutineScope,
    private val conversation: (() -> AgentSession?)?,
    private val onLeave: (suspend (AgentSession?, Boolean) -> Unit)?,
    private val createVoiceSession: suspend (Pending) -> VoiceSession,
) {
    private val phaseFlow = MutableStateFlow<CallConnectionState>(CallConnectionState.Idle)
    private val isActiveFlow = MutableStateFlow(false)
    private val isMutedFlow = MutableStateFlow(false)
    private val isCallJoinedFlow = MutableStateFlow(false)
    private val captionFlow = MutableStateFlow<VoiceCaption?>(null)
    private val pendingApprovalFlow = MutableStateFlow<VoiceToolApproval?>(null)
    private val toolCallsFlow = MutableStateFlow<List<VoiceToolCall>>(emptyList())
    private val errorFlow = MutableStateFlow<VoiceTrouble?>(null)
    private val audioLevel = MutableStateFlow<Float?>(null)
    private val connectedAtFlow = MutableStateFlow<Long?>(null)
    private val hasWaitingInChatFlow = MutableStateFlow(false)

    /** The turns that put something in the chat for the person on this call. */
    private val waitingFlow = MutableStateFlow<Set<String>>(emptySet())

    /** Those of [waitingFlow] that were there when the person last opened the chat. */
    private val seenFlow = MutableStateFlow<Set<String>>(emptySet())

    @Volatile private var activeVoice: VoiceSession? = null

    /** The start under way, until it is left. */
    private var starting: Pending? = null

    /** The call of the start under way, until it is left. Under [lock]. */
    private var recorder: VoiceCallRecorder? = null

    /** The leave under way, which a start waits for. */
    private var leaving: Job? = null

    /**
     * The approvals the chat asked for before this start's call, which hanging up leaves for the
     * chat to answer. Under [lock].
     */
    private var chatApprovals: Set<String> = emptySet()

    /** Guards [activeVoice] against a start setting it while a leave or another start takes it. */
    private val lock = Any()

    init {
        scope.coroutineContext[Job]?.invokeOnCompletion { close() }
    }

    private fun setPhase(phase: CallConnectionState) {
        // isActive first: a start reading the phase never finds an ended call still active.
        isActiveFlow.value = phase.isActive
        phaseFlow.value = phase
    }

    fun start() {
        if (phaseFlow.value.isActive) return
        // A call that failed is left before it is joined again, and a hang-up still under way is
        // waited for, so the agent is put on the call after it was taken off, not before.
        val recording = VoiceCallRecorder()
        // The conversation this start is for, recorded on when no voice session is made.
        val pending = Pending(conversation?.invoke())
        // A call that failed while still joined is recorded as it is left here, at this time.
        val leftAt = Clock.System.now()
        val leftAtRealtime = SystemClock.elapsedRealtime()
        val failed: VoiceSession?
        val previous: VoiceCallRecorder?
        val shownBefore: ActiveVoiceCall?
        val cleanup: Job?
        val before: Job?
        synchronized(lock) {
            starting?.job?.cancel()
            starting = pending
            failed = activeVoice
            activeVoice = null
            previous = recorder.takeIf { failed != null }
            shownBefore = previous?.leaving()
            recorder = recording
            chatApprovals = emptySet()
            val previousLeave = leaving
            cleanup =
                if (failed != null) {
                    CoroutineScope(Dispatchers.IO)
                        .launch(start = CoroutineStart.LAZY) {
                            withContext(NonCancellable) {
                                previousLeave?.join()
                                failed.leave()
                                previous?.left(leftAt, leftAtRealtime)?.let {
                                    failed.session.recordCall(it)
                                }
                            }
                        }
                        .also { leaving = it }
                } else {
                    null
                }
            before = cleanup ?: previousLeave
        }
        cleanup?.start()
        if (shownBefore != null) failed?.session?.detachCall(shownBefore)
        setPhase(CallConnectionState.Connecting)
        errorFlow.value = null
        captionFlow.value = null
        toolCallsFlow.value = emptyList()
        connectedAtFlow.value = null
        forgetWaitingInChat()

        val made = pending.voice
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                before?.join()
                val voice =
                    try {
                        createVoiceSession(pending)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        ensureActive()
                        val trouble = voiceTrouble(e, VoiceTrouble.StartFailed)
                        isCallJoinedFlow.value = false
                        errorFlow.value = trouble
                        setPhase(CallConnectionState.Failed)
                        recording
                            .failed(Clock.System.now(), SystemClock.elapsedRealtime())
                            .record
                            ?.let { pending.conversation?.recordCall(it) }
                        return@launch
                    }
                made.complete(voice)
                // Hung up meanwhile: the leave leaves it. Checked under the lock a leave takes, so
                // a
                // leave either cancels this first or finds the voice session in [activeVoice].
                synchronized(lock) {
                    ensureActive()
                    activeVoice = voice
                    chatApprovals = voice.session.approvals.value.mapTo(HashSet()) { it.id }
                }

                // The tools the agent calls on the call. Those of what was said before it, in
                // writing,
                // are the chat's.
                val earlier = voice.session.socketState.value.turns.mapTo(HashSet()) { it.id }
                launch {
                    val startedAt = HashMap<String, Long>()
                    voice.session.socketState.collect { conversation ->
                        toolCallsFlow.value =
                            VoiceToolCall.latestAnswer(conversation, startedAt, earlier)
                    }
                }

                // What the agent put in the chat for the person meanwhile.
                launch {
                    combine(voice.session.socketState, voice.session.approvals) {
                            conversation,
                            approvals ->
                            waitingInChat(
                                conversation.turns,
                                earlier,
                                approvals.mapTo(HashSet()) { it.id },
                                voice.session::asksFirst,
                            )
                        }
                        .collect { waitingFlow.value = it }
                }
                launch {
                    combine(waitingFlow, seenFlow) { waiting, seen ->
                            (waiting - seen).isNotEmpty()
                        }
                        .collect { hasWaitingInChatFlow.value = it }
                }

                // Observe mute state, failures, and pending tool approvals
                launch {
                    combine(
                            voice.isJoined,
                            voice.isMuted,
                            voice.failure,
                            voice.session.approvals,
                        ) { joined, muted, failure, approvals ->
                            Quad(joined, muted, failure, approvals.firstOrNull())
                        }
                        .collect { (joined, muted, failure, approvalRequest) ->
                            isCallJoinedFlow.value = joined
                            isMutedFlow.value = muted
                            pendingApprovalFlow.update { current ->
                                approvalRequest?.toVoiceToolApproval(
                                    existing = current?.takeIf { it.id == approvalRequest.id }
                                )
                            }
                            if (failure != null) {
                                errorFlow.value =
                                    voiceTrouble(
                                        failure,
                                        VoiceTrouble.Agent,
                                        joined = voice.hasJoined,
                                    )
                                setPhase(CallConnectionState.Failed)
                            }
                        }
                }

                // Surface agent-side STT / LLM / TTS errors while the call stays up
                launch {
                    voice.session.events().collect { event ->
                        when (event.kind) {
                            AgentEvent.Kind.Error -> {
                                errorFlow.value = voiceTroubleForContext(event.string("context"))
                            }
                            AgentEvent.Kind.Heard,
                            AgentEvent.Kind.Responding,
                            AgentEvent.Kind.Spoke -> {
                                if (phaseFlow.value != CallConnectionState.Failed) {
                                    errorFlow.value = null
                                }
                            }
                            else -> Unit
                        }
                    }
                }

                // The call on its session: shown once it joins, recorded once it is over.
                val book =
                    VoiceCallBook(
                        voice.session,
                        recording,
                        lock,
                        connectedAtFlow,
                        isCurrent = { activeVoice === voice },
                    ) { connectedAt ->
                        ActiveVoiceCall(
                            connectedAt,
                            isMutedFlow.asStateFlow(),
                            ::setMuted,
                            ::hangUp,
                        )
                    }
                launch { book.follow(voice.isJoined, voice.failure) }

                // Debounced phase & caption loop, on the call's 10ms audio levels, once it joins
                launch {
                    voice.isJoined.collect { joined ->
                        if (joined) {
                            runCallLoop(voice)
                        } else {
                            audioLevel.value = null
                        }
                    }
                }

                voice.join()
            }
        // Settled however the start ends, cancelled before it ran included, so a leave never
        // waits for it forever.
        job.invokeOnCompletion { made.complete(null) }
        synchronized(lock) {
            pending.job = job
            if (starting !== pending) {
                job.cancel()
            }
        }
        job.start()
    }

    fun chatOpened() {
        // False first: the collector recomputes once [seenFlow] changes, so something new that
        // landed meanwhile lights the dot again.
        hasWaitingInChatFlow.value = false
        seenFlow.update { it + waitingFlow.value }
    }

    private fun forgetWaitingInChat() {
        waitingFlow.value = emptySet()
        seenFlow.value = emptySet()
        hasWaitingInChatFlow.value = false
    }

    private suspend fun runCallLoop(voice: VoiceSession) {
        val captions = VoiceCaptionTracker()
        // Exclude turns written in text chat before this voice call started so old messages
        // neither show as live captions nor lock the phase into Thinking for AWAIT_VOICE_MILLIS.
        val preExistingTurnIds = voice.session.socketState.value.turns.mapTo(HashSet()) { it.id }

        var phase: CallConnectionState = CallConnectionState.Ready
        var since = SystemClock.elapsedRealtime()
        var wanted: CallConnectionState = phase
        var wantedSince = since
        var spokenTurn: String? = null
        var writtenTurn: String? = null
        var writtenAt = since
        var last = since

        while (scope.isActive && voice.isJoined.value) {
            val now = SystemClock.elapsedRealtime()
            val agent = voice.agentLevel()
            val person = voice.personLevel()
            val conversation = voice.session.socketState.value
            val turn = filterLiveVoiceTurn(conversation.turns, preExistingTurnIds)
            if (turn?.isAgent == true && turn.id != writtenTurn) {
                writtenTurn = turn.id
                writtenAt = now
            }
            if (agent != null && turn?.isAgent == true) spokenTurn = turn.id

            val personSpeaking = voice.isPersonSpeaking.value
            val target =
                resolveVoiceTargetPhase(
                    agentIsAudible = agent != null,
                    personSpeaking = personSpeaking,
                    conversationState = conversation.state,
                    latestTurnIsUser = turn != null && !turn.isAgent,
                    awaitingVoiceForReply =
                        turn != null &&
                            turn.id != spokenTurn &&
                            now - writtenAt < AWAIT_VOICE_MILLIS,
                )

            if (target != wanted) {
                wanted = target
                wantedSince = now
            }
            val settle =
                if (wanted == CallConnectionState.Ready) READY_SETTLE_MILLIS else SETTLE_MILLIS
            if (wanted != phase && now - since >= MIN_PHASE_MILLIS && now - wantedSince >= settle) {
                phase = wanted
                since = now
            }

            audioLevel.value =
                when (phase) {
                    CallConnectionState.Speaking -> agent ?: 0f
                    CallConnectionState.Listening -> person ?: 0f
                    else -> null
                }

            val caption =
                captions.update(
                    turn = turn,
                    agentIsAudible = agent != null,
                    agentIsAnswering =
                        conversation.state is SessionSocketState.State.Responding ||
                            conversation.state is SessionSocketState.State.Working,
                    now = now,
                    elapsed = now - last,
                )

            if (phaseFlow.value != CallConnectionState.Failed) {
                setPhase(phase)
                captionFlow.value = caption
            }
            last = now
            delay(33L)
        }
    }

    fun setMuted(muted: Boolean) {
        activeVoice?.setMuted(muted)
    }

    fun hangUp() {
        leaveInternal(endForAll = false)
    }

    fun end() {
        leaveInternal(endForAll = true)
    }

    fun decideTool(toolCallId: String, allowed: Boolean) {
        val session = activeVoice?.session ?: return
        pendingApprovalFlow.update { current ->
            val pending = current?.takeIf { it.id == toolCallId } ?: return@update current
            pending.copy(isSending = true, failed = false)
        }
        scope.launch {
            try {
                session.decide(toolCallId, allowed)
            } catch (e: CancellationException) {
                throw e
            } catch (_: AgentsException) {
                pendingApprovalFlow.update { current ->
                    val pending = current?.takeIf { it.id == toolCallId } ?: return@update current
                    pending.copy(isSending = false, failed = true)
                }
            }
        }
    }

    fun close() {
        leaveInternal(endForAll = false)
    }

    private fun leaveInternal(endForAll: Boolean) {
        // Read first: the time spent hanging up is not the call's.
        val endedAt = Clock.System.now()
        val endedAtRealtime = SystemClock.elapsedRealtime()
        val pending: Pending?
        val raisedBefore: Set<String>
        val joined: VoiceSession?
        val recording: VoiceCallRecorder?
        val call: ActiveVoiceCall?
        val before: Job?
        val declined = if (endForAll) null else pendingApprovalFlow.value?.id
        val nextLeave: Job?
        synchronized(lock) {
            pending = starting
            starting = null
            pending?.job?.cancel()
            joined = activeVoice
            activeVoice = null
            recording = recorder
            recorder = null
            call = recording?.leaving()
            raisedBefore = chatApprovals
            chatApprovals = emptySet()
            before = leaving
            val toDecline = declined?.takeIf { it !in raisedBefore }
            nextLeave =
                if (joined == null && pending == null) {
                    null
                } else {
                    CoroutineScope(Dispatchers.IO)
                        .launch(start = CoroutineStart.LAZY) {
                            withContext(NonCancellable) {
                                before?.join()
                                // A call still being joined is left once its voice session is made.
                                // One never made can still have put the agent on the call.
                                val voice = joined ?: pending?.voice?.await()
                                if (toDecline != null) {
                                    try {
                                        voice?.session?.decide(toDecline, allowed = false)
                                    } catch (_: AgentsException) {
                                        // Not sent: leaving goes on, and the router settles the
                                        // call.
                                    }
                                }
                                if (endForAll) {
                                    voice?.end()
                                } else {
                                    voice?.leave()
                                    onLeave?.invoke(
                                        voice?.session ?: pending?.conversation,
                                        pending?.startedByUs == true,
                                    )
                                }
                                recording?.left(endedAt, endedAtRealtime)?.let {
                                    (voice?.session ?: pending?.conversation)?.recordCall(it)
                                }
                            }
                        }
                        .also { leaving = it }
                }
        }
        // A call started right after this one waits for it, though its leave has yet to begin.
        joined?.expectLeave()
        // Off the session at once, not after the leave's network round trip.
        if (call != null) joined?.session?.detachCall(call)
        connectedAtFlow.value = null
        forgetWaitingInChat()
        audioLevel.value = null
        setPhase(CallConnectionState.Idle)
        isMutedFlow.value = false
        isCallJoinedFlow.value = false
        captionFlow.value = null
        pendingApprovalFlow.value = null
        toolCallsFlow.value = emptyList()
        nextLeave?.start()
    }

    fun toPublicState(): VoiceState =
        VoiceState(
            phase = phaseFlow.asStateFlow(),
            isActive = isActiveFlow.asStateFlow(),
            isMuted = isMutedFlow.asStateFlow(),
            isCallJoined = isCallJoinedFlow.asStateFlow(),
            caption = captionFlow.asStateFlow(),
            pendingApproval = pendingApprovalFlow.asStateFlow(),
            toolCalls = toolCallsFlow.asStateFlow(),
            error = errorFlow.asStateFlow(),
            audioLevel = audioLevel.asStateFlow(),
            connectedAt = connectedAtFlow.asStateFlow(),
            hasWaitingInChat = hasWaitingInChatFlow.asStateFlow(),
            startAction = ::start,
            setMutedAction = ::setMuted,
            hangUpAction = ::hangUp,
            endAction = ::end,
            decideToolAction = ::decideTool,
            chatOpenedAction = ::chatOpened,
            closeAction = ::close,
        )

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    private companion object {
        const val MIN_PHASE_MILLIS = 400L
        const val SETTLE_MILLIS = 150L
        const val READY_SETTLE_MILLIS = 800L
        const val AWAIT_VOICE_MILLIS = 10_000L
    }
}

private fun ToolApprovalRequest.toVoiceToolApproval(
    existing: VoiceToolApproval?
): VoiceToolApproval =
    VoiceToolApproval(
        id = id,
        title = approval.title,
        message = approval.message.orEmpty(),
        reason = reason.ifEmpty { null },
        allowTitle = approval.allowTitle?.takeIf { it.isNotBlank() }.orEmpty(),
        declineTitle = approval.declineTitle?.takeIf { it.isNotBlank() }.orEmpty(),
        isSending = existing?.isSending == true,
        failed = existing?.failed == true,
        arguments = call.arguments.ifBlank { null },
    )

private fun voiceTrouble(
    error: Throwable,
    fallback: VoiceTrouble,
    joined: Boolean = false,
): VoiceTrouble {
    val visited = HashSet<Throwable>()
    val causes = generateSequence(error) { it.cause }.takeWhile(visited::add).toList()
    val nonRetryableJoin =
        causes.filterIsInstance<SfuJoinException>().firstOrNull { !it.isRetryable }
    val message = error.message
    return when {
        nonRetryableJoin != null && !joined -> VoiceTrouble.StartFailed
        nonRetryableJoin != null ->
            nonRetryableJoin.message?.takeIf { it.isNotBlank() }?.let(VoiceTrouble::Custom)
                ?: fallback
        causes.any(::isVoiceOfflineError) -> VoiceTrouble.Offline
        !message.isNullOrBlank() -> VoiceTrouble.Custom(message)
        else -> fallback
    }
}

private fun isVoiceOfflineError(error: Throwable): Boolean {
    val message = error.message?.lowercase().orEmpty()
    return error is AgentsException.Transport ||
        error is AgentsException.SocketClosed ||
        error is IOException ||
        VOICE_OFFLINE_HINTS.any { message.contains(it) }
}

private val VOICE_OFFLINE_HINTS =
    listOf(
        "unable to resolve host",
        "no address associated with hostname",
        "failed to connect",
        "network is unreachable",
        "software caused connection abort",
        "connection reset",
        "socket closed",
        "could not get through",
    )
