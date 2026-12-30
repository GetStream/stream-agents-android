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

import io.getstream.agents.android.core.InternalAgentsApi
import kotlinx.coroutines.flow.Flow

/** One connection to a voice call, from the coordinator join through teardown. */
@InternalAgentsApi
public interface VoiceCall {
    /** Whether [join] is a single try, so that the session tries a first join again itself. */
    public val joinsOnce: Boolean
        get() = false

    /** The participants speaking now, by whether each is this device (`true`) or not. */
    public val speakers: Flow<List<Boolean>>

    /** One item once the call is over for this device, with why when it did not end normally. */
    public val ended: Flow<Throwable?>

    /** One item once this connection cannot come back by itself and the call needs a new join. */
    public val needsRejoin: Flow<RejoinSignal>

    /**
     * Joins [callType]:[callId], creating it first when [create], and returns once the call is
     * connected. Throws what stopped it. Joins once.
     */
    public suspend fun join(
        callType: String,
        callId: String,
        create: Boolean,
        muted: Boolean,
        migratingFrom: String? = null,
    )

    /** Mutes or unmutes this device. Before the join it says how the call starts. */
    public fun setMuted(muted: Boolean)

    /** The session took this joined call as its own. */
    public fun commit()

    /** Gives up a join under way, without waiting for it. */
    public fun abandon()

    /** Leaves the call and frees everything it holds. */
    public suspend fun leave(reason: String = "user")

    /** The agent's recent level from 0 to 1, or null while quiet. */
    public fun agentLevel(): Float?

    /** The microphone's recent level from 0 to 1, or null while quiet. */
    public fun personLevel(): Float?

    public companion object {
        /** The level from which the agent is heard. */
        public const val AGENT_AUDIBLE: Float = 0.04f

        /** The level from which the person at this device is heard. */
        public const val PERSON_AUDIBLE: Float = 0.02f

        /**
         * How long a call that lost its connection waits for a network before it gives up, as
         * Stream Video leaves a call after 30 s disconnected.
         */
        public const val OFFLINE_LIMIT_MS: Long = 30_000

        /** How often a first join is tried, as Stream Video tries a join three times. */
        public const val FIRST_JOIN_TRIES: Int = 3

        /** How long a first join may take with its tries and its waits, as Stream Video's. */
        public const val FIRST_JOIN_LIMIT_MS: Long = 30_000

        /** How long after the first failed try of a join the second starts. */
        public const val SECOND_TRY_WAIT_MS: Long = 500

        /** How long after the second failed try of a join the third starts. */
        public const val THIRD_TRY_WAIT_MS: Long = 2_000
    }
}

/**
 * Why a new join is needed, and how to make it: which edge the coordinator should avoid
 * ([migratingFrom]), how long to wait for a network first, and whether the connections the app's
 * HTTP client keeps may be dead ([dropConnections]).
 */
@InternalAgentsApi
public class RejoinSignal(
    public val cause: Throwable,
    public val migratingFrom: String? = null,
    public val networkWaitMs: Long = 0L,
    public val dropConnections: Boolean = false,
)
