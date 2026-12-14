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

package io.getstream.agents.android.ui

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class DictationWaveformTest {

    @Test
    fun levelsAreKeptOldestFirst() {
        val levels = DictationLevels(capacity = 4)
        levels.push(0.1f)
        levels.push(0.2f)
        levels.push(0.3f)

        assertContentEquals(floatArrayOf(0.1f, 0.2f, 0.3f), levels.snapshot())
    }

    @Test
    fun onlyTheNewestLevelsAreKept() {
        val levels = DictationLevels(capacity = 3)
        listOf(0.1f, 0.2f, 0.3f, 0.4f, 0.5f).forEach(levels::push)

        assertEquals(3, levels.size)
        assertContentEquals(floatArrayOf(0.3f, 0.4f, 0.5f), levels.snapshot())
    }

    @Test
    fun clearingDropsEveryLevel() {
        val levels = DictationLevels(capacity = 3)
        listOf(0.1f, 0.2f, 0.3f, 0.4f).forEach(levels::push)
        levels.clear()
        levels.push(0.9f)

        assertContentEquals(floatArrayOf(0.9f), levels.snapshot())
    }

    @Test
    fun anEmptyBufferHasNoLevels() {
        assertContentEquals(floatArrayOf(), DictationLevels(capacity = 3).snapshot())
    }

    @Test
    fun rmsMapsLinearlyFromSilenceToARaisedVoice() {
        assertEquals(0f, dictationLevel(-2f))
        assertEquals(0.5f, dictationLevel(4f))
        assertEquals(1f, dictationLevel(10f))
    }

    @Test
    fun rmsOutsideTheRangeIsClamped() {
        assertEquals(0f, dictationLevel(-40f))
        assertEquals(1f, dictationLevel(25f))
    }

    @Test
    fun barsFillTheWidthWithTheirGaps() {
        // 2 wide, 2 apart: 10 bars take 38, an eleventh needs 42.
        assertEquals(10, dictationBarCount(width = 38f, barWidth = 2f, gap = 2f))
        assertEquals(10, dictationBarCount(width = 41f, barWidth = 2f, gap = 2f))
        assertEquals(11, dictationBarCount(width = 42f, barWidth = 2f, gap = 2f))
        assertEquals(0, dictationBarCount(width = 0f, barWidth = 2f, gap = 2f))
    }
}
