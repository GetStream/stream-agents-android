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

package io.getstream.agents.androidassistant.components

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

private const val HOUR = 60 * 60 * 1000L
private const val DAY = 24 * HOUR

/** Three days' starts, a day apart, and when the last one ends. */
private val starts = listOf(0L, DAY, 2 * DAY)
private val last = 3 * DAY

class CalendarCheckTest {
    @Test
    fun `a calendar that was not read leaves no day free`() {
        val lookup = CalendarDay.lookup(starts, last, events = null)

        assertEquals(CalendarLookup.Unavailable, lookup)
    }

    @Test
    fun `a calendar read with no events leaves every day free`() {
        val lookup =
            assertIs<CalendarLookup.Days>(CalendarDay.lookup(starts, last, events = emptyList()))

        assertEquals(listOf(0L, DAY, 2 * DAY), lookup.days.map { it.date.time })
        assertEquals(
            listOf(emptyList<String>(), emptyList(), emptyList()),
            lookup.days.map { it.events },
        )
    }

    @Test
    fun `an event is on its own day only`() {
        val dentist =
            CalendarDay.Companion.Event("Dentist", DAY + 9 * HOUR, DAY + 10 * HOUR, allDay = false)

        val lookup =
            assertIs<CalendarLookup.Days>(
                CalendarDay.lookup(starts, last, events = listOf(dentist))
            )

        assertEquals(listOf(0, 1, 0), lookup.days.map { it.events.size })
        assertEquals(dentist.text, lookup.days[1].events.single())
    }
}
