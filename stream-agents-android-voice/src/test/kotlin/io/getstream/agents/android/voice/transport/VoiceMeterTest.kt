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

package io.getstream.agents.android.voice.transport

import io.getstream.agents.android.core.InternalAgentsApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.Duration
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock

@RunWith(RobolectricTestRunner::class)
class VoiceMeterTest {
    private val meter = VoiceMeter(audible = VoiceCall.PERSON_AUDIBLE)

    @Test
    fun `float and 16-bit samples of the same sound have the same level`() {
        val pcm = ShortArray(480) { (6_000 * sin(2 * PI * 440 * it / 48_000)).toInt().toShort() }
        val bytes = ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.nativeOrder())
        bytes.asShortBuffer().put(pcm)
        meter.measure(bytes)
        val expected = assertNotNull(meter.read())
        assertTrue(expected > 0.1f)

        // Only the first samples count: the rest of the buffer is not this block's.
        val floats = FloatArray(960) { if (it < pcm.size) pcm[it] / 32768f else 1f }
        meter.measure(floats, pcm.size)
        assertEquals(expected, assertNotNull(meter.read()), 0.0001f)
    }

    @Test
    fun `asking whether it is audible leaves the level, for as long as reading would`() {
        assertFalse(meter.isAudible)
        meter.measure(FloatArray(480) { 0.1f }, 480)
        assertTrue(meter.isAudible)
        assertEquals(0.42f, assertNotNull(meter.read()), 0.0001f)
        assertTrue(meter.isAudible)
        ShadowSystemClock.advanceBy(Duration.ofMillis(600))
        assertFalse(meter.isAudible)
        assertNull(meter.read())
    }

    @Test
    fun `a reset forgets the level and that anything was audible`() {
        meter.measure(FloatArray(480) { 0.1f }, 480)
        meter.reset()
        assertFalse(meter.isAudible)
        assertNull(meter.read())
        meter.measure(FloatArray(480) { 0.05f }, 480)
        assertEquals(0.21f, assertNotNull(meter.read()), 0.0001f)
    }
}
