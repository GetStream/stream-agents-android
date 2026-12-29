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

package io.getstream.agents.android.ui

import io.getstream.agents.android.core.InternalAgentsApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

internal class CallDurationTest {

    @Test
    fun `below an hour it reads minutes and seconds`() {
        assertEquals("00:42", formatCallDuration(42.seconds))
        assertEquals("01:05", formatCallDuration(65.seconds + 900.milliseconds))
        assertEquals("59:59", formatCallDuration(59.minutes + 59.seconds))
    }

    @Test
    fun `from an hour it reads hours minutes and seconds`() {
        assertEquals("01:00:00", formatCallDuration(1.hours))
        assertEquals("02:03:04", formatCallDuration(2.hours + 3.minutes + 4.seconds))
        assertEquals("100:00:00", formatCallDuration(100.hours))
    }

    @Test
    fun `nothing or a negative time reads 00 00`() {
        assertEquals("00:00", formatCallDuration(Duration.ZERO))
        assertEquals("00:00", formatCallDuration((-5).seconds))
    }
}
