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

package io.getstream.agents.androidassistant

import android.Manifest
import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import io.getstream.agents.android.a2ui.generativeui.A2UIRenderer
import io.getstream.agents.android.core.AgentSession
import io.getstream.agents.android.core.AgentsException
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.SessionOptions
import io.getstream.agents.android.core.SessionSocketState
import io.getstream.agents.android.openui.generativeui.OpenUIRenderer
import io.getstream.agents.android.ui.AIMessage
import io.getstream.agents.android.ui.AIUIHost
import io.getstream.agents.android.ui.AgentSessionState
import io.getstream.agents.android.ui.MessageRole
import io.getstream.agents.android.ui.SessionConnectionState
import io.getstream.agents.android.ui.ThinkingStatus
import io.getstream.agents.android.voice.VoiceSession
import io.getstream.agents.android.voice.VoiceSignaling
import io.getstream.agents.androidassistant.components.TripComponents
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The conversation on screen, and switching to another.
 *
 * A new conversation's session opens as soon as it shows, and is deleted again if the person leaves
 * before a question asked in it reached its channel, so it is not left in the list empty. A
 * question still on its way as the person leaves is waited for: the conversation is kept if it
 * lands, and deleted if it fails. A conversation from the list is followed again by its id, and one
 * that ended carries on when it is next asked something.
 *
 * It lives as long as the activity, so turning the phone keeps the conversation, and picking
 * another one closes the last.
 *
 * A new conversation can be incognito: its session keeps no channel, so it is never listed, and it
 * is shown from the session's socket. Leaving it ends it for good.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val shown = MutableStateFlow<String?>(null)
    private val screenId = MutableStateFlow(0)
    private val failed = MutableStateFlow<String?>(null)
    private val incognito = MutableStateFlow(false)
    private val interactive = MutableStateFlow(InteractiveUi.stored(application))
    // Whether the conversation on screen was started with the agent's UI instructions.
    private var shownWithUi = interactive.value

    /**
     * The conversation open, or null for a new one that has not been written to, or an incognito
     * one.
     */
    val selected: StateFlow<String?> = shown.asStateFlow()

    /** Whether the conversation open is a new one that keeps nothing. */
    val isIncognito: StateFlow<Boolean> = incognito.asStateFlow()

    /**
     * Which conversation the screen was opened for. It changes only when the person picks one, so a
     * new conversation getting its session keeps the screen it was started on.
     */
    val screen: StateFlow<Int> = screenId.asStateFlow()

    /** The tools the agent may call, which run on this phone. */
    private val tools = DeviceTools(application).all

    /** The phone's own views the agent can place in its UI, in the chat and on a call. */
    private val components = TripComponents.load(application)

    // Whether the list has been told about this new conversation.
    private var isAnnounced = false

    // A new conversation's session, opened as it showed and not used yet. Leaving without using it
    // deletes it, once a question on its way failed, so it is not left in the list.
    private var unused: String? = null

    /**
     * The activity the sign-in pages of connectors open over, while the screen is up. The tool
     * approver outlives it, since it lives with the conversation.
     */
    var signIn: SignIn? = null

    // What belongs to the conversation on screen, and goes when another is picked.
    private var screenScope = newScreenScope()
    private var openedFor: String? = null
    private val states = MutableStateFlow(newState())

    /**
     * The conversation on screen: its messages, what the agent is doing, and its tool calls. A new
     * one each time another conversation is picked, which lives as long as the screen's scope.
     */
    val conversation: StateFlow<AgentSessionState> = states.asStateFlow()

    /** The conversation's session, once it is open. */
    val session: StateFlow<AgentSession?> =
        states.flatMapLatest { it.session }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Why the backend would not take a setting, or why the session stopped, or null. */
    val failure: StateFlow<Failure?> =
        session
            .flatMapLatest { session ->
                if (session == null) {
                    failed.map { failureOf(it, stopped = null, isIncognito = false) }
                } else {
                    combine(failed, session.failure, incognito) { setting, stopped, keepsNothing ->
                        failureOf(setting, stopped?.message, keepsNothing)
                    }
                }
            }
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Puts away a failure that trying again would not change. */
    fun dismissFailure() {
        failed.value = null
    }

    private val calling = MutableStateFlow<VoiceSession?>(null)
    private val voiceShown = MutableStateFlow(false)
    private val voiceFailed = MutableStateFlow<String?>(null)
    /**
     * Starting or holding the call, set on the main thread and read by a hang-up retrying off it.
     */
    @Volatile private var voiceJob: Job? = null

    /** Whether voice mode is up, over the chat. */
    val isVoiceShown: StateFlow<Boolean> = voiceShown.asStateFlow()

    /** The call in voice mode, once it has started. */
    val voice: StateFlow<VoiceSession?> = calling.asStateFlow()

    /** Why voice mode could not start, or why the camera could not, or null. */
    val voiceFailure: StateFlow<String?> = voiceFailed.asStateFlow()

    private val format = MutableStateFlow(ReplyFormat.stored(application))

    /** How the agent writes its replies, which picks the renderer for their generated UI. */
    val replyFormat: StateFlow<ReplyFormat> = format.asStateFlow()

    private val preferences = application.getSharedPreferences("juno", Context.MODE_PRIVATE)
    private val signaling =
        MutableStateFlow(
            when (preferences.getString("signaling", null)) {
                VoiceSignaling.Piccolo.name -> VoiceSignaling.Piccolo
                else -> VoiceSignaling.Default
            }
        )

    /** Signaling for the next voice call on this phone. */
    val voiceSignaling: StateFlow<VoiceSignaling> = signaling.asStateFlow()

    private val brands = MutableStateFlow(Brand.stored(application))

    /** The brand the agent's UI wears, in the chat and on a call. */
    val brand: StateFlow<Brand> = brands.asStateFlow()

    /**
     * Renders the generated UI of replies, in either format, and sends back what the person does in
     * it. One for the screen's life, whatever the reply format, so earlier replies keep their UI
     * and its state when the format changes, Markdown included.
     */
    val uiHost: AIUIHost = newUiHost()

    /**
     * Shows the UI of what is said on the call, apart from the chat's, whose replies it would
     * otherwise take for the whole conversation.
     */
    val callUiHost: AIUIHost = newUiHost()

    init {
        // The backend's agent decides the format; follow it when it can say.
        viewModelScope.launch {
            ReplyFormat.fetch()?.takeIf { it != format.value }?.let(::useFormat)
        }
    }

    /** Has the agent write in [chosen] from the next new conversation. */
    fun chooseReplyFormat(chosen: ReplyFormat) {
        useFormat(chosen)
        viewModelScope.launch {
            if (!ReplyFormat.save(chosen))
                failed.value = "The backend would not change the reply format."
        }
    }

    private fun useFormat(chosen: ReplyFormat) {
        if (chosen == format.value) return
        format.value = chosen
        ReplyFormat.store(getApplication(), chosen)
    }

    /**
     * Whether new conversations started on this phone are told the agent's UI instructions. A
     * conversation keeps what it was started with.
     */
    val interactiveUi: StateFlow<Boolean> = interactive.asStateFlow()

    /** Has new conversations told the agent's UI instructions, or not. */
    fun chooseInteractiveUi(on: Boolean) {
        interactive.value = on
        InteractiveUi.store(getApplication(), on)
    }

    /**
     * Applies what changed in the settings as they close: a new conversation on screen that nothing
     * was asked in is started again if Interactive UI no longer matches it. A setting the backend
     * refused is still shown.
     */
    fun closeSettings() {
        val untouched = openedFor == null && states.value.messages.value.isEmpty()
        if (shownWithUi == interactive.value || !untouched || voiceShown.value) return
        val refused = failed.value
        show(null, incognito.value)
        failed.value = refused
    }

    /** Selects signaling for the next call on this phone. */
    fun usePiccolo(enabled: Boolean) {
        val chosen =
            if (enabled) {
                VoiceSignaling.Piccolo
            } else {
                VoiceSignaling.WebRtc
            }
        signaling.value = chosen
        val editor = preferences.edit()
        editor.putString("signaling", chosen.name)
        editor.apply()
    }

    /** Has the agent's UI wear [chosen], in every conversation, straight away. */
    fun chooseBrand(chosen: Brand) {
        brands.value = chosen
        Brand.store(getApplication(), chosen)
    }

    /** A host for the agent's UI, in either format, whose actions ask in this conversation. */
    private fun newUiHost(): AIUIHost =
        AIUIHost(renderers = listOf(OpenUIRenderer(), A2UIRenderer()), components = components) {
            action ->
            conversation.value.createResponse(action.label, uiAction = action.json)
        }

    /**
     * Shows a conversation from the list, or a new one for null, closing the one on screen. Only a
     * new one can be [incognito]: one in the list is kept already.
     */
    fun show(sessionId: String?, incognito: Boolean = false) {
        leave()
        screenScope = newScreenScope()
        openedFor = sessionId
        this.incognito.value = incognito && sessionId == null
        isAnnounced = false
        unused = null
        failed.value = null
        states.value = newState()
        shown.value = sessionId
        screenId.value++
    }

    /**
     * Starts a new chat that keeps nothing, or a kept one in place of it, ending the conversation
     * on screen.
     */
    fun toggleIncognito() {
        show(null, incognito = !incognito.value)
    }

    /** Switches to voice mode on this conversation, starting a session for a new one. */
    fun talk() {
        val state = states.value
        screenScope.launch {
            val session = state.session.filterNotNull().first()
            markUsed(session)
            voiceFailed.value = null
            voiceShown.value = true
        }
    }

    /** What a call is better with on this Android, and does not need. */
    private fun callExtras(): Array<String> =
        listOfNotNull(
                Manifest.permission.POST_NOTIFICATIONS.takeIf {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                },
                Manifest.permission.BLUETOOTH_CONNECT.takeIf {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                },
            )
            .toTypedArray()

    /**
     * Puts the agent on the chat session's call and joins it, with a second session of its own that
     * runs no tools: the chat's socket stays open and runs them. The microphone is asked for first.
     * The agent leaving, or voice stopping here or on another device, ends voice mode. A call that
     * could not be joined, or was lost for good, is let go of and the agent taken off it: voice
     * mode stays, with why and a way to call again.
     */
    fun startVoice() {
        val session = this.session.value ?: return
        if (voiceJob != null) return
        voiceJob =
            viewModelScope.launch {
                if (!Permissions.allOf(getApplication(), Manifest.permission.RECORD_AUDIO)) {
                    voiceFailed.value = "Talking to Juno needs the microphone."
                    return@launch
                }
                // Asked for once the microphone is granted, and the call starts whatever the
                // answer: without them it only has no notification, or plays on the loudspeaker
                // with a Bluetooth headset connected.
                Permissions.allOf(getApplication(), *callExtras())
                try {
                    session.startVoice()
                } catch (e: AgentsException) {
                    voiceFailed.value = e.message
                    return@launch
                }
                try {
                    val voice =
                        VoiceSession.resume(
                            context = getApplication(),
                            agents = Assistant.agents,
                            sessionId = session.id,
                            signaling = signaling.value,
                        )
                    calling.value = voice
                    val conversation = voice.session
                    var hasBeenOnCall = conversation.isOnCall
                    voice.join()
                    // Voice stopped, here or on another device, carries the conversation on in
                    // writing: leave the call Juno left. Voice is not stopped again, which would
                    // end a call started since. Only Juno leaving counts, not the call's session
                    // arriving.
                    val over =
                        conversation.socketState
                            .filter { socketState ->
                                val hasLeft = hasBeenOnCall && !socketState.isOnCall
                                hasBeenOnCall = socketState.isOnCall
                                socketState.state == SessionSocketState.State.Ended || hasLeft
                            }
                            .map { null }
                    // The call failing, as it is joined or any time after, is not Juno leaving: it
                    // is still on the call, talking to nobody.
                    val failed = merge(over, voice.failure.filterNotNull()).first()
                    // A session that ended says so as a failure too, and is not one.
                    val ended =
                        voice.session.socketState.value.state == SessionSocketState.State.Ended
                    if (failed == null || ended) {
                        closeVoice()
                    } else {
                        dropVoice(voice, session, failed)
                    }
                } catch (e: AgentsException) {
                    dropVoice(calling.value, session, e)
                }
            }
    }

    /**
     * Leaves the call and takes the agent off it, which carries the conversation on in writing, and
     * goes back to the chat. Leaving an attached call keeps the session.
     */
    fun hangUp() {
        val session = this.session.value?.takeIf { voiceShown.value }
        closeVoice()
        if (session != null) {
            // Not the screen's scope, which may be going: the agent has to be taken off either way.
            CoroutineScope(Dispatchers.IO).launch { takeOffCall(session) }
        }
    }

    fun setMuted(muted: Boolean) {
        calling.value?.setMuted(muted)
    }

    /** Shows Juno the camera or stops, asking for the camera the first time. */
    fun setCameraEnabled(enabled: Boolean) {
        val voice = calling.value ?: return
        viewModelScope.launch {
            if (enabled && !Permissions.allOf(getApplication(), Manifest.permission.CAMERA)) {
                voiceFailed.value = "Showing Juno the camera needs the camera."
                return@launch
            }
            voiceFailed.value = null
            voice.setCameraEnabled(enabled)
        }
    }

    override fun onCleared() {
        hangUp()
        leave()
    }

    /**
     * Lets go of a call that failed and takes the agent off it, and stays in voice mode to say why,
     * with no call on screen.
     */
    private fun dropVoice(voice: VoiceSession?, session: AgentSession, failed: AgentsException) {
        voiceJob = null
        calling.value = null
        voiceFailed.value = failed.message
        CoroutineScope(Dispatchers.IO).launch {
            withContext(NonCancellable) { voice?.leave() }
            takeOffCall(session)
        }
    }

    /** Calls again after a call that failed. */
    fun callAgain() {
        if (calling.value != null) return
        voiceJob?.cancel()
        voiceJob = null
        voiceFailed.value = null
        startVoice()
    }

    private fun closeVoice() {
        val voice = calling.value
        voiceJob?.cancel()
        voiceJob = null
        calling.value = null
        voiceShown.value = false
        if (voice != null)
            CoroutineScope(Dispatchers.IO).launch { withContext(NonCancellable) { voice.leave() } }
    }

    /**
     * Stops voice until the router has heard it, so the agent does not stay on the call talking to
     * nobody. Offline, or with the router busy or briefly down, it is asked again, a little later
     * each time, for as long as the app runs. Stopping voice that is already off answers as a
     * success; a 404 is a session the router no longer has, which took the agent off with it; any
     * other refusal would be answered the same again. Once voice is started again on this same
     * conversation it gives up, as a stop arriving late would end the call just started; voice on
     * another conversation is another call, and this one is still stopped.
     */
    private suspend fun takeOffCall(session: AgentSession) {
        var wait = 1.seconds
        while (true) {
            if (this.session.value?.id == session.id && (voiceJob != null || calling.value != null))
                return
            try {
                withContext(NonCancellable) { session.stopVoice() }
                return
            } catch (e: AgentsException.Http) {
                if (e.status != 429 && e.status < 500) return
                e.retryAfterSeconds?.let { wait = maxOf(wait, minOf(it.seconds, 30.seconds)) }
            } catch (_: AgentsException.Transport) {
                // Never reached the router: asked again once it may be back.
            } catch (_: AgentsException) {
                // Nobody signed in any more, or nothing else that asking again would change.
                return
            }
            delay(wait)
            wait = minOf(wait * 2, 30.seconds)
        }
    }

    /** Tells the list about a new conversation once it is used. */
    private fun markUsed(session: AgentSession) {
        // The session is open after all, so why it couldn't open no longer holds.
        failed.value = null
        unused = null
        // An incognito conversation never joins the list.
        if (openedFor != null || isAnnounced || incognito.value) return
        isAnnounced = true
        shown.value = session.id
    }

    /**
     * The conversation's state: it carries on the conversation's session, or starts one for a new
     * conversation. A tool that asks first asks on its card, as the person signed in here, and a
     * connector's call that waits for their account signs them in: Connect opens the sign-in page
     * in an Auth Tab, which comes back to this app with `status=connected` once the account is
     * connected.
     */
    private fun newState(): AgentSessionState {
        val sessionId = openedFor
        // Only true is sent: left out, the session is kept, as the router's default is.
        val keepsNothing = incognito.value.takeIf { it }
        // Only false is sent: left out, the agent's UI instructions stay in.
        val withoutUi = interactive.value.takeIf { !it }
        shownWithUi = interactive.value
        // The session a new conversation created, which starting again after it stopped carries
        // on rather than creating another.
        var created: String? = null
        val scope = screenScope
        val state =
            AgentSessionState.create(
                scope = scope,
                context = getApplication(),
                closeOnDispose = true,
                signIn = { url ->
                    signIn?.authenticate(Uri.parse(url))?.getQueryParameter("status") == "connected"
                },
            ) {
                val resumed = sessionToResume(sessionId, created, keepsNothing != null)
                resumed?.let { Assistant.agents.sessions.resume(it, tools) }
                    ?: Assistant.agents
                        .agent(Assistant.AGENT_NAME)
                        .sessions
                        .create(
                            SessionOptions(
                                tools = tools,
                                returnUrl = Assistant.RETURN_URL,
                                incognito = keepsNothing,
                                ui = withoutUi,
                            )
                        )
                        .also { created = it.id }
            }
        scope.launch {
            val session = state.session.filterNotNull().first()
            // An incognito session keeps nothing, so there is nothing to delete if it goes unused.
            if (sessionId == null && keepsNothing == null) unused = session.id
            // The first question to reach the channel tells the list about a new conversation: one
            // that could not be sent, such as while the backend is down, leaves it unused.
            state.messages.first { messages ->
                messages.any { it.role == MessageRole.User && !it.isPending }
            }
            // One left while its question was on its way is no longer on screen: leaving keeps it.
            if (states.value === state) markUsed(session)
        }
        return state
    }

    /**
     * Closes the conversation on screen, and deletes a new one's session if it was never used.
     * Closing tells the router the conversation is over.
     *
     * A new conversation's question still on its way is waited for first, with the screen's scope,
     * which is sending it, kept until then: cancelling it would cancel the send. The conversation
     * is kept once the question lands, and deleted if it fails.
     */
    private fun leave() {
        val abandoned = unused
        val state = states.value
        val scope = screenScope
        if (abandoned == null) {
            // Cancelling the screen's scope closes its session.
            scope.cancel()
            return
        }
        // Not the view model's scope: the question is waited for even as the activity goes.
        CoroutineScope(Dispatchers.Main.immediate).launch {
            // Still on its way after all that time: kept, as deleting it could lose it.
            val landed =
                withTimeoutOrNull(LANDING_WAIT) {
                    combine(state.messages, state.status, state.connection, ::questionLanded)
                        .filterNotNull()
                        .first()
                } ?: true
            scope.cancel()
            if (!landed) delete(abandoned)
        }
    }

    private fun delete(sessionId: String) {
        CoroutineScope(Dispatchers.IO).launch {
            withContext(NonCancellable) {
                try {
                    Assistant.sessions.delete(sessionId)
                } catch (_: AgentsException) {
                    // Left in the list, untitled, which the person can delete there.
                }
            }
        }
    }

    // Apart from the view model's scope, which goes with the activity before onCleared runs:
    // leave()
    // cancels it, once a question on its way has landed or failed.
    private fun newScreenScope(): CoroutineScope =
        CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private companion object {
        /** How long leaving waits for a new conversation's question to land or fail. */
        val LANDING_WAIT = 60.seconds
    }
}

