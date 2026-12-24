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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material3.Button
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** The default [VoiceControls]. */
@Composable
internal fun DefaultVoiceControls(
    state: VoiceState,
    onStart: () -> Unit,
    modifier: Modifier = Modifier,
    onToggleMute: () -> Unit = state::toggleMute,
    onHangUp: () -> Unit = state::hangUp,
) {
    val isActive by state.isActive.collectAsStateWithLifecycle()
    val isCallJoined by state.isCallJoined.collectAsStateWithLifecycle()
    val isMuted by state.isMuted.collectAsStateWithLifecycle()

    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!isActive) {
            Button(onClick = onStart) {
                Icon(Icons.Filled.Mic, contentDescription = null)
                Spacer(Modifier.size(8.dp))
                Text(stringResource(R.string.stream_ai_voice_talk))
            }
        } else {
            FilledTonalIconButton(
                onClick = onToggleMute,
                enabled = isCallJoined,
                modifier = Modifier.size(56.dp),
            ) {
                Icon(
                    imageVector = if (isMuted) Icons.Filled.MicOff else Icons.Filled.Mic,
                    contentDescription =
                        stringResource(
                            if (isMuted) R.string.stream_ai_voice_unmute
                            else R.string.stream_ai_voice_mute
                        ),
                )
            }
            FilledIconButton(
                onClick = onHangUp,
                modifier = Modifier.size(56.dp),
                colors =
                    IconButtonDefaults.filledIconButtonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
            ) {
                Icon(
                    Icons.Filled.CallEnd,
                    contentDescription = stringResource(R.string.stream_ai_voice_hang_up),
                )
            }
        }
    }
}
