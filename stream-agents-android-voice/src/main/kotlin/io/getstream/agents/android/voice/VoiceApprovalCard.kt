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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.isLongToolArguments
import io.getstream.agents.android.core.toolArgumentsText

/** The default [VoiceToolApprovalCard]. */
@Composable
internal fun DefaultVoiceToolApprovalCard(
    approval: VoiceToolApproval,
    onDecide: (allowed: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    val border = remember(outlineColor) { BorderStroke(1.dp, outlineColor) }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = LocalVoiceShapes.current.approvalCard,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = border,
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text =
                    approval.title.ifBlank {
                        stringResource(R.string.stream_ai_voice_tool_approve_title)
                    },
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
            )

            if (approval.message.isNotBlank()) {
                Text(
                    text = approval.message,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val reason = approval.reason?.takeIf { it.isNotBlank() }
            if (reason != null) {
                Text(
                    text = reason,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            val arguments = remember(approval.arguments) { toolArgumentsText(approval.arguments) }
            if (arguments != null) {
                VoiceToolArguments(text = arguments)
            }

            if (approval.failed) {
                Text(
                    text = stringResource(R.string.stream_ai_voice_tool_approval_failed),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (approval.isSending) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Spacer(Modifier.width(4.dp))
                }
                OutlinedButton(
                    onClick = { onDecide(false) },
                    enabled = !approval.isSending,
                    contentPadding = VoiceApprovalButtonPadding,
                ) {
                    Text(
                        approval.declineTitle.ifBlank {
                            stringResource(R.string.stream_ai_voice_tool_action_decline)
                        }
                    )
                }
                Button(
                    onClick = { onDecide(true) },
                    enabled = !approval.isSending,
                    contentPadding = VoiceApprovalButtonPadding,
                ) {
                    Text(
                        approval.allowTitle.ifBlank {
                            stringResource(R.string.stream_ai_voice_tool_action_allow)
                        }
                    )
                }
            }
        }
    }
}

/**
 * What a call will send, as indented JSON under "What it sends": in full when short, else folded
 * behind the label until the person opens it. The panel scrolls past [VoiceToolArgumentsMaxHeight].
 */
@Composable
private fun VoiceToolArguments(text: String) {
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
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Icon(
                    imageVector =
                        if (expanded) {
                            Icons.Rounded.KeyboardArrowUp
                        } else {
                            Icons.Rounded.KeyboardArrowDown
                        },
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
        } else {
            Text(
                text = label,
                style = labelStyle,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        if (!foldable || expanded) {
            Box(
                modifier =
                    Modifier.fillMaxWidth()
                        .heightIn(max = VoiceToolArgumentsMaxHeight)
                        .clip(MaterialTheme.shapes.small)
                        .background(MaterialTheme.colorScheme.surfaceContainerHighest)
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
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                }
            }
        }
    }
}

private val VoiceToolArgumentsMaxHeight = 192.dp

private val VoiceApprovalButtonPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
