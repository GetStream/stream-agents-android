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

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.getstream.agents.android.core.InternalAgentsApi

/**
 * The most recent microphone levels, from 0 to 1, keeping at most [capacity]. Older ones are
 * dropped.
 */
internal class DictationLevels(val capacity: Int) {
    private val levels = FloatArray(capacity.coerceAtLeast(1))
    private var next = 0

    /** How many levels are kept. */
    var size: Int = 0
        private set

    fun push(level: Float) {
        levels[next] = level
        next = (next + 1) % levels.size
        if (size < levels.size) size++
    }

    fun clear() {
        next = 0
        size = 0
    }

    /** The kept levels, oldest first and newest last. */
    fun snapshot(): FloatArray {
        val start = (next - size + levels.size) % levels.size
        return FloatArray(size) { levels[(start + it) % levels.size] }
    }
}

/**
 * A microphone level from 0 to 1 for the recognizer's RMS reading in dB: -2 dB or less is silence,
 * 10 dB or more is a raised voice.
 */
internal fun dictationLevel(rmsDb: Float): Float = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)

/** How many bars of [barWidth] with [gap] between them fit in [width]. */
internal fun dictationBarCount(width: Float, barWidth: Float, gap: Float): Int =
    if (width <= 0f || barWidth <= 0f) 0 else ((width + gap) / (barWidth + gap)).toInt()

/**
 * How loud the microphone is while the composer dictates: bars that come in at the trailing edge
 * and move toward the leading one, where they're cut off. Where nothing has been heard yet, a bar
 * is a dot.
 *
 * [tick] changes whenever [levels] gets a new level; it is read while drawing, so a new level only
 * redraws the bars.
 */
@Composable
internal fun DictationWaveform(
    levels: DictationLevels,
    tick: () -> Int,
    contentDescription: String,
    modifier: Modifier = Modifier,
) {
    val color = streamAITokens().textTertiary
    Canvas(
        modifier =
            modifier.height(WaveformHeight).semantics {
                this.contentDescription = contentDescription
            }
    ) {
        tick()
        val barWidth = BarWidth.toPx()
        val gap = BarGap.toPx()
        val maxHeight = MaxBarHeight.toPx()
        val count = dictationBarCount(size.width, barWidth, gap)
        if (count == 0) return@Canvas
        val heard = levels.snapshot()
        val shown = minOf(count, heard.size)
        val silent = count - shown
        val radius = CornerRadius(barWidth / 2f)
        for (index in 0 until count) {
            val level = if (index < silent) 0f else heard[heard.size - shown + index - silent]
            val height = barWidth + level * (maxHeight - barWidth)
            // The newest bar sits at the trailing edge.
            val fromEnd = count - index
            val end = size.width - fromEnd * barWidth - (fromEnd - 1) * gap
            val x = if (layoutDirection == LayoutDirection.Ltr) end else size.width - end - barWidth
            drawRoundRect(
                color = color,
                topLeft = Offset(x, (size.height - height) / 2f),
                size = Size(barWidth, height),
                cornerRadius = radius,
            )
        }
    }
}

/** Enough bars for the widest composer. */
internal const val DictationLevelCapacity = 256

private val BarWidth = 2.dp
private val BarGap = 2.dp
private val MaxBarHeight = 24.dp
private val WaveformHeight = 24.dp
