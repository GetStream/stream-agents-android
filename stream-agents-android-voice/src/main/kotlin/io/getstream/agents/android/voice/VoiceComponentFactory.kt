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

package io.getstream.agents.android.voice

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.Stable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Parameters passed to [VoiceComponentFactory.TopBar]. */
@Stable public data class VoiceTopBarParams(public val state: VoiceState)

/** Parameters passed to [VoiceComponentFactory.Indicator]. */
@Immutable
public data class VoiceIndicatorParams(
    public val phase: CallConnectionState,
    public val audioLevel: () -> Float?,
    public val visual: VoiceVisual,
    public val colors: List<Color>,
    public val listeningColors: List<Color>,
    public val modifier: Modifier = Modifier,
)

/**
 * Parameters passed to [VoiceComponentFactory.Captions]. [phase] and [isMuted] give the line shown
 * while nothing is said: "You're muted", "Connecting…" or "Thinking…".
 */
@Immutable
public data class VoiceCaptionsParams(
    public val caption: VoiceCaption?,
    public val modifier: Modifier = Modifier,
    public val phase: CallConnectionState = CallConnectionState.Idle,
    public val isMuted: Boolean = false,
) {
    @Deprecated(message = "Kept for binary compatibility.", level = DeprecationLevel.HIDDEN)
    public constructor(
        caption: VoiceCaption?,
        modifier: Modifier = Modifier,
    ) : this(
        caption = caption,
        modifier = modifier,
        phase = CallConnectionState.Idle,
        isMuted = false,
    )

    @Deprecated(message = "Kept for binary compatibility.", level = DeprecationLevel.HIDDEN)
    public fun copy(
        caption: VoiceCaption? = this.caption,
        modifier: Modifier = this.modifier,
    ): VoiceCaptionsParams =
        VoiceCaptionsParams(
            caption = caption,
            modifier = modifier,
            phase = phase,
            isMuted = isMuted,
        )
}

/**
 * Parameters passed to [VoiceComponentFactory.Controls]. [onOpenChat] opens the conversation while
 * the call goes on; null shows no Open chat button.
 */
@Stable
public data class VoiceControlsParams(
    public val state: VoiceState,
    public val onStart: () -> Unit,
    public val modifier: Modifier = Modifier,
    public val onOpenChat: (() -> Unit)? = null,
) {
    @Deprecated(message = "Kept for binary compatibility.", level = DeprecationLevel.HIDDEN)
    public constructor(
        state: VoiceState,
        onStart: () -> Unit,
        modifier: Modifier = Modifier,
    ) : this(state = state, onStart = onStart, modifier = modifier, onOpenChat = null)

    @Deprecated(message = "Kept for binary compatibility.", level = DeprecationLevel.HIDDEN)
    public fun copy(
        state: VoiceState = this.state,
        onStart: () -> Unit = this.onStart,
        modifier: Modifier = this.modifier,
    ): VoiceControlsParams =
        VoiceControlsParams(
            state = state,
            onStart = onStart,
            modifier = modifier,
            onOpenChat = onOpenChat,
        )
}

/** Parameters passed to [VoiceComponentFactory.WaitingCaption]. [onClick] opens the chat. */
@Immutable
public data class VoiceWaitingCaptionParams(
    public val onClick: () -> Unit,
    public val modifier: Modifier = Modifier,
)

/** Parameters passed to [VoiceComponentFactory.ToolCalls]. */
@Immutable
public data class VoiceToolCallsParams(
    public val toolCalls: List<VoiceToolCall>,
    public val modifier: Modifier = Modifier,
)

/** Parameters passed to [VoiceComponentFactory.ToolApproval]. */
@Immutable
public data class VoiceToolApprovalParams(
    public val approval: VoiceToolApproval,
    public val onDecide: (allowed: Boolean) -> Unit,
    public val modifier: Modifier = Modifier,
)

/**
 * Factory for the pieces of [VoiceScreen]: the top bar, the audio-reactive indicator, the captions,
 * the line saying something waits in the chat, the call controls, the tools the agent calls, and
 * the tool approval prompt.
 *
 * Every method has a default; override only the ones you want to replace, and provide the factory
 * with `VoiceScreen(componentFactory = ...)` or [LocalVoiceComponentFactory].
 */
@Stable
public interface VoiceComponentFactory {
    /**
     * The screen's top bar: [VoiceTopBar] by default, padded for the top and sides of the screen's
     * `contentWindowInsets`.
     */
    @Composable
    public fun TopBar(params: VoiceTopBarParams) {
        val screenInsets = LocalVoiceScreenInsets.current ?: WindowInsets.safeDrawing
        VoiceTopBar(state = params.state, windowInsets = screenInsets.only(VoiceTopBarInsetSides))
    }

    /**
     * The audio-reactive indicator in the middle of the screen: [VoiceIndicator] at up to 201 dp,
     * without its visible status label, since the captions say what the call is doing. TalkBack
     * still hears the status as a polite live region, but for Connecting and Thinking (and while
     * the agent works), which the default [Captions] announce.
     */
    @Composable
    public fun Indicator(params: VoiceIndicatorParams) {
        CompositionLocalProvider(LocalVoiceIndicatorAnnounces provides AnnouncesUncaptioned) {
            VoiceIndicator(
                phase = params.phase,
                audioLevel = params.audioLevel,
                modifier = params.modifier.widthIn(max = 201.dp),
                visual = params.visual,
                colors = params.colors,
                listeningColors = params.listeningColors,
                showStatusLabel = false,
            )
        }
    }

    /** The live captions at the bottom of the content, or the call's state while none show. */
    @Composable
    public fun Captions(params: VoiceCaptionsParams) {
        VoiceCaptions(
            caption = params.caption,
            modifier = params.modifier,
            phase = params.phase,
            isMuted = params.isMuted,
        )
    }

    /**
     * The call controls in the bottom bar, with Open chat when [VoiceControlsParams.onOpenChat] is
     * set.
     */
    @Composable
    public fun Controls(params: VoiceControlsParams) {
        VoiceControls(
            state = params.state,
            onStart = params.onStart,
            modifier = params.modifier,
            onOpenChat = params.onOpenChat,
        )
    }

    /**
     * The tappable "I've put something in the chat" line above the controls, shown while the agent
     * has put something in the chat and the screen has a way to it.
     */
    @Composable
    public fun WaitingCaption(params: VoiceWaitingCaptionParams) {
        VoiceWaitingCaption(onClick = params.onClick, modifier = params.modifier)
    }

    /**
     * The tools the agent calls for its latest answer on the call, as the chat's rows show them.
     * Shown only while there is one.
     */
    @Composable
    public fun ToolCalls(params: VoiceToolCallsParams) {
        VoiceToolCalls(toolCalls = params.toolCalls, modifier = params.modifier)
    }

    /** The prompt to allow or decline a tool call the agent raised during the call. */
    @Composable
    public fun ToolApproval(params: VoiceToolApprovalParams) {
        VoiceToolApprovalCard(
            approval = params.approval,
            onDecide = params.onDecide,
            modifier = params.modifier,
        )
    }

    public companion object {
        public val Default: VoiceComponentFactory = object : VoiceComponentFactory {}
    }
}

/** Provides the active [VoiceComponentFactory] down the composition tree. */
public val LocalVoiceComponentFactory: ProvidableCompositionLocal<VoiceComponentFactory> =
    staticCompositionLocalOf {
        VoiceComponentFactory.Default
    }

/** The phases the default [VoiceCaptions] don't announce. */
private val AnnouncesUncaptioned: (CallConnectionState) -> Boolean = { !it.isCaptioned }
