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

package io.getstream.agents.android.voice.internal.camera

import kotlin.test.Test
import kotlin.test.assertEquals

class JpegOrientationTest {
    private val rotations = listOf(0, 90, 180, 270)

    private fun degrees(sensor: Int, lens: Lens) =
        rotations.map { JpegOrientation.degrees(sensor, it, lens) }

    @Test
    fun `a back lens turns against the display`() {
        assertEquals(listOf(90, 0, 270, 180), degrees(sensor = 90, Lens.BACK))
        assertEquals(listOf(270, 180, 90, 0), degrees(sensor = 270, Lens.BACK))
    }

    @Test
    fun `a front lens turns with the display`() {
        assertEquals(listOf(270, 0, 90, 180), degrees(sensor = 270, Lens.FRONT))
        assertEquals(listOf(90, 180, 270, 0), degrees(sensor = 90, Lens.FRONT))
    }
}
