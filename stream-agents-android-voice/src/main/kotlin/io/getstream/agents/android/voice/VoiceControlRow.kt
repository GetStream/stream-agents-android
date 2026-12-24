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

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.ui.currentStreamAITokens

/** The default [VoiceControls]. */
@Composable
internal fun DefaultVoiceControls(
    state: VoiceState,
    onStart: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleMute: () -> Unit = state::toggleMute,
    onHangUp: () -> Unit = state::hangUp,
    onOpenChat: (() -> Unit)? = null,
) {
    val isActive by state.isActive.collectAsStateWithLifecycle()
    val isCallJoined by state.isCallJoined.collectAsStateWithLifecycle()
    val isMuted by state.isMuted.collectAsStateWithLifecycle()
    val hasWaitingInChat by state.hasWaitingInChat.collectAsStateWithLifecycle()
    val tokens = currentStreamAITokens()

    Row(
        modifier = modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!isActive) {
            Button(
                onClick = onStart,
                modifier = Modifier.height(48.dp),
                shape = CircleShape,
                colors =
                    ButtonDefaults.buttonColors(
                        containerColor = tokens.accent,
                        contentColor = tokens.textOnAccent,
                    ),
            ) {
                Icon(
                    painter = painterResource(R.drawable.stream_agents_ic_voice_fill),
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Spacer(Modifier.size(8.dp))
                Text(
                    text = stringResource(R.string.stream_ai_voice_talk),
                    style =
                        MaterialTheme.typography.labelLarge.copy(
                            fontSize = 16.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                        ),
                )
            }
        } else {
            VoiceControlButton(
                icon =
                    if (isMuted) R.drawable.stream_agents_ic_voice_off_fill
                    else R.drawable.stream_agents_ic_voice_fill,
                contentDescription =
                    stringResource(
                        if (isMuted) R.string.stream_ai_voice_unmute
                        else R.string.stream_ai_voice_mute
                    ),
                onClick = onToggleMute,
                enabled = isCallJoined,
                containerColor =
                    if (isMuted) tokens.inverseBackground else tokens.buttonSecondaryBackground,
                contentColor = if (isMuted) tokens.inverseText else tokens.textPrimary,
            )
            if (onOpenChat != null) {
                val waitingText = stringResource(R.string.stream_ai_voice_waiting_in_chat)
                Box {
                    VoiceControlButton(
                        icon = R.drawable.stream_agents_ic_message_bubble_fill,
                        contentDescription = stringResource(R.string.stream_ai_voice_open_chat),
                        onClick = {
                            state.chatOpened()
                            onOpenChat()
                        },
                        enabled = isCallJoined,
                        containerColor = tokens.buttonSecondaryBackground,
                        contentColor = tokens.textPrimary,
                        modifier =
                            Modifier.semantics {
                                if (hasWaitingInChat) stateDescription = waitingText
                            },
                    )
                    if (hasWaitingInChat) {
                        // A plain dot: the accent inside a ring of the screen's background.
                        Box(
                            Modifier.align(Alignment.TopEnd)
                                .offset(x = DOT_OVERHANG, y = -DOT_OVERHANG)
                                .size(DOT_SIZE + DOT_RING * 2)
                                .background(tokens.backgroundApp, CircleShape)
                                .padding(DOT_RING)
                                .background(tokens.accent, CircleShape)
                        )
                    }
                }
            }
            VoiceControlButton(
                icon = R.drawable.stream_agents_ic_phone_down_fill,
                contentDescription = stringResource(R.string.stream_ai_voice_hang_up),
                onClick = onHangUp,
                enabled = true,
                containerColor = tokens.buttonDestructive,
                contentColor = tokens.textOnDestructive,
            )
        }
    }
}

/** A 64 dp round control with a 32 dp icon; disabled, it takes the disabled tokens. */
@Composable
private fun VoiceControlButton(
    @DrawableRes icon: Int,
    contentDescription: String,
    onClick: () -> Unit,
    enabled: Boolean,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
) {
    val tokens = currentStreamAITokens()
    FilledIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.size(CONTROL_SIZE),
        shape = CircleShape,
        colors =
            IconButtonDefaults.filledIconButtonColors(
                containerColor = containerColor,
                contentColor = contentColor,
                disabledContainerColor = tokens.disabledBackground,
                disabledContentColor = tokens.textDisabled,
            ),
    ) {
        Icon(
            painter = painterResource(icon),
            contentDescription = contentDescription,
            modifier = Modifier.size(CONTROL_ICON_SIZE),
        )
    }
}

private val CONTROL_SIZE = 64.dp
private val CONTROL_ICON_SIZE = 32.dp
private val DOT_SIZE = 12.dp
private val DOT_RING = 2.dp
private val DOT_OVERHANG = 2.dp
