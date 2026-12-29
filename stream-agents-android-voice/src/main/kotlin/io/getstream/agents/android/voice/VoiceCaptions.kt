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

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.Turn
import io.getstream.agents.android.ui.currentStreamAITokens
import kotlin.math.min

/** Live caption line synchronized to the voice call. */
@Immutable
public data class VoiceCaption(
    public val text: String,
    public val isUser: Boolean,
    public val isVisible: Boolean = true,
)

/**
 * Reveals agent speech at the pace of its audio rather than dumping the entire written turn before
 * it is spoken, and fades captions out cleanly after talking stops.
 */
internal class VoiceCaptionTracker {
    private var lastCaption: VoiceCaption? = null
    private var turnId: String? = null
    private var spokenMillis = 0L
    private var lastAudible = Long.MIN_VALUE / 2
    private var lastChange = Long.MIN_VALUE / 2

    fun update(
        turn: Turn?,
        agentIsAudible: Boolean,
        agentIsAnswering: Boolean,
        now: Long,
        elapsed: Long,
    ): VoiceCaption? {
        val next =
            when {
                turn == null -> null
                turn.isAgent -> {
                    if (turn.id != turnId) {
                        turnId = turn.id
                        spokenMillis = 0L
                    }
                    if (agentIsAudible) {
                        spokenMillis += elapsed
                        lastAudible = now
                    }
                    val isOver =
                        spokenMillis > 0 && !agentIsAnswering && now - lastAudible > FINISHED_MILLIS
                    val count =
                        if (isOver) {
                            turn.text.length
                        } else {
                            min(turn.text.length, (spokenMillis * PACE / 1000).toInt())
                        }
                    said(turn.text, count)
                        .takeIf { it.isNotEmpty() }
                        ?.let { VoiceCaption(text = it, isUser = false, isVisible = true) }
                }
                else ->
                    said(turn.text, turn.text.length)
                        .takeIf { it.isNotEmpty() }
                        ?.let { VoiceCaption(text = it, isUser = true, isVisible = true) }
            }

        if (
            next != null && (next.text != lastCaption?.text || next.isUser != lastCaption?.isUser)
        ) {
            lastCaption = next
            lastChange = now
        }
        val visible = lastCaption != null && (agentIsAudible || now - lastChange < LINGER_MILLIS)
        return lastCaption?.copy(isVisible = visible)
    }

    internal companion object {
        private const val PACE = 15
        private const val LINGER_MILLIS = 2_500L
        private const val FINISHED_MILLIS = 1_500L

        fun said(text: String, count: Int): String {
            var said = text.take(count)
            if (count < text.length) {
                val space = said.indexOfLast { it.isWhitespace() }
                said = if (space >= 0) said.substring(0, space) else ""
            }
            return said.trim()
        }
    }
}

/**
 * The phases [VoiceCaptions] show a line for while nothing is said, "Connecting…" and "Thinking…",
 * and so announce in their live region.
 */
internal val CallConnectionState.isCaptioned: Boolean
    get() =
        this == CallConnectionState.Connecting ||
            this == CallConnectionState.Thinking ||
            this is CallConnectionState.Working

/**
 * The captions band at the bottom of [VoiceScreen]: the words being said, the person's and the
 * agent's alike, two lines at a time. While nothing is said it shows the call's state from [phase]
 * and [isMuted]: "You're muted", else "Connecting…", else "Thinking…" (also while the agent works);
 * otherwise nothing. It keeps the height of two lines, so the indicator above it never jumps as
 * captions appear and fade.
 */
