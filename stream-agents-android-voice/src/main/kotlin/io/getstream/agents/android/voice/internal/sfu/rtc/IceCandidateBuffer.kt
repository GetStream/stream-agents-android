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

package io.getstream.agents.android.voice.internal.sfu.rtc

/**
 * Remote candidates that came before the remote description, which WebRTC cannot take until one is
 * set. Thread safe; it keeps at most [capacity], dropping the oldest.
 */
internal class IceCandidateBuffer(private val capacity: Int = 128) {
    private val pending = ArrayDeque<IceCandidateInit>()
    private var ready = false

    /** [candidate] back when it can be added now, or null when it was kept for later. */
    @Synchronized
    fun add(candidate: IceCandidateInit): IceCandidateInit? {
        if (ready) return candidate
        if (pending.size == capacity) pending.removeFirst()
        pending.addLast(candidate)
        return null
    }

    /** A remote description is set: what was kept, oldest first, and nothing is kept from now. */
    @Synchronized
    fun remoteDescriptionSet(): List<IceCandidateInit> {
        ready = true
        val kept = pending.toList()
        pending.clear()
        return kept
    }

    /** Forgets what was kept, and keeps candidates again until the next remote description. */
    @Synchronized
    fun reset() {
        ready = false
        pending.clear()
    }

    val size: Int
        @Synchronized get() = pending.size
}
