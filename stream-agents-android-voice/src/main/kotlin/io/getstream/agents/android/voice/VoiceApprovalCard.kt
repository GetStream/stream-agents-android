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

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.isLongToolArguments
import io.getstream.agents.android.core.toolArgumentsText
import io.getstream.agents.android.ui.StreamAITokens
import io.getstream.agents.android.ui.currentStreamAITokens

/**
 * The default [VoiceToolApprovalCard]: a raised hand and the request on one line, what it is for,
 * what the call sends, and "Don't Allow" and "Allow" side by side. The agent's own button labels
 * win over those.
 */
@Composable
internal fun DefaultVoiceToolApprovalCard(
    approval: VoiceToolApproval,
    onDecide: (allowed: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = currentStreamAITokens()
    val shape = LocalVoiceShapes.current.approvalCard

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .clip(shape)
                .background(tokens.backgroundElevation1)
                .border(1.dp, tokens.borderSubtleSolid, shape)
                .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painter = painterResource(R.drawable.stream_agents_ic_raise_hand_fill),
                contentDescription = null,
                tint = tokens.accent,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text =
                    approval.title.ifBlank {
                        stringResource(R.string.stream_ai_voice_tool_approve_title)
                    },
                style = voiceBodyStyle(FontWeight.SemiBold),
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (approval.isSending) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = tokens.accent,
                )
            }
        }

        val reason = approval.reason?.takeIf { it.isNotBlank() }
        if (approval.message.isNotBlank() || reason != null) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (approval.message.isNotBlank()) {
                    Text(
                        text = approval.message,
                        style = voiceBodyStyle(FontWeight.Normal),
                        color = tokens.textSecondary,
                    )
                }
                if (reason != null) {
                    Text(
                        text = reason,
                        style = voiceCaptionStyle(),
                        color = tokens.textSecondary,
                    )
                }
            }
        }

        val arguments = remember(approval.arguments) { toolArgumentsText(approval.arguments) }
        if (arguments != null) {
            VoiceToolArguments(text = arguments, tokens = tokens)
        }

        if (approval.failed) {
            Text(
                text = stringResource(R.string.stream_ai_voice_tool_approval_failed),
                style = voiceCaptionStyle(),
                color = tokens.error,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            VoiceOutlinePillButton(
                text =
                    approval.declineTitle.ifBlank {
                        stringResource(R.string.stream_ai_voice_tool_action_dont_allow)
                    },
                onClick = { onDecide(false) },
                enabled = !approval.isSending,
                height = VoiceApprovalButtonHeight,
                contentPadding = VoiceApprovalButtonPadding,
                modifier = Modifier.weight(1f),
            )
            VoicePrimaryPillButton(
                text =
                    approval.allowTitle.ifBlank {
                        stringResource(R.string.stream_ai_voice_tool_action_allow)
                    },
                onClick = { onDecide(true) },
                enabled = !approval.isSending,
                height = VoiceApprovalButtonHeight,
                contentPadding = VoiceApprovalButtonPadding,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

/**
 * A pill in the accent with its label in body/emphasis, [height] tall to the eye, in a slot at
 * least 48 dp tall, the touch target.
 */
@Composable
internal fun VoicePrimaryPillButton(
    text: String,
    onClick: () -> Unit,
    height: Dp,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
) {
    val tokens = currentStreamAITokens()
    VoicePillSlot(modifier) {
        Button(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth().height(height),
            enabled = enabled,
            colors =
                ButtonDefaults.buttonColors(
                    containerColor = tokens.accent,
                    contentColor = tokens.textOnAccent,
                    disabledContainerColor = tokens.disabledBackground,
                    disabledContentColor = tokens.textDisabled,
                ),
            contentPadding = contentPadding,
        ) {
            VoicePillLabel(text)
        }
    }
}

/**
 * A pill outlined in the default border with its label in text/primary, [height] tall to the eye,
 * in a slot at least 48 dp tall, the touch target.
 */
@Composable
internal fun VoiceOutlinePillButton(
    text: String,
    onClick: () -> Unit,
    height: Dp,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = ButtonDefaults.ContentPadding,
) {
    val tokens = currentStreamAITokens()
    val border = remember(tokens.borderDefault) { BorderStroke(1.dp, tokens.borderDefault) }
    VoicePillSlot(modifier) {
        OutlinedButton(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth().height(height),
            enabled = enabled,
            border = border,
            colors =
                ButtonDefaults.outlinedButtonColors(
                    contentColor = tokens.textPrimary,
                    disabledContentColor = tokens.textDisabled,
                ),
            contentPadding = contentPadding,
        ) {
            VoicePillLabel(text)
        }
    }
}

/** Centres a pill in a slot at least as tall as a touch target. */
@Composable
private fun VoicePillSlot(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(
        modifier = modifier.heightIn(min = VoiceTouchTarget),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}

@Composable
private fun VoicePillLabel(text: String) {
    Text(
        text = text,
        style = voiceBodyStyle(FontWeight.SemiBold),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** body/default (16/20) in [weight]; SemiBold is body/emphasis. */
@Composable
internal fun voiceBodyStyle(weight: FontWeight): TextStyle =
    MaterialTheme.typography.bodyLarge.copy(
        fontSize = 16.sp,
        lineHeight = 20.sp,
        fontWeight = weight,
    )

/** caption/default (14/20). */
@Composable
internal fun voiceCaptionStyle(): TextStyle =
    MaterialTheme.typography.bodyMedium.copy(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        fontWeight = FontWeight.Normal,
    )

/**
 * What a call will send, as indented JSON under "What it sends": in full when short, else folded
 * behind the label until the person opens it. The panel scrolls past [VoiceToolArgumentsMaxHeight].
 */
@Composable
private fun VoiceToolArguments(text: String, tokens: StreamAITokens) {
    val foldable = remember(text) { isLongToolArguments(text) }
    var expanded by rememberSaveable(text) { mutableStateOf(false) }
    val labelStyle = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold)
    val label = stringResource(R.string.stream_ai_voice_tool_arguments_title)

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (foldable) {
            val action =
                stringResource(
                    if (expanded) {
                        R.string.stream_ai_voice_tool_arguments_hide
                    } else {
                        R.string.stream_ai_voice_tool_arguments_show
                    }
                )
            Row(
                modifier =
                    Modifier.clip(MaterialTheme.shapes.small)
                        .clickable(onClickLabel = action, role = Role.Button) {
                            expanded = !expanded
                        }
                        .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = label,
                    style = labelStyle,
                    color = tokens.textSecondary,
                )
                Icon(
                    imageVector =
                        if (expanded) {
                            Icons.Rounded.KeyboardArrowUp
                        } else {
                            Icons.Rounded.KeyboardArrowDown
                        },
                    contentDescription = null,
                    tint = tokens.textSecondary,
                    modifier = Modifier.size(18.dp),
                )
            }
        } else {
            Text(
                text = label,
                style = labelStyle,
                color = tokens.textSecondary,
            )
        }

        if (!foldable || expanded) {
            Box(
                modifier =
                    Modifier.fillMaxWidth()
                        .heightIn(max = VoiceToolArgumentsMaxHeight)
                        .clip(MaterialTheme.shapes.small)
                        .background(tokens.surfaceCard)
                        .verticalScroll(rememberScrollState())
                        .padding(8.dp)
            ) {
                SelectionContainer {
                    Text(
                        text = text,
                        style =
                            MaterialTheme.typography.bodySmall.copy(
                                fontFamily = FontFamily.Monospace
                            ),
                        color = tokens.textPrimary,
                    )
                }
            }
        }
    }
}

private val VoiceToolArgumentsMaxHeight = 192.dp

private val VoiceTouchTarget = 48.dp

private val VoiceApprovalButtonHeight = 40.dp

private val VoiceApprovalButtonPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
