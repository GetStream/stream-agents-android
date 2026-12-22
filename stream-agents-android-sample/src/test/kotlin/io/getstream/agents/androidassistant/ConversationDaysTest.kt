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

package io.getstream.agents.androidassistant

import io.getstream.agents.android.core.Session
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant
import kotlinx.serialization.json.JsonObject

/** Noon on 15 June 2026, in the zone the test runs in: no clock changes in the week before. */
private val now: Date =
    Calendar.getInstance()
        .apply {
            set(2026, Calendar.JUNE, 15, 12, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
        .time

/** [days] days and [hours] hours before [now]. */
private fun daysAgo(days: Int, hours: Int = 0): Instant =
    Instant.fromEpochMilliseconds(
        Calendar.getInstance()
            .apply {
                time = now
                add(Calendar.DAY_OF_MONTH, -days)
                add(Calendar.HOUR_OF_DAY, -hours)
            }
            .timeInMillis
    )

private fun session(id: String, started: Instant, answered: Instant? = null): Session =
    Session(
        id = id,
        callId = "",
        callType = "",
        agentId = "",
        agent = "juno",
        configId = "",
        isText = true,
        state = Session.State.Ended,
        modality = Session.Modality.Text,
        title = id,
        description = "",
        projectId = "",
        team = "",
        custom = JsonObject(emptyMap()),
        instructions = "",
        llm = "",
        conversationId = "",
        forkedFrom = "",
        isIncognito = false,
        createdAt = started,
        closedAt = null,
        lastResponseAt = answered,
    )

private fun List<Day>.titled(): List<Pair<String, List<String>>> = map { day ->
    day.title to day.items.map { it.id }
}

class ConversationDaysTest {
    @Test
    fun `a conversation answered today is under Today when it started last week`() {
        val sessions = listOf(session("a", started = daysAgo(5), answered = daysAgo(0)))

        val filed = days(sessions, now, isSearch = false)

        assertEquals(listOf("Today" to listOf("a")), filed.titled())
    }

    @Test
    fun `one never answered is filed by when it started`() {
        val filed = days(listOf(session("a", started = daysAgo(1))), now, isSearch = false)

        assertEquals(listOf("Yesterday" to listOf("a")), filed.titled())
    }

    @Test
    fun `each heading appears once and the newest answer is first`() {
        // In an order that would say Today, This week and Today again if it were kept.
        val sessions =
            listOf(
                session("early", started = daysAgo(3), answered = daysAgo(0, hours = 2)),
                session("week", started = daysAgo(4), answered = daysAgo(3)),
                session("new", started = daysAgo(0, hours = 3)),
                session("late", started = daysAgo(6), answered = daysAgo(0, hours = 1)),
            )

        val filed = days(sessions, now, isSearch = false)

        assertEquals(
            listOf("Today" to listOf("late", "early", "new"), "This week" to listOf("week")),
            filed.titled(),
        )
    }

    @Test
    fun `seven days ago is under its month`() {
        val answered = daysAgo(7)
        val sessions = listOf(session("a", started = daysAgo(9), answered = answered))

        val filed = days(sessions, now, isSearch = false)

        val month =
            SimpleDateFormat("LLLL yyyy", Locale.getDefault())
                .format(Date(answered.toEpochMilliseconds()))
        assertEquals(listOf(month to listOf("a")), filed.titled())
        assertEquals("This week", dayTitle(Date(daysAgo(6).toEpochMilliseconds()), now))
    }

    @Test
    fun `search results keep the router's order under the day each started`() {
        // Best match first: answered today but started last week, then one started today.
        val sessions =
            listOf(
                session("best", started = daysAgo(3), answered = daysAgo(0)),
                session("next", started = daysAgo(0, hours = 1)),
                session("last", started = daysAgo(3, hours = 2)),
            )

        val filed = days(sessions, now, isSearch = true)

        assertEquals(
            listOf(
                "This week" to listOf("best"),
                "Today" to listOf("next"),
                "This week" to listOf("last"),
            ),
            filed.titled(),
        )
    }
}
