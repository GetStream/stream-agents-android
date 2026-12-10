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

package io.getstream.agents.android.voice

import io.getstream.agents.android.voice.CallPhase.Step
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CallPhaseTest {
    private val joining = CallPhase().join()!!
    private val joined = joining.joined(joining.generation)!!
    private val leaving = joined.leave()
    private val ended = leaving.left()

    @Test
    fun `a join is refused unless the call is idle`() {
        for (phase in listOf(joining, joined, leaving, ended)) {
            assertNull(phase.join(), "a join was let through while ${phase.step}")
        }
    }

    @Test
    fun `a leave while joining makes the join leave what it joined`() {
        val left = joining.leave()

        assertFalse(left.isCurrent(joining.generation))
        assertNull(left.joined(joining.generation))
        assertEquals(Step.Leaving, left.step)
        assertEquals(Step.Ended, left.left().step)
    }

    @Test
    fun `a join that failed goes back to idle and can be tried again`() {
        val idle = assertNotNull(joining.failed(joining.generation))

        assertEquals(Step.Idle, idle.step)
        val again = assertNotNull(idle.join())
        assertEquals(Step.Joined, again.joined(again.generation)?.step)
    }

    @Test
    fun `a join that failed after a leave is nobody's to report`() {
        val left = joining.leave()

        assertNull(left.failed(joining.generation))
        assertNull(left.join())
    }

    @Test
    fun `ended is for good`() {
        val again = ended.leave()

        assertEquals(Step.Ended, again.step)
        assertNull(again.join())
        assertNull(CallPhase().leave().left().join())
    }
}
