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
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.ui.currentStreamAITokens

/**
 * Drop-in, edge-to-edge voice session screen backed by Stream's audio-reactive [VoiceGlow] /
 * [VoiceWave], synchronized two-line [VoiceCaptions], the tools the agent calls ([VoiceToolCalls]),
 * inline [VoiceToolApprovalCard], automatic `RECORD_AUDIO` permission handling, and circular
 * [VoiceControls].
 *
 * The top bar, indicator, captions, controls, tool calls, and tool approval prompt come from
 * [componentFactory], or [LocalVoiceComponentFactory] when it is `null`; override the
 * [VoiceComponentFactory] methods you want to replace. [visual], [indicatorColors], and
 * [listeningColors] reach the indicator through [VoiceIndicatorParams].
 *
 * [onOpenChat] opens the conversation while the call goes on. With it, the controls show Open chat,
 * with a dot while the agent has put something in the chat ([VoiceState.hasWaitingInChat]), and the
 * line "I've put something in the chat" shows above the controls. Tapping either calls
 * [VoiceState.chatOpened], then [onOpenChat]. Null shows neither.
 */
@Composable
public fun VoiceScreen(
    state: VoiceState,
    modifier: Modifier = Modifier,
    visual: VoiceVisual = VoiceVisual.Glow,
    autoStart: Boolean = false,
    componentFactory: VoiceComponentFactory? = null,
    contentWindowInsets: WindowInsets = WindowInsets.safeDrawing,
    containerColor: Color = MaterialTheme.colorScheme.background,
    indicatorColors: List<Color> = VoiceVisualizationDefaults.colors(),
    listeningColors: List<Color> = VoiceVisualizationDefaults.colors(),
    onOpenChat: (() -> Unit)? = null,
) {
    val readAudioLevel: () -> Float? = remember(state) { { state.audioLevel.value } }
    val context = LocalContext.current
    var permissionDenied by rememberSaveable { mutableStateOf(false) }
    var autoStarted by rememberSaveable { mutableStateOf(false) }

    val requestMicrophone =
        rememberLauncherForActivityResult(contract = ActivityResultContracts.RequestPermission()) {
            granted ->
            permissionDenied = !granted
            if (granted) state.start()
        }

    val startWithPermission: () -> Unit = {
        val granted =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
        if (granted) {
            permissionDenied = false
            state.start()
        } else {
            requestMicrophone.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    val currentStartWithPermission by rememberUpdatedState(startWithPermission)
    LaunchedEffect(state, autoStart) {
        if (autoStart && !autoStarted && !state.isActive.value) {
            autoStarted = true
            currentStartWithPermission()
        }
    }

    WithVoiceComponentFactory(componentFactory) {
        val factory = LocalVoiceComponentFactory.current
        Scaffold(
            modifier = modifier,
            containerColor = containerColor,
            contentWindowInsets = contentWindowInsets,
            topBar = {
                CompositionLocalProvider(LocalVoiceScreenInsets provides contentWindowInsets) {
                    factory.TopBar(VoiceTopBarParams(state = state))
                }
            },
            bottomBar = {
                factory.Controls(
                    VoiceControlsParams(
                        state = state,
                        onStart = startWithPermission,
                        onOpenChat = onOpenChat,
                    )
                )
            },
        ) { innerPadding ->
            Column(
                modifier = Modifier.fillMaxSize().padding(innerPadding).padding(horizontal = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // The glow area: the indicator, with what the call needs from the person under it,
                // centred in the room the captions leave. What the call needs is measured first and
                // scrolls when it is taller than the room; the indicator shrinks into what is left.
                Column(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 16.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier.weight(1f, fill = false),
                        contentAlignment = Alignment.Center,
                    ) {
                        VoiceIndicatorSlot(
                            state = state,
                            readAudioLevel = readAudioLevel,
                            factory = factory,
                            visual = visual,
                            colors = indicatorColors,
                            listeningColors = listeningColors,
                        )
                    }

                    Column(
                        modifier =
                            Modifier.fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .heightIn(max = VoiceScrollingSlotsMaxHeight),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (permissionDenied) {
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text =
                                    stringResource(
                                        R.string.stream_ai_voice_mic_permission_required
                                    ),
                                style = MaterialTheme.typography.bodySmall,
                                color = currentStreamAITokens().error,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }

                        VoiceFeedbackSlot(state = state, factory = factory)
                    }
                }

                VoiceCaptionsSlot(state = state, factory = factory)

                if (onOpenChat != null) {
                    VoiceWaitingSlot(state = state, factory = factory, onOpenChat = onOpenChat)
                }
            }
        }
    }
}

@Deprecated(message = "Kept for binary compatibility.", level = DeprecationLevel.HIDDEN)
@Composable
public fun VoiceScreen(
    state: VoiceState,
    modifier: Modifier = Modifier,
    visual: VoiceVisual = VoiceVisual.Glow,
    autoStart: Boolean = false,
    componentFactory: VoiceComponentFactory? = null,
    contentWindowInsets: WindowInsets = WindowInsets.safeDrawing,
    containerColor: Color = MaterialTheme.colorScheme.background,
    indicatorColors: List<Color> = VoiceVisualizationDefaults.colors(),
    listeningColors: List<Color> = VoiceVisualizationDefaults.colors(),
) {
    VoiceScreen(
        state = state,
        modifier = modifier,
        visual = visual,
        autoStart = autoStart,
        componentFactory = componentFactory,
        contentWindowInsets = contentWindowInsets,
        containerColor = containerColor,
        indicatorColors = indicatorColors,
        listeningColors = listeningColors,
        onOpenChat = null,
    )
}

/**
 * Provides [factory] as [LocalVoiceComponentFactory] to [content], or the current one when it is
 * `null`.
 */
@Composable
internal fun WithVoiceComponentFactory(
    factory: VoiceComponentFactory?,
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalVoiceComponentFactory provides (factory ?: LocalVoiceComponentFactory.current),
        content = content,
    )
}

@Composable
private fun VoiceIndicatorSlot(
    state: VoiceState,
    readAudioLevel: () -> Float?,
    factory: VoiceComponentFactory,
    visual: VoiceVisual,
    colors: List<Color>,
    listeningColors: List<Color>,
) {
    val phase by state.phase.collectAsStateWithLifecycle()
    factory.Indicator(
        VoiceIndicatorParams(
            phase = phase,
            audioLevel = readAudioLevel,
            visual = visual,
            colors = colors,
            listeningColors = listeningColors,
        )
    )
}

@Composable
internal fun VoiceFeedbackSlot(state: VoiceState, factory: VoiceComponentFactory) {
    val error by state.error.collectAsStateWithLifecycle()
    val toolCalls by state.toolCalls.collectAsStateWithLifecycle()
    val pendingApproval by state.pendingApproval.collectAsStateWithLifecycle()

    error?.let { trouble ->
        Spacer(Modifier.height(12.dp))
        Text(
            text = trouble.message(),
            style = MaterialTheme.typography.bodySmall,
            color = currentStreamAITokens().error,
            textAlign = TextAlign.Center,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }

    if (toolCalls.isNotEmpty()) {
        Spacer(Modifier.height(16.dp))
        factory.ToolCalls(
            VoiceToolCallsParams(toolCalls = toolCalls, modifier = Modifier.fillMaxWidth())
        )
    }

    pendingApproval?.let { approval ->
        Spacer(Modifier.height(24.dp))
        factory.ToolApproval(
            VoiceToolApprovalParams(
                approval = approval,
                onDecide = { allowed -> state.decideTool(approval.id, allowed) },
                modifier = Modifier.fillMaxWidth(),
            )
        )
    }
}

/**
 * The waiting line under the captions, while the agent has put something in the chat. It grows in
 * and out, so the glow above it glides rather than jumps.
 */
@Composable
private fun VoiceWaitingSlot(
    state: VoiceState,
    factory: VoiceComponentFactory,
    onOpenChat: () -> Unit,
) {
    val hasWaitingInChat by state.hasWaitingInChat.collectAsStateWithLifecycle()
    val animationsEnabled = rememberAnimationsEnabled()
    AnimatedVisibility(
        visible = hasWaitingInChat,
        enter = if (animationsEnabled) expandVertically() + fadeIn() else EnterTransition.None,
        exit = if (animationsEnabled) shrinkVertically() + fadeOut() else ExitTransition.None,
        label = "voice-waiting-line",
    ) {
        Column {
            Spacer(Modifier.height(8.dp))
            factory.WaitingCaption(
                VoiceWaitingCaptionParams(
                    onClick = {
                        state.chatOpened()
                        onOpenChat()
                    }
                )
            )
        }
    }
}

@Composable
private fun VoiceCaptionsSlot(state: VoiceState, factory: VoiceComponentFactory) {
    val caption by state.caption.collectAsStateWithLifecycle()
    val phase by state.phase.collectAsStateWithLifecycle()
    val isMuted by state.isMuted.collectAsStateWithLifecycle()
    factory.Captions(VoiceCaptionsParams(caption = caption, phase = phase, isMuted = isMuted))
}

/**
 * Inline approval card for a tool call raised during a voice call, with what the call will send
 * ([VoiceToolApproval.arguments]) under "What it sends".
 */
@Composable
public fun VoiceToolApprovalCard(
    approval: VoiceToolApproval,
    onDecide: (allowed: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    DefaultVoiceToolApprovalCard(approval = approval, onDecide = onDecide, modifier = modifier)
}

/**
 * Audio-reactive voice visualization backed by Stream's [VoiceGlow] and [VoiceWave], paired with a
 * smooth animated status label. Without the label ([showStatusLabel] false) the visual still
 * reports the status ("Listening", "Speaking"…) to TalkBack as a polite live region, without
 * showing it.
 */
@Composable
public fun VoiceIndicator(
    phase: CallConnectionState,
    audioLevel: () -> Float?,
    modifier: Modifier = Modifier,
    visual: VoiceVisual = VoiceVisual.Glow,
    colors: List<Color> = VoiceVisualizationDefaults.colors(),
    listeningColors: List<Color> = VoiceVisualizationDefaults.colors(),
    showStatusLabel: Boolean = true,
) {
    val activeColors = if (phase == CallConnectionState.Listening) listeningColors else colors
    val announces = LocalVoiceIndicatorAnnounces.current
    val hiddenStatus = if (showStatusLabel || !announces(phase)) "" else phase.statusLabel()
    val visualModifier =
        Modifier.widthIn(max = 300.dp)
            .fillMaxWidth()
            .aspectRatio(1f)
            .then(
                if (hiddenStatus.isEmpty()) {
                    Modifier
                } else {
                    Modifier.semantics {
                        contentDescription = hiddenStatus
                        liveRegion = LiveRegionMode.Polite
                    }
                }
            )

    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        when (visual) {
            VoiceVisual.Glow ->
                VoiceGlow(
                    phase = phase,
                    audioLevel = audioLevel,
                    modifier = visualModifier,
                    colors = activeColors,
                )
            VoiceVisual.Wave ->
                VoiceWave(
                    phase = phase,
                    audioLevel = audioLevel,
                    modifier = visualModifier,
                    colors = activeColors,
                )
        }

        if (showStatusLabel) {
            val animationsEnabled = rememberAnimationsEnabled()
            AnimatedContent(
                targetState = phase.statusLabel(),
                transitionSpec = {
                    if (animationsEnabled) {
                        fadeIn(tween(200)) togetherWith fadeOut(tween(200))
                    } else {
                        EnterTransition.None togetherWith ExitTransition.None
                    }
                },
                label = "voice-phase-status",
            ) { label ->
                Text(
                    text = label.ifEmpty { " " },
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
        }
    }
}

/**
 * The phases [VoiceIndicator] reports to TalkBack while its label is hidden: all of them, but where
 * something else on the screen already announces a phase, so it is not read twice.
 */
internal val LocalVoiceIndicatorAnnounces =
    staticCompositionLocalOf<(CallConnectionState) -> Boolean> { { true } }

/**
 * Round call controls: "Talk" while there is no call; then mute, Open chat when [onOpenChat] is
 * set, and hang up. Open chat is disabled until the call is joined and shows a dot while the agent
 * has put something in the chat ([VoiceState.hasWaitingInChat]); tapping it calls
 * [VoiceState.chatOpened], then [onOpenChat].
 */
@Composable
public fun VoiceControls(
    state: VoiceState,
    onStart: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleMute: () -> Unit = state::toggleMute,
    onHangUp: () -> Unit = state::hangUp,
    onOpenChat: (() -> Unit)? = null,
) {
    DefaultVoiceControls(
        state = state,
        onStart = onStart,
        modifier = modifier,
        onToggleMute = onToggleMute,
        onHangUp = onHangUp,
        onOpenChat = onOpenChat,
    )
}

@Deprecated(message = "Kept for binary compatibility.", level = DeprecationLevel.HIDDEN)
@Composable
public fun VoiceControls(
    state: VoiceState,
    onStart: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleMute: () -> Unit = state::toggleMute,
    onHangUp: () -> Unit = state::hangUp,
) {
    VoiceControls(
        state = state,
        onStart = onStart,
        modifier = modifier,
        onToggleMute = onToggleMute,
        onHangUp = onHangUp,
        onOpenChat = null,
    )
}

// A lazy list in a slot under the indicator needs a finite height to measure; this is taller than
// any screen, so what is there still scrolls.
private val VoiceScrollingSlotsMaxHeight = 2000.dp
