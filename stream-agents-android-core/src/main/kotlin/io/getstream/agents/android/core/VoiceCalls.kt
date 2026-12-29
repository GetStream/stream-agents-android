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

package io.getstream.agents.android.core

import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.flow.StateFlow

/**
 * This device's call on a conversation while it is joined, as [AgentSession.activeCall] shows it.
 * The voice module makes one; build your own only for previews and tests.
 *
 * Two calls are the same only when they are the same object, so a call left late can't be taken for
 * a newer one.
 */
public class ActiveVoiceCall(
    /** When the call connected, as `SystemClock.elapsedRealtime()`. A rejoin keeps it. */
    public val connectedAt: Long,
    /** Whether this device's microphone is muted. */
    public val isMuted: StateFlow<Boolean>,
    private val onSetMuted: (Boolean) -> Unit,
    private val onHangUp: () -> Unit,
) {
    /** Mutes or unmutes this device's microphone. */
    public fun setMuted(muted: Boolean): Unit = onSetMuted(muted)

    /** Leaves the call; the conversation goes on in writing. */
    public fun hangUp(): Unit = onHangUp()
}

/**
 * A call this device had on the conversation, kept for as long as the [AgentSession] object lives.
 */
public class VoiceCallRecord(
    /** What tells this call apart from the others of the conversation. */
    public val id: String,
    /** When the call ended. */
    public val endedAt: Instant,
    /** How long it was connected; null when it never connected. */
    public val duration: Duration?,
    /** How the call ended. */
    public val outcome: Outcome,
) {
    /** How a call ended. */
    public enum class Outcome {
        /**
         * It connected, however it went after that: it was left, the call or the session ended, or
         * the connection or the socket was lost.
         */
        Ended,
        /** It was left before it connected. */
        Cancelled,
        /** It never connected and wasn't left, such as when joining failed. */
        Failed,
    }

    override fun equals(other: Any?): Boolean =
        this === other ||
            other is VoiceCallRecord &&
                id == other.id &&
                endedAt == other.endedAt &&
                duration == other.duration &&
                outcome == other.outcome

    override fun hashCode(): Int = listOf(id, endedAt, duration, outcome).hashCode()

    override fun toString(): String =
        "VoiceCallRecord(id=$id, endedAt=$endedAt, duration=$duration, outcome=$outcome)"
}
