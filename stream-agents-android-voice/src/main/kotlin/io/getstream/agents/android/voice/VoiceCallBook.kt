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

@file:OptIn(InternalAgentsApi::class)

package io.getstream.agents.android.voice

import android.os.SystemClock
import io.getstream.agents.android.core.ActiveVoiceCall
import io.getstream.agents.android.core.AgentSession
import io.getstream.agents.android.core.InternalAgentsApi
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine

/**
 * What one start's call shows on its [session], as its [recording] decides: the call is attached
 * the first time it joins, and once it failed and is no longer joined it is taken off and recorded.
 * A failure while the call is still joined, such as the session's socket stopping for good, keeps
 * it shown: the call goes on until it drops or is left, and leaving records it then.
 *
 * Each step runs under [lock], and only while [isCurrent] says the start was neither left nor taken
 * over, so a leave or another start never finds a call shown after it took it off.
 */
internal class VoiceCallBook(
    private val session: AgentSession,
    private val recording: VoiceCallRecorder,
    private val lock: Any,
    /** When the call connected, as `SystemClock.elapsedRealtime()`, while it is shown. */
    private val connectedAt: MutableStateFlow<Long?>,
    private val isCurrent: () -> Boolean,
    private val makeCall: (connectedAt: Long) -> ActiveVoiceCall,
) {
    /** Follows whether the call is [joined] and its [failure] until cancelled. */
    suspend fun follow(joined: Flow<Boolean>, failure: Flow<Throwable?>) {
        combine(joined, failure) { isJoined, cause -> isJoined to (cause != null) }
            .collect { (isJoined, failed) ->
                when {
                    isJoined -> attach()
                    failed -> takeOff()
                }
            }
    }

    private fun attach() {
        val now = SystemClock.elapsedRealtime()
        synchronized(lock) {
            if (!isCurrent()) return
            val call = recording.connected(now, makeCall) ?: return
            connectedAt.value = call.connectedAt
            session.attachCall(call)
        }
    }

    private fun takeOff() {
        val endedAt = Clock.System.now()
        val now = SystemClock.elapsedRealtime()
        val record =
            synchronized(lock) {
                val ending = recording.failed(endedAt, now)
                ending.detach?.let { session.detachCall(it) }
                if (ending.detach != null || ending.record != null) connectedAt.value = null
                ending.record
            }
        record?.let { session.recordCall(it) }
    }
}
