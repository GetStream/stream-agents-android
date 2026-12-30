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
import io.getstream.agents.android.voice.transport.SfuJoinException
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class FirstJoinRetryTest {
    private val stopped = MutableStateFlow(false)
    private var online = true
    private val network =
        object : NetworkSignal by NoNetworkSignal {
            override fun isOnline() = online
        }

    private suspend fun TestScope.retry(join: suspend (String?) -> Unit) =
        retryFirstJoin(network, stopped, { currentTime }, join)

    @Test
    fun `a join with no answer is tried three times, half a second then two apart`() = runTest {
        val at = mutableListOf<Long>()
        val last = IOException("3")
        val failure =
            assertFailsWith<IOException> {
                retry {
                    at += currentTime
                    throw if (at.size == 3) last else IOException("${at.size}")
                }
            }
        assertSame(last, failure)
        assertEquals(listOf(0L, 500L, 2_500L), at)
    }

    @Test
    fun `a refusal or a programming error stands at once`() = runTest {
        for (failure in listOf(SfuJoinException(403, null, "no"), IllegalStateException("bug"))) {
            var tries = 0
            assertFailsWith<Exception> {
                retry {
                    tries++
                    throw failure
                }
            }
            assertEquals(1, tries)
        }
    }

    @Test
    fun `it waits for a network, and tries that failed without one are not counted`() = runTest {
        online = false
        launch {
            delay(5_000)
            online = true
        }
        var tries = 0
        retry {
            assertTrue(currentTime >= 5_000)
            tries++
            if (tries <= 3) {
                online = false
                launch {
                    delay(1_000)
                    online = true
                }
                throw IOException("offline")
            }
        }
        assertEquals(4, tries)
    }

    @Test
    fun `no network and no answer both end after thirty seconds`() = runTest {
        online = false
        var tries = 0
        assertFailsWith<SfuJoinException> { retry { tries++ } }
        assertEquals(0, tries)
        assertEquals(30_000L, currentTime)
        online = true
        assertFailsWith<SfuJoinException> { retry { awaitCancellation() } }
        assertEquals(60_000L, currentTime)
    }

    @Test
    fun `stopping ends a wait without an error`() = runTest {
        online = false
        launch {
            delay(1_200)
            stopped.value = true
        }
        retry { error("joined after stopping") }
        assertEquals(1_200L, currentTime)
    }
}
