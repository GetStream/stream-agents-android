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

package io.getstream.agents.android.ui

import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import io.getstream.agents.android.core.InternalAgentsApi
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

/**
 * Formats the length of a call: `mm:ss` below an hour, `hh:mm:ss` from one hour, zero-padded. A
 * negative [duration] reads `00:00`.
 */
@InternalAgentsApi
public fun formatCallDuration(duration: Duration): String {
    val totalSeconds = duration.inWholeSeconds.coerceAtLeast(0L)
    val hours = totalSeconds / 3_600L
    val minutes = totalSeconds % 3_600L / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        "${twoDigits(hours)}:${twoDigits(minutes)}:${twoDigits(seconds)}"
    } else {
        "${twoDigits(minutes)}:${twoDigits(seconds)}"
    }
}

/**
 * The time since [connectedAt], a [SystemClock.elapsedRealtime] value, updated on each whole
 * second.
 */
@InternalAgentsApi
@Composable
public fun rememberCallDuration(connectedAt: Long): State<Duration> =
    // Keyed, so a new connectedAt starts from its own time rather than the previous call's.
    key(connectedAt) {
        produceState(initialValue = elapsedSince(connectedAt)) {
            while (true) {
                val elapsed = elapsedSince(connectedAt)
                value = elapsed
                delay(1_000L - elapsed.inWholeMilliseconds % 1_000L)
            }
        }
    }

private fun elapsedSince(connectedAt: Long): Duration =
    (SystemClock.elapsedRealtime() - connectedAt).coerceAtLeast(0L).milliseconds

private fun twoDigits(value: Long): String = value.toString().padStart(2, '0')
