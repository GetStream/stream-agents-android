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

import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.transport.RejoinSignal
import io.getstream.agents.android.voice.transport.VoiceCall
import io.getstream.agents.android.voice.transport.VoiceCallRequest
import io.getstream.agents.android.voice.transport.VoiceTransport
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.flowOf

/**
 * The transport of this module's tests, whose calls join at once and stay silent. The test
 * resources name it in `META-INF/services`, as a transport's artifact does.
 */
class FakeTransport(
    override val needsMicrophoneAlone: Boolean,
    private val joinsOnce: Boolean = needsMicrophoneAlone,
) : VoiceTransport {
    /** What `ServiceLoader` calls. */
    constructor() : this(needsMicrophoneAlone = false)

    override fun call(request: VoiceCallRequest): VoiceCall {
        calls.incrementAndGet()
        return SilentCall(joinsOnce)
    }

    companion object {
        /** How many calls were made, by any of them. */
        val calls = AtomicInteger()
    }
}

/** A second transport, for an app that ships two. */
class OtherTransport : VoiceTransport by FakeTransport()

private class SilentCall(override val joinsOnce: Boolean) : VoiceCall {
    override val speakers: Flow<List<Boolean>> = flowOf(emptyList())
    override val ended: Flow<Throwable?> = MutableSharedFlow()
    override val needsRejoin: Flow<RejoinSignal> = MutableSharedFlow()

    override suspend fun join(
        callType: String,
        callId: String,
        create: Boolean,
        muted: Boolean,
        migratingFrom: String?,
    ) = Unit

    override fun setMuted(muted: Boolean) = Unit

    override fun commit() = Unit

    override fun abandon() = Unit

    override suspend fun leave(reason: String) = Unit

    override fun agentLevel(): Float? = null

    override fun personLevel(): Float? = null
}
