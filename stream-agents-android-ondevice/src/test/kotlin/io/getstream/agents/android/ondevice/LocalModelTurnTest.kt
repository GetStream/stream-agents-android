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

package io.getstream.agents.android.ondevice

import kotlin.test.Test
import kotlin.test.assertEquals

@Suppress("StringShouldBeRawString") // The line breaks are part of what is checked.
internal class LocalModelTurnTest {

    @Test
    fun `the newest turns fit the budget`() {
        val long = "word ".repeat(300) // about 500 tokens
        val turns =
            listOf(
                LocalModelTurn.user("First question $long"),
                LocalModelTurn.assistant("First answer $long"),
                LocalModelTurn.user("Second question"),
                LocalModelTurn.assistant("Second answer"),
                LocalModelTurn.user("Third question"),
            )

        assertEquals(turns, LocalModelTurn.fitting(turns, tokens = 4000))
        assertEquals(
            listOf("First answer $long", "Second question", "Second answer", "Third question"),
            LocalModelTurn.fitting(turns, tokens = 600).map { it.text },
        )
        assertEquals(
            listOf(LocalModelTurn.user("Third question")),
            LocalModelTurn.fitting(turns, tokens = 1),
            "the question always stays",
        )
        assertEquals(emptyList<LocalModelTurn>(), LocalModelTurn.fitting(emptyList(), tokens = 100))
    }

    @Test
    fun `repeated turns of one role merge and empty ones go`() {
        val turns =
            listOf(
                LocalModelTurn.user("Are you there?"),
                LocalModelTurn.user("  "),
                LocalModelTurn.user("Hello?"),
                LocalModelTurn.assistant(""),
                LocalModelTurn.user("Anyone?"),
            )

        assertEquals(
            listOf(LocalModelTurn.user("Are you there?\n\nHello?\n\nAnyone?")),
            LocalModelTurn.fitting(turns, tokens = 1000),
        )
    }
}
