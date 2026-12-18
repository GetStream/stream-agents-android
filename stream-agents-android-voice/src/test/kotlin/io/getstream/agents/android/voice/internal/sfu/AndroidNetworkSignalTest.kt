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

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetwork
import org.robolectric.shadows.ShadowNetworkCapabilities

/** [AndroidNetworkSignal] on the platform's default network callback. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AndroidNetworkSignalTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val manager = app.getSystemService(ConnectivityManager::class.java)
    private val wifi: Network = ShadowNetwork.newInstance(101)
    private val mobile: Network = ShadowNetwork.newInstance(102)

    @Test
    fun everyNewDefaultNetworkIsAChangeAndASocketsNetworkIsGoneOnlyWhenItIs() = runBlocking {
        val heard = AtomicInteger()
        val before = shadowOf(manager).networkCallbacks.toSet()
        val signal = AndroidNetworkSignal(app)
        val listening =
            launch(Dispatchers.Default) { signal.changes.collect { heard.incrementAndGet() } }
        assertTrue(eventually { (shadowOf(manager).networkCallbacks - before).size == 1 })
        val callback = (shadowOf(manager).networkCallbacks - before).single()

        // Where the device is when the call starts.
        up(mobile)
        callback.onAvailable(mobile)
        delay(200)
        assertEquals(0, heard.get())

        // Wi-Fi comes back while mobile data still carries the call: a change, and the network
        // the call's socket is on is still there.
        up(wifi)
        callback.onAvailable(wifi)
        assertTrue(eventually { heard.get() == 1 })
        assertFalse(signal.isGone(mobile))

        // Wi-Fi goes again and the device is back on mobile data: a change, and a socket opened
        // over Wi-Fi is gone, while one that stayed on mobile data is not.
        down(wifi)
        callback.onAvailable(mobile)
        assertTrue(eventually { heard.get() == 2 })
        assertTrue(signal.isGone(wifi))
        assertFalse(signal.isGone(mobile))

        // No network at all, which is not a change, then one again, which is.
        down(mobile)
        callback.onLost(mobile)
        delay(200)
        assertEquals(2, heard.get())
        assertTrue(signal.isGone(mobile))
        up(mobile)
        callback.onAvailable(mobile)
        assertTrue(eventually { heard.get() == 3 })
        assertFalse(signal.isGone(mobile))

        listening.cancelAndJoin()
        assertTrue((shadowOf(manager).networkCallbacks - before).isEmpty())
    }

    private fun up(network: Network) {
        shadowOf(manager).setNetworkCapabilities(network, ShadowNetworkCapabilities.newInstance())
    }

    private fun down(network: Network) {
        shadowOf(manager).setNetworkCapabilities(network, null)
    }

    private suspend fun eventually(done: () -> Boolean): Boolean =
        withTimeoutOrNull(5_000) { while (!done()) delay(10) } != null
}
