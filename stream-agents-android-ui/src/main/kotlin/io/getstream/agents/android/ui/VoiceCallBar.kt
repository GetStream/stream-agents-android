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

@file:Suppress("MagicNumber")
@file:OptIn(InternalAgentsApi::class)

package io.getstream.agents.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.getstream.agents.android.core.ActiveVoiceCall
import io.getstream.agents.android.core.InternalAgentsApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The bar [AgentSessionScreen] shows under its top bar while this device is on a [call]: a glow,
 * "In voice call" over the time since the call connected, and buttons to mute and to hang up. While
 * muted, the time reads "Muted · 00:42" and the glow dims. A tap anywhere else on the bar calls
 * [onClick], to go back to the call screen.
 *
 * Mute and hang up go through [call]. Hanging up leaves the call; the conversation goes on in
 * writing.
 */
@Composable
public fun VoiceCallBar(call: ActiveVoiceCall, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val tokens = streamAITokens()
    val muted by call.isMuted.collectAsStateWithLifecycle()
    val returnLabel = stringResource(R.string.stream_ai_call_bar_return)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = tokens.surfaceSubtle,
        contentColor = tokens.textPrimary,
    ) {
        Row(
            modifier =
                Modifier.clickable(
                        onClickLabel = returnLabel,
                        role = Role.Button,
                        onClick = onClick,
                    )
                    .heightIn(min = 56.dp)
                    .padding(start = 12.dp, end = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CallBarGlow(color = tokens.accent, muted = muted)
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.stream_ai_call_bar_title),
                    style = StreamAIType.caption.copy(fontWeight = FontWeight.SemiBold),
                    color = tokens.textPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                CallBarStatus(connectedAt = call.connectedAt, muted = muted)
            }
            Row(modifier = Modifier.padding(vertical = 4.dp)) {
                if (muted) {
                    CallBarButton(
                        onClick = { call.setMuted(false) },
                        icon = ImageVector.vectorResource(R.drawable.stream_ai_ic_voice_off_fill),
                        contentDescription = stringResource(R.string.stream_ai_call_bar_unmute),
                        containerColor = tokens.inverseBackground,
                        contentColor = tokens.inverseText,
                    )
                } else {
                    CallBarButton(
                        onClick = { call.setMuted(true) },
                        icon = ImageVector.vectorResource(R.drawable.stream_ai_ic_voice_fill),
                        contentDescription = stringResource(R.string.stream_ai_call_bar_mute),
                        containerColor = tokens.buttonSecondaryBackground,
                        contentColor = tokens.textPrimary,
                    )
                }
                CallBarButton(
                    onClick = call::hangUp,
                    icon = ImageVector.vectorResource(R.drawable.stream_ai_ic_phone_down_fill),
                    contentDescription = stringResource(R.string.stream_ai_call_bar_hang_up),
                    containerColor = tokens.buttonDestructive,
                    contentColor = tokens.textOnDestructive,
                )
            }
        }
    }
}

/**
 * The time since [connectedAt], or "Muted · " and the time while [muted]. It ticks each second on
 * its own, so the rest of the bar doesn't redraw with it.
 */
@Composable
private fun CallBarStatus(connectedAt: Long, muted: Boolean) {
    val duration by rememberCallDuration(connectedAt)
    val time = formatCallDuration(duration)
    Text(
        text = if (muted) stringResource(R.string.stream_ai_call_bar_muted_timer, time) else time,
        style = StreamAIType.metadata,
        color = streamAITokens().textSecondary,
        maxLines = 1,
    )
}

/**
 * A still glow in [color], dimmed while [muted]. It shows that a call is on; it doesn't follow the
 * voice.
 */
@Composable
private fun CallBarGlow(color: Color, muted: Boolean) {
    val strength = if (muted) 0.45f else 1f
    Box(
        modifier =
            Modifier.size(40.dp).drawBehind {
                val radius = size.minDimension / 2f
                drawCircle(
                    brush =
                        Brush.radialGradient(
                            0f to color.copy(alpha = 0.9f * strength),
                            0.55f to color.copy(alpha = 0.45f * strength),
                            1f to color.copy(alpha = 0f),
                            center = center,
                            radius = radius,
                        ),
                    radius = radius,
                )
            }
    )
}

/** A 40 dp circle holding one 20 dp icon, in a 48 dp touch target. */
@Composable
private fun CallBarButton(
    onClick: () -> Unit,
    icon: ImageVector,
    contentDescription: String,
    containerColor: Color,
    contentColor: Color,
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = Color.Transparent,
        contentColor = contentColor,
        modifier = Modifier.size(48.dp),
    ) {
        Box(contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier.size(40.dp).clip(CircleShape).background(containerColor),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = contentDescription,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

/** This device's call on [state]'s session, following the session as it changes. */
@Composable
internal fun rememberActiveCall(state: AgentSessionState): State<ActiveVoiceCall?> {
    val session by state.session.collectAsStateWithLifecycle()
    return (session?.activeCall ?: NoCall).collectAsStateWithLifecycle()
}

/** What [rememberActiveCall] follows while there is no session. */
private val NoCall: StateFlow<ActiveVoiceCall?> =
    MutableStateFlow<ActiveVoiceCall?>(null).asStateFlow()

/**
 * The screen's [topBar] with [callBar] under it. With an empty top bar the call bar steps below the
 * top [insets] itself, as the content would. With neither, it takes no room, so the screen's
 * content keeps its own top inset.
 */
@Composable
internal fun TopBarWithCallBar(
    insets: WindowInsets,
    topBar: @Composable () -> Unit,
    callBar: (@Composable () -> Unit)?,
) {
    Layout(
        content = {
            Box { topBar() }
            if (callBar != null) Box { callBar() }
        }
    ) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val top = measurables[0].measure(loose)
        val bar = measurables.getOrNull(1)?.measure(loose)
        if (bar == null) {
            layout(top.width, top.height) { top.placeRelative(0, 0) }
        } else {
            val barTop = if (top.height == 0) insets.getTop(this) else top.height
            layout(maxOf(top.width, bar.width), barTop + bar.height) {
                top.placeRelative(0, 0)
                bar.placeRelative(0, barTop)
            }
        }
    }
}
