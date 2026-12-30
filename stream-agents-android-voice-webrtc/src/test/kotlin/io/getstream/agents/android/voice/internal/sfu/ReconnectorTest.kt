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

import io.getstream.agents.android.voice.internal.sfu.proto.models.WebsocketReconnectStrategy
import io.getstream.agents.android.voice.internal.sfu.socket.SfuDisconnect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ReconnectorTest {
    private val reconnector = Reconnector()

    @Test
    fun `a socket closed here is not reconnected`() {
        assertNull(reconnector.onDisconnect(SfuDisconnect.ByUs))
    }

    @Test
    fun `a lost or unhealthy socket reconnects fast`() {
        listOf(
                SfuDisconnect.Unhealthy,
                SfuDisconnect.JoinTimeout,
                SfuDisconnect.Transport(null, 1006),
                SfuDisconnect.Transport(java.io.IOException("gone"), null),
            )
            .forEach { assertEquals(Reconnector.Decision.Fast, reconnector.onDisconnect(it)) }
    }

    @Test
    fun `the SFU's strategy decides between fast, rejoin and the end, unspecified being fast`() {
        val expected =
            mapOf(
                WebsocketReconnectStrategy.WEBSOCKET_RECONNECT_STRATEGY_UNSPECIFIED to
                    Reconnector.Decision.Fast,
                WebsocketReconnectStrategy.WEBSOCKET_RECONNECT_STRATEGY_FAST to
                    Reconnector.Decision.Fast,
                WebsocketReconnectStrategy.WEBSOCKET_RECONNECT_STRATEGY_REJOIN to
                    Reconnector.Decision.Rejoin,
                WebsocketReconnectStrategy.WEBSOCKET_RECONNECT_STRATEGY_MIGRATE to
                    Reconnector.Decision.Rejoin,
                WebsocketReconnectStrategy.WEBSOCKET_RECONNECT_STRATEGY_DISCONNECT to
                    Reconnector.Decision.End,
            )
        expected.forEach { (strategy, decision) ->
            assertEquals(decision, reconnector.onDisconnect(SfuDisconnect.Refused(strategy, null)))
        }
    }

    @Test
    fun `three failures within 30 s ask for a rejoin`() {
        assertEquals(Reconnector.Decision.Fast, reconnector.failed(0))
        assertEquals(Reconnector.Decision.Fast, reconnector.failed(10_000))
        assertEquals(Reconnector.Decision.Rejoin, reconnector.failed(29_000))
    }

    @Test
    fun `failures older than 30 s are forgotten`() {
        assertEquals(Reconnector.Decision.Fast, reconnector.failed(0))
        assertEquals(Reconnector.Decision.Fast, reconnector.failed(20_000))
        assertEquals(Reconnector.Decision.Fast, reconnector.failed(40_000))
        assertEquals(Reconnector.Decision.Rejoin, reconnector.failed(45_000))
    }

    @Test
    fun `waits grow from 2 s and attempts are counted`() {
        reconnector.failed(0)
        assertEquals(2_000, reconnector.waitMs())
        reconnector.failed(1)
        assertEquals(4_000, reconnector.waitMs())
        assertEquals(1, reconnector.started())
        assertEquals(2, reconnector.started())
        assertEquals(2, reconnector.attempts)
    }
}
