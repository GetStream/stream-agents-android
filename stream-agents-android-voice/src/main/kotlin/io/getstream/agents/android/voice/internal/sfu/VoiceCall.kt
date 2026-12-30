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

import kotlinx.coroutines.flow.Flow

/** One connection to a voice call, from the coordinator join through teardown. */
internal interface VoiceCall : VoiceCallEvents {
    /** Whether [join] is a single try, so that the session tries a first join again itself. */
    val joinsOnce: Boolean
        get() = false

    suspend fun join(
        callType: String,
        callId: String,
        create: Boolean,
        muted: Boolean,
        migratingFrom: String? = null,
    )

    fun setMuted(muted: Boolean)

    fun commit() {}

    fun abandon()

    suspend fun leave(reason: String = "user")

    // WebRTC meters tracks and microphone samples in the session.
    fun agentLevel(): Float? = null

    fun personLevel(): Float? = null
}

/** Signals consumed by the session once the call has joined. */
internal interface VoiceCallEvents {
    val speakers: Flow<List<Boolean>>
    val ended: Flow<Throwable?>
    val needsRejoin: Flow<RejoinSignal>
}

/** Why a new join is needed and which edge the coordinator should avoid. */
internal data class RejoinSignal(
    val cause: Throwable,
    val migratingFrom: String? = null,
    val networkWaitMs: Long = 0L,
    val networkFailure: Boolean = false,
)
