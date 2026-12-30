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

import android.content.ContextWrapper
import android.content.pm.PackageManager
import io.getstream.agents.android.core.AgentSession
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.internal.sfu.NoNetworkSignal
import io.getstream.agents.android.voice.internal.sfu.audio.AudioRouting
import io.getstream.agents.android.voice.transport.NetworkSignal
import io.getstream.agents.android.voice.transport.VoiceTransport
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

private val grantedContext =
    object : ContextWrapper(null) {
        override fun checkSelfPermission(permission: String) = PackageManager.PERMISSION_GRANTED
    }

/** A device with every permission, whose service, routing and network a test controls. */
internal open class TestVoiceDevice(override val transport: VoiceTransport) :
    VoiceDevice(grantedContext), AudioRouting {
    @Volatile var online = true

    /** Holds a leave at the audio routing until it opens. */
    @Volatile var stopGate: CountDownLatch? = null
    override var handoverLimitMs: Long = 10_000

    @Volatile private var service = false

    @Volatile private var routing = false
    val running: Boolean
        get() = service || routing

    override val network =
        object : NetworkSignal by NoNetworkSignal {
            override fun isOnline() = online
        }

    fun voice(chat: AgentSession): VoiceSession =
        VoiceSession.of(grantedContext, chat).also { it.device = this }

    override fun startService() {
        service = true
    }

    override fun stopService() {
        service = false
    }

    override fun routing(): AudioRouting = this

    override fun start(preferSpeaker: Boolean) {
        routing = true
    }

    override fun stop() {
        stopGate?.await(10, TimeUnit.SECONDS)
        routing = false
    }
}
