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

/**
 * How many times a call may be joined again within a while. Each rejoin is a new join at the
 * coordinator and a new SFU session, so an SFU that keeps asking for one, or a network that keeps
 * failing, would otherwise go on joining without end. Pure: the time is passed in.
 */
internal class RejoinBudget(
    private val max: Int = MAX_REJOINS,
    private val windowMs: Long = WINDOW_MS,
) {
    /** When the rejoins allowed within [windowMs] of the last were, oldest first. */
    private val rejoins = ArrayDeque<Long>()

    /**
     * Whether a rejoin at [nowMs] is within the budget, counting it if so: no more than [max]
     * within any [windowMs].
     */
    @Synchronized
    fun allows(nowMs: Long): Boolean {
        while (rejoins.isNotEmpty() && nowMs - rejoins.first() > windowMs) rejoins.removeFirst()
        if (rejoins.size >= max) return false
        rejoins.addLast(nowMs)
        return true
    }

    companion object {
        const val MAX_REJOINS: Int = 10
        const val WINDOW_MS: Long = 120_000
    }
}
