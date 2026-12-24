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

import io.getstream.agents.android.core.ActiveVoiceCall
import io.getstream.agents.android.core.AgentsException
import io.getstream.agents.android.core.VoiceCallRecord
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/**
 * One start of a [VoiceState]'s call, from [VoiceState.start] until it is left: when it connected,
 * the call shown as [io.getstream.agents.android.core.AgentSession.activeCall] meanwhile, and the
 * one [VoiceCallRecord] it leaves.
 *
 * Times are passed to each step: `SystemClock.elapsedRealtime()` for `at` and `now`, the wall clock
 * for `endedAt`.
 */
internal class VoiceCallRecorder {
    private val id = UUID.randomUUID().toString()

    /** When the call first connected, which a rejoin keeps; null until it does. */
    private var connectedAt: Long? = null

    /** The call shown while it is joined, until it fails or is left. */
    private var call: ActiveVoiceCall? = null

    /** Whether it is being left, after which nothing is attached and only [left] records. */
    private var leaving = false

    /** Whether its record was made. */
    private var recorded = false

    /**
     * The call joined [at], made by [make] from when it first connected, to show. Null on a rejoin,
     * which keeps the call shown, and once the call failed or is being left.
     */
    @Synchronized
    fun connected(at: Long, make: (connectedAt: Long) -> ActiveVoiceCall): ActiveVoiceCall? {
        if (leaving || recorded || connectedAt != null) return null
        connectedAt = at
        return make(at).also { call = it }
    }

    /** Starts the leave: the call to take off the session at once, or null when none is shown. */
    @Synchronized
    fun leaving(): ActiveVoiceCall? {
        leaving = true
        return call.also { call = null }
    }

    /**
     * The call failed with [cause]: the call to take off and the record to make, each null when
     * there is none. A call that connected and then ended, on another device or by the agent, or
     * whose session ended ([AgentsException.Configuration]) is [VoiceCallRecord.Outcome.Ended];
     * anything else is [VoiceCallRecord.Outcome.Failed]. Only the first failure is recorded, and
     * none once the call is being left, which records it then.
     */
    @Synchronized
    fun failed(cause: Throwable, endedAt: Instant, now: Long): Ending {
        val shown = call.also { call = null }
        if (leaving || recorded) return Ending(shown, null)
        recorded = true
        val since = connectedAt
        val outcome =
            if (since != null && cause is AgentsException.Configuration) {
                VoiceCallRecord.Outcome.Ended
            } else {
                VoiceCallRecord.Outcome.Failed
            }
        return Ending(shown, record(endedAt, since?.let { (now - it).milliseconds }, outcome))
    }

    /**
     * The record of a call left at [now]: [VoiceCallRecord.Outcome.Ended] with its length once it
     * connected, else [VoiceCallRecord.Outcome.Cancelled]. Null when it was recorded already.
     */
    @Synchronized
    fun left(endedAt: Instant, now: Long): VoiceCallRecord? {
        leaving = true
        call = null
        if (recorded) return null
        recorded = true
        val since = connectedAt
        return if (since != null) {
            record(endedAt, (now - since).milliseconds, VoiceCallRecord.Outcome.Ended)
        } else {
            record(endedAt, null, VoiceCallRecord.Outcome.Cancelled)
        }
    }

    private fun record(endedAt: Instant, duration: Duration?, outcome: VoiceCallRecord.Outcome) =
        VoiceCallRecord(id, endedAt, duration?.coerceAtLeast(Duration.ZERO), outcome)

    /** What a failure takes off the session and adds to it. */
    class Ending(val detach: ActiveVoiceCall?, val record: VoiceCallRecord?)
}
