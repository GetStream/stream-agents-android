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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.VoiceCallRecord
import kotlin.time.Duration

/**
 * The line [MessageList] shows after the last message of a call this device had: a waveform and
 * "Voice chat · 04:32" for a call that ended, "Voice chat cancelled" or "Voice chat failed"
 * otherwise. Not tappable.
 *
 * The router doesn't store calls, so the line shows only on this device, and only while the
 * [io.getstream.agents.android.core.AgentSession] that had the call lives: it is gone once the
 * conversation is opened again.
 */
@Composable
public fun VoiceCallStatus(record: VoiceCallRecord, modifier: Modifier = Modifier) {
    val tokens = streamAITokens()
    val text =
        when (record.outcome) {
            VoiceCallRecord.Outcome.Ended ->
                stringResource(
                    R.string.stream_ai_call_status_ended,
                    formatCallDuration(record.duration ?: Duration.ZERO),
                )
            VoiceCallRecord.Outcome.Cancelled ->
                stringResource(R.string.stream_ai_call_status_cancelled)
            VoiceCallRecord.Outcome.Failed -> stringResource(R.string.stream_ai_call_status_failed)
        }
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .heightIn(min = 36.dp)
                .semantics(mergeDescendants = true) {}
                .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = ImageVector.vectorResource(R.drawable.stream_ai_ic_waveform),
            contentDescription = null,
            tint = tokens.textSecondary,
            modifier = Modifier.size(16.dp),
        )
        Text(text = text, style = StreamAIType.caption, color = tokens.textSecondary)
    }
}
