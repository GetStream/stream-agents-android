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

import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.transport.NetworkSignal
import io.getstream.agents.android.voice.transport.awaitOnline
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class NetworkSignalTest {
    /** Online from the [onlineFrom]th look on. */
    private class Scripted(private val onlineFrom: Int) : NetworkSignal {
        var looks = 0

        override val changes: Flow<Unit> = emptyFlow()

        override fun current(): Any? = null

        override fun isGone(network: Any): Boolean = true

        override fun isOnline(): Boolean = ++looks >= onlineFrom
    }

    @Test
    fun `a device that is online is not waited for`() = runTest {
        assertTrue(Scripted(onlineFrom = 1).awaitOnline(limitMs = 0))
        assertEquals(0, currentTime)
    }

    @Test
    fun `a network that comes back within the limit is waited for`() = runTest {
        assertTrue(Scripted(onlineFrom = 4).awaitOnline(limitMs = 30_000))
        assertEquals(3 * NetworkSignal.POLL_MS, currentTime)
    }

    @Test
    fun `no network within the limit is given up on`() = runTest {
        assertFalse(Scripted(onlineFrom = Int.MAX_VALUE).awaitOnline(limitMs = 2_000))
        assertEquals(2_000, currentTime)
    }

    @Test
    fun `with no limit a device that is offline is not waited for`() = runTest {
        assertFalse(Scripted(onlineFrom = 2).awaitOnline(limitMs = 0))
        assertEquals(0, currentTime)
    }
}
