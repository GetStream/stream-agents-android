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

package io.getstream.agents.android.voice.transport

import android.os.SystemClock
import io.getstream.agents.android.core.InternalAgentsApi
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.sqrt

private const val NEVER = Long.MIN_VALUE / 2

/** Speech near a phone measures 0.4 to 0.9, and a room's noise mostly under this. */
private const val SPEECH = 0.1f

/** The last 20 buffers of 10ms. */
private const val RECENT = (1 shl 20) - 1
private const val SPOKEN_BUFFERS = 10

/**
 * Measures 10ms RMS audio levels from PCM, of the agent or of what the microphone records, so the
 * voice UI reacts smoothly to each syllable rather than waiting for coarse server-side speaker
 * events.
 */
@InternalAgentsApi
public class VoiceMeter(private val audible: Float) {
    private val lock = Any()
    private var sumOfSquares = 0f
    private var samples = 0
    private var lastAudible = NEVER
    private var lastSpoken = NEVER

    // The latest buffers, newest in the lowest bit: 1 for each as loud as speech.
    private var loud = 0

    /** Whether anything was audible a moment ago. Unlike [read] it leaves the level to be read. */
    public val isAudible: Boolean
        get() {
            val now = SystemClock.elapsedRealtime()
            return synchronized(lock) { now - lastAudible < HOLD_MILLIS }
        }

    /**
     * Whether someone speaks, or did a moment ago: half of the last 200ms was as loud as speech. A
     * click or a quiet room is not, though [isAudible] may be true for both.
     */
    public val isSpeaking: Boolean
        get() {
            val now = SystemClock.elapsedRealtime()
            return synchronized(lock) { now - lastSpoken < HOLD_MILLIS }
        }

    /** The level since the last read, or null once nothing was audible for a moment. */
    public fun read(): Float? {
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            try {
                if (now - lastAudible >= HOLD_MILLIS) return null
                if (samples == 0) return 0f
                return level(sumOfSquares, samples)
            } finally {
                sumOfSquares = 0f
                samples = 0
            }
        }
    }

    /** Adds one buffer of 16-bit PCM in the device's byte order. */
    public fun measure(audio: ByteBuffer) {
        val pcm = audio.duplicate().order(ByteOrder.nativeOrder()).asShortBuffer()
        val count = pcm.remaining()
        if (count == 0) return
        var sum = 0f
        for (index in 0 until count) {
            val value = pcm.get(index) / 32768f
            sum += value * value
        }
        add(sum, count)
    }

    /**
     * Adds the first [count] of [samples], from -1 to 1. It neither keeps nor changes the array and
     * allocates nothing, so a real-time audio thread may call it.
     */
    public fun measure(samples: FloatArray, count: Int) {
        if (count == 0) return
        var sum = 0f
        for (index in 0 until count) {
            val value = samples[index]
            sum += value * value
        }
        add(sum, count)
    }

    /** Forgets everything measured so far. */
    public fun reset() {
        synchronized(lock) {
            sumOfSquares = 0f
            samples = 0
            lastAudible = NEVER
            lastSpoken = NEVER
            loud = 0
        }
    }

    private fun add(sum: Float, count: Int) {
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            sumOfSquares += sum
            samples += count
            val level = level(sum, count)
            if (level > audible) lastAudible = now
            loud = (loud shl 1 or if (level > SPEECH) 1 else 0) and RECENT
            if (loud.countOneBits() >= SPOKEN_BUFFERS) lastSpoken = now
        }
    }

    private companion object {
        const val HOLD_MILLIS = 600L

        fun level(sumOfSquares: Float, samples: Int): Float =
            min(1f, sqrt(sumOfSquares / samples) * 4.2f)
    }
}
