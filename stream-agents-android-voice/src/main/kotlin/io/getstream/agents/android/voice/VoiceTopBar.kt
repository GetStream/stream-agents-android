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

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.ui.currentStreamAITokens
import io.getstream.agents.android.ui.formatCallDuration
import io.getstream.agents.android.ui.rememberCallDuration

/**
 * The call screen's header, [VoiceScreen]'s default top bar: [title] over "Connecting…" while the
 * call connects, then "Voice chat · mm:ss", the time since it connected ([VoiceState.connectedAt]).
 * There is no second line while no call runs or after a call failed.
 *
 * Use it in a [VoiceComponentFactory.TopBar] override to show another title, such as the agent's
 * name.
 *
 * @param windowInsets The insets the header pads for. On [VoiceScreen] the default top bar takes
 *   the top and sides of the screen's `contentWindowInsets`.
 */
@Composable
public fun VoiceTopBar(
    state: VoiceState,
    modifier: Modifier = Modifier,
    title: String = stringResource(R.string.stream_ai_voice_title_default),
    windowInsets: WindowInsets = WindowInsets.safeDrawing.only(VoiceTopBarInsetSides),
) {
    val phase by state.phase.collectAsStateWithLifecycle()
    val connectedAt by state.connectedAt.collectAsStateWithLifecycle()
    val tokens = currentStreamAITokens()

    Column(
        modifier =
            modifier
                .fillMaxWidth()
                .windowInsetsPadding(windowInsets)
                .padding(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 20.sp),
            fontWeight = FontWeight.SemiBold,
            color = tokens.textPrimary,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.semantics { heading() },
        )

        val since = connectedAt
        val subtitle =
            when {
                phase == CallConnectionState.Connecting ->
                    stringResource(R.string.stream_ai_voice_connecting_caption)
                phase.isActive && since != null -> {
                    val duration by rememberCallDuration(since)
                    val time = formatCallDuration(duration)
                    stringResource(R.string.stream_ai_voice_subtitle_timer, time)
                }
                else -> null
            }
        if (subtitle != null) {
            Text(
                text = subtitle,
                style =
                    MaterialTheme.typography.bodyMedium.copy(fontSize = 14.sp, lineHeight = 20.sp),
                color = tokens.textSecondary,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** The sides of the screen's insets the header pads for. */
internal val VoiceTopBarInsetSides: WindowInsetsSides =
    WindowInsetsSides.Top + WindowInsetsSides.Horizontal

/**
 * The window insets of the [VoiceScreen] around the top bar, which its default [VoiceTopBar] takes
 * the top and sides of.
 */
internal val LocalVoiceScreenInsets = staticCompositionLocalOf<WindowInsets?> { null }
