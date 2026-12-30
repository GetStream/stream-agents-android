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

package io.getstream.agents.android.voice.internal.sfu

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.transport.NetworkSignal
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow

private const val TAG = "StreamAgents"

/**
 * [NetworkSignal] over `ConnectivityManager`'s default network callback. Needs
 * `ACCESS_NETWORK_STATE`, which this module's manifest declares; an app that removes it hears
 * nothing.
 */
internal class AndroidNetworkSignal(context: Context) : NetworkSignal {
    private val connectivity =
        (context.applicationContext ?: context).getSystemService(ConnectivityManager::class.java)

    override fun isOnline(): Boolean {
        val manager = connectivity ?: return true
        return try {
            val network = manager.activeNetwork ?: return false
            manager
                .getNetworkCapabilities(network)
                ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ?: false
        } catch (_: SecurityException) {
            true
        }
    }

    override fun current(): Any? =
        try {
            connectivity?.activeNetwork
        } catch (_: SecurityException) {
            null
        }

    override fun isGone(network: Any): Boolean =
        try {
            val manager = connectivity
            manager == null ||
                network !is Network ||
                manager.getNetworkCapabilities(network) == null
        } catch (_: SecurityException) {
            true
        }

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
                    // after a loss.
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
            Log.w(TAG, "Network changes cannot be followed without ACCESS_NETWORK_STATE.")
            awaitClose {}
            return@callbackFlow
        } catch (_: RuntimeException) {
            // Too many callbacks registered by the app: the call still hears its socket and ICE.
            Log.w(TAG, "Network changes cannot be followed.")
            awaitClose {}
            return@callbackFlow
        }
        awaitClose { runCatching { manager.unregisterNetworkCallback(callback) } }
    }
}