/**
 * The session a conversation's state opens again: the one it was [listed] as, or the one it
 * [created], unless that is incognito. An incognito session has no channel to read the conversation
 * back from, so it is created again.
 */
internal fun sessionToResume(listed: String?, created: String?, isIncognito: Boolean): String? =
    listed ?: created?.takeUnless { isIncognito }

/** What went wrong, as the pill over the composer says it, and what it offers to do about it. */
data class Failure(val text: String, val remedy: Remedy) {
    enum class Remedy {
        /** A session that stopped is started again, carrying the conversation on. */
        TryAgain,

        /** An incognito session that stopped cannot be carried on: a new incognito chat can. */
        NewChat,

        /** Trying again would not change it, so it is only put away. */
        Dismiss,
    }
}

/**
 * The failure to show: the [setting] the backend would not take first, and then why the session
 * [stopped], which [isIncognito] decides the remedy for.
 */
internal fun failureOf(setting: String?, stopped: String?, isIncognito: Boolean): Failure? =
    when {
        setting != null -> Failure(setting, Failure.Remedy.Dismiss)
        stopped != null ->
            Failure(stopped, if (isIncognito) Failure.Remedy.NewChat else Failure.Remedy.TryAgain)
        else -> null
    }

/**
 * Whether the question asked in a new conversation reached its channel: true once it has, false
 * once it failed or when nothing is on its way, and null while it still is.
 */
internal fun questionLanded(
    messages: List<AIMessage>,
    status: ThinkingStatus,
    connection: SessionConnectionState,
): Boolean? {
    val asked = messages.filter { it.role == MessageRole.User }
    return when {
        asked.any { !it.isPending } -> true
        asked.none { it.isPending } -> false
        status is ThinkingStatus.Error || connection is SessionConnectionState.Failed -> false
        else -> null
    }
}
