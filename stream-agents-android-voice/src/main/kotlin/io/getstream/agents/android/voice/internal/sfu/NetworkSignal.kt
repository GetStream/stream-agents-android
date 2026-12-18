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
import android.net.NetworkCapabilities
import io.getstream.agents.android.voice.internal.sfu.rtc.rtcWarn
import java.io.IOException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.emptyFlow

/** Tells a call when the device moved to another network, such as from Wi-Fi to mobile data. */
internal interface NetworkSignal {
    /**
     * One item each time the device's default network becomes another one, or is there again after
     * there was none. The network the device is on when collecting starts is not a change, and
     * neither is losing it: a call with no network hears that from its socket and its peer
     * connections. A change does not say the call's socket is gone: see [isGone].
     */
    val changes: Flow<Unit>

    /**
     * The network a connection opened now goes over, which is the default one, to ask [isGone]
     * about later; null when it cannot be told.
     */
    fun current(): Any?

    /**
     * Whether [network], from [current], is no longer there, and with it every connection opened
     * over it. A device that gains or loses another network keeps the one a socket is on, and that
     * socket still works. True when it cannot be told.
     */
    fun isGone(network: Any): Boolean

    /**
     * Whether the device has a network now. With none, a reconnect or a rejoin can only fail, so
     * they wait for one rather than spend their tries. True when it cannot be told.
     */
    fun isOnline(): Boolean
}

/**
 * Waits until the device has a network, for [limitMs] at most, and returns whether it has one. It
 * looks every [NETWORK_POLL_MS]: a network that comes back is not always announced.
 */
internal suspend fun NetworkSignal.awaitOnline(limitMs: Long): Boolean {
    var waited = 0L
    while (!isOnline()) {
        if (waited >= limitMs) return false
        delay(NETWORK_POLL_MS)
        waited += NETWORK_POLL_MS
    }
    return true
}

internal const val NETWORK_POLL_MS: Long = 500

/** The call lost the SFU for longer than it can come back from by the way it was trying. */
internal class SfuLostTooLong(message: String) : IOException(message)

/**
 * No network changes are heard, and the device counts as online; the socket's health and ICE say.
 */
internal object NoNetworkSignal : NetworkSignal {
    override val changes: Flow<Unit> = emptyFlow()

    override fun current(): Any? = null

    override fun isGone(network: Any): Boolean = true

    override fun isOnline(): Boolean = true
}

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
