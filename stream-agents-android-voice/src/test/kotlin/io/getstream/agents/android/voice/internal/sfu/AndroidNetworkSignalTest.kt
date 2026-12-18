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
    fun aNewDefaultNetworkIsAChangeOnlyWhenTheOneBeforeItIsGone() = runBlocking {
        val heard = AtomicInteger()
        val before = shadowOf(manager).networkCallbacks.toSet()
        val listening =
            launch(Dispatchers.Default) {
                AndroidNetworkSignal(app).changes.collect { heard.incrementAndGet() }
            }
        assertTrue(eventually { (shadowOf(manager).networkCallbacks - before).size == 1 })
        val callback = (shadowOf(manager).networkCallbacks - before).single()

        // Where the device is when the call starts.
        up(mobile)
        callback.onAvailable(mobile)
        // Wi-Fi comes back while mobile data still carries the call.
        up(wifi)
        callback.onAvailable(wifi)
        delay(200)
        assertEquals(0, heard.get())

        // Wi-Fi is gone, and the device moved to mobile data.
        down(wifi)
        callback.onAvailable(mobile)
        assertTrue(eventually { heard.get() == 1 })

        // No network at all, then one again.
        down(mobile)
        callback.onLost(mobile)
        delay(200)
        assertEquals(1, heard.get())
        up(mobile)
        callback.onAvailable(mobile)
        assertTrue(eventually { heard.get() == 2 })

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
