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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow

/** Tells a call when the device moved to another network, such as from Wi-Fi to mobile data. */
@InternalAgentsApi
public interface NetworkSignal {
    /**
     * One item each time the device's default network becomes another one, or is there again after
     * there was none. The network the device is on when collecting starts is not a change, and
     * neither is losing it: a call with no network hears that from its socket and its peer
     * connections. A change does not say the call's socket is gone: see [isGone].
     */
    public val changes: Flow<Unit>

    /**
     * The network a connection opened now goes over, which is the default one, to ask [isGone]
     * about later; null when it cannot be told.
     */
    public fun current(): Any?

    /**
     * Whether [network], from [current], is no longer there, and with it every connection opened
     * over it. A device that gains or loses another network keeps the one a socket is on, and that
     * socket still works. True when it cannot be told.
     */
    public fun isGone(network: Any): Boolean

    /**
     * Whether the device has a network now. With none, a reconnect or a rejoin can only fail, so
     * they wait for one rather than spend their tries. True when it cannot be told.
     */
    public fun isOnline(): Boolean

    public companion object {
        /** How often a wait for a network looks whether there is one. */
        public const val POLL_MS: Long = 500
    }
}

/**
 * Waits until the device has a network, for [limitMs] at most, and returns whether it has one. It
 * looks every [NetworkSignal.POLL_MS]: a network that comes back is not always announced.
 */
@InternalAgentsApi
public suspend fun NetworkSignal.awaitOnline(limitMs: Long): Boolean {
    var waited = 0L
    while (!isOnline()) {
        if (waited >= limitMs) return false
        delay(NetworkSignal.POLL_MS)
        waited += NetworkSignal.POLL_MS
    }
    return true
}
