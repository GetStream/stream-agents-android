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

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import io.getstream.agents.android.voice.internal.sfu.rtc.rtcWarn
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow

/** Tells a call when the device moved to another network, such as from Wi-Fi to mobile data. */
internal interface NetworkSignal {
    /**
     * One item each time the default network becomes a different one than it was. The network the
     * device is on when collecting starts is not a change, and neither is losing it: a call with no
     * network hears that from its socket and its peer connections.
     */
    val changes: Flow<Unit>
}

/** No network changes are heard; the socket's health and ICE still are. */
internal object NoNetworkSignal : NetworkSignal {
    override val changes: Flow<Unit> = emptyFlow()
}

/**
 * [NetworkSignal] over `ConnectivityManager`'s default network callback. Needs
 * `ACCESS_NETWORK_STATE`, which this module's manifest declares; an app that removes it hears
 * nothing.
 */
internal class AndroidNetworkSignal(context: Context) : NetworkSignal {
    private val connectivity =
        (context.applicationContext ?: context).getSystemService(ConnectivityManager::class.java)

    override val changes: Flow<Unit> = callbackFlow {
        val manager = connectivity
        if (manager == null) {
            awaitClose {}
            return@callbackFlow
        }
        val callback =
            object : ConnectivityManager.NetworkCallback() {
                /** The default network last seen, or null before the first and after a loss. */
                private var current: Network? = null
                private var seen = false

                override fun onAvailable(network: Network) {
                    val previous = current
                    current = network
                    // The first is where the device already is. Any other is a move, or a return
                    // after a loss, and either way the call's path through it is new.
                    if (seen && previous != network) trySend(Unit)
                    seen = true
                }

                override fun onLost(network: Network) {
                    if (current == network) current = null
                }
            }
        try {
            manager.registerDefaultNetworkCallback(callback)
        } catch (_: SecurityException) {
            rtcWarn("Network changes cannot be followed without ACCESS_NETWORK_STATE.")
            awaitClose {}
            return@callbackFlow
        } catch (_: RuntimeException) {
            // Too many callbacks registered by the app: the call still hears its socket and ICE.
            rtcWarn("Network changes cannot be followed.")
            awaitClose {}
            return@callbackFlow
        }
        awaitClose { runCatching { manager.unregisterNetworkCallback(callback) } }
    }
}
