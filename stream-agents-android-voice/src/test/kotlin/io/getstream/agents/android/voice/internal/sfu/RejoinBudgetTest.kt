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

package io.getstream.agents.android.voice.internal.sfu

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RejoinBudgetTest {
    @Test
    fun `rejoins are allowed up to the budget, then refused`() {
        val budget = RejoinBudget(max = 3, windowMs = 60_000)

        assertTrue(budget.allows(0))
        assertTrue(budget.allows(1_000))
        assertTrue(budget.allows(2_000))
        assertFalse(budget.allows(3_000))
        assertFalse(budget.allows(60_000))
    }

    @Test
    fun `a rejoin older than the window no longer counts, and a refused one never did`() {
        val budget = RejoinBudget(max = 2, windowMs = 60_000)
        assertTrue(budget.allows(0))
        assertTrue(budget.allows(30_000))
        assertFalse(budget.allows(45_000))

        assertTrue(budget.allows(60_001))
        assertFalse(budget.allows(70_000))
        assertTrue(budget.allows(90_001))
    }

    @Test
    fun `rejoins further apart than the window are always allowed`() {
        val budget = RejoinBudget(max = 1, windowMs = 1_000)

        repeat(20) { assertTrue(budget.allows(it * 1_001L)) }
    }
}