@Composable
public fun VoiceCaptions(
    caption: VoiceCaption?,
    modifier: Modifier = Modifier,
    phase: CallConnectionState = CallConnectionState.Idle,
    isMuted: Boolean = false,
) {
    val tokens = currentStreamAITokens()
    val stateLine =
        when {
            !phase.isActive -> null
            isMuted -> stringResource(R.string.stream_ai_voice_muted_caption)
            phase == CallConnectionState.Connecting ->
                stringResource(R.string.stream_ai_voice_connecting_caption)
            phase == CallConnectionState.Thinking || phase is CallConnectionState.Working ->
                stringResource(R.string.stream_ai_voice_thinking_caption)
            else -> null
        }
    val spoken = caption?.takeIf { it.isVisible && it.text.isNotBlank() }
    // Spoken words win; a state line shows while none are; else what was shown last fades out.
    val showsState = spoken == null && stateLine != null
    val targetAlpha = if (spoken != null || showsState) 1f else 0f
    val shown = remember { ShownCaption() }
    if (targetAlpha == 1f) {
        shown.text = spoken?.text ?: stateLine
        shown.isSecondary = showsState && isMuted
    }
    val text = shown.text

    val animationsEnabled = rememberAnimationsEnabled()
    val alpha =
        if (animationsEnabled) {
            val animated by
                animateFloatAsState(
                    targetValue = targetAlpha,
                    animationSpec = tween(350),
                    label = "voice-caption-alpha",
                )
            animated
        } else {
            targetAlpha
        }
    val style =
        MaterialTheme.typography.bodyLarge.copy(
            fontSize = 16.sp,
            lineHeight = 20.sp,
            fontWeight = FontWeight.Normal,
            fontStyle = FontStyle.Normal,
            color = if (shown.isSecondary) tokens.textSecondary else tokens.textPrimary,
            textAlign = TextAlign.Center,
        )
    val measurer = rememberTextMeasurer()
    // Two lines laid out as the band lays them out, so at the person's font size and with each
    // line rounded up to whole pixels as the text's own layout does, plus the band's padding.
    val density = LocalDensity.current
    val reserved =
        remember(measurer, style, density) {
            with(density) {
                val twoLines = measurer.measure(TWO_LINES, style).size.height
                (twoLines + BAND_PADDING_Y.roundToPx() * 2).toDp()
            }
        }

    BoxWithConstraints(
        modifier = modifier.fillMaxWidth().height(reserved),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val width =
            constraints.maxWidth - with(LocalDensity.current) { BAND_PADDING.roundToPx() * 2 }
        val page =
            remember(text, style, width) {
                text?.let {
                    lastTwoLines(
                        measurer.measure(
                            it,
                            style,
                            constraints = Constraints(maxWidth = width.coerceAtLeast(0)),
                        ),
                        it,
                    )
                }
            }
        if (!page.isNullOrEmpty()) {
            Text(
                text = page,
                style = style,
                maxLines = 2,
                modifier =
                    Modifier.fillMaxWidth()
                        .alpha(alpha)
                        .background(tokens.surfaceSubtle, LocalVoiceShapes.current.captionBand)
                        .padding(horizontal = BAND_PADDING, vertical = BAND_PADDING_Y)
                        .then(
                            // What fades out was already heard; TalkBack doesn't read it again.
                            if (targetAlpha == 1f) {
                                Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                            } else {
                                Modifier.clearAndSetSemantics {}
                            }
                        ),
            )
        }
    }
}

@Deprecated(message = "Kept for binary compatibility.", level = DeprecationLevel.HIDDEN)
@Composable
public fun VoiceCaptions(caption: VoiceCaption?, modifier: Modifier = Modifier) {
    VoiceCaptions(
        caption = caption,
        modifier = modifier,
        phase = CallConnectionState.Idle,
        isMuted = false,
    )
}

private fun lastTwoLines(layout: TextLayoutResult, text: String): String {
    val first = (layout.lineCount - 1) / 2 * 2
    return text.substring(layout.getLineStart(first)).trim()
}

/** The last text the band showed, kept so it can fade out after its line ends. */
private class ShownCaption {
    var text: String? = null
    var isSecondary: Boolean = false
}

private val BAND_PADDING = 16.dp
private val BAND_PADDING_Y = 12.dp
private const val TWO_LINES = "A\nA"
