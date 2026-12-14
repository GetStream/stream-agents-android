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

package io.getstream.agents.android.core.chat

import io.getstream.agents.android.core.AgentsException
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.until
import io.getstream.android.core.api.log.StreamLogger
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class ChatConnectionTest {
    private val socket = FakeSocket()
    private val connectionIds = CopyOnWriteArrayList<String?>()
    private val waits = CopyOnWriteArrayList<Long>()

    @Volatile private var foreground = true

    private val http =
        HttpClient(
            MockEngine { request ->
                connectionIds += request.url.parameters["connection_id"]
                respond(
                    """{"messages": [{"id": "m-${connectionIds.size}", "text": "read ${connectionIds.size}"}]}""",
                    HttpStatusCode.Created,
                    headersOf("Content-Type", "application/json"),
                )
            }
        )
    private val connectionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connection =
        ChatConnection(
            socket,
            FakeTokens(),
            http,
            apiKey = "key",
            client = "agents-test",
            scope = connectionScope,
            mayConnect = { foreground },
            pause = { waits += it },
            jitter = { it },
        )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @AfterTest
    fun close() {
        scope.cancel()
        connectionScope.cancel()
        http.close()
    }

    @Test
    fun `a socket Stream closed is opened again after a wait, and the channel read again over it`() =
        runBlocking {
            val channel = WatchedChannel(ChannelId.of("agent:c1"), connection, scope, 25)
            channel.start()

            socket.drop()

            until { connectionIds.toList() == listOf("conn-1", "conn-2") }
            assertEquals(listOf(1_000L), waits.toList())
            until { channel.messages.value.map { it.text } == listOf("read 2") }
        }

    @Test
    fun `each failed attempt waits longer than the last`() = runBlocking {
        socket.refusals.set(3)

        socket.drop()

        until { !socket.down.value }
        assertEquals(4, socket.connects.get())
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 8_000L), waits.toList())
    }

    @Test
    fun `a socket Stream refused for good is not opened again, and a channel waiting is told why`() =
        runBlocking {
            socket.refusal = AgentsException.ChatFailed("refused", ChatRefusal(403, 17, "no"))
            socket.refusals.set(1_000)

            socket.drop()

            until { socket.connects.get() == 1 }
            Thread.sleep(300)
            assertEquals(1, socket.connects.get())
            val failure =
                assertFailsWith<AgentsException.ChatFailed> {
                    withTimeout(2_000) {
                        WatchedChannel(ChannelId.of("agent:c1"), connection, scope, 25).start()
                    }
                }
            // Rethrown across coroutines, the refusal can be a cause or two down.
            val refusal =
                generateSequence<Throwable>(failure) { it.cause }.filterIsInstance<ChatRefusal>()
            assertEquals(403, refusal.first().status)

            // Opened some other way, as when the app comes back, it is opened again here after.
            socket.refusals.set(0)
            socket.id.value = "conn-9"
            socket.down.value = false
            until { connection.connectionId.value == "conn-9" }
            socket.drop()
            until { socket.connects.get() == 2 && !socket.down.value }
        }

    @Test
    fun `a rate limit or an expired token is waited out, not taken as a refusal for good`() =
        runBlocking {
            socket.refusal = AgentsException.ChatFailed("busy", ChatRefusal(429, 9, "slow down"))
            socket.refusals.set(1)
            socket.drop()
            until { socket.connects.get() == 2 && !socket.down.value }

            socket.refusal = AgentsException.ChatFailed("expired", ChatRefusal(401, 40, "expired"))
            socket.refusals.set(1)
            socket.drop()
            until { socket.connects.get() == 4 && !socket.down.value }
        }

    @Test
    fun `a socket closed here, as on signing out, is not opened again`() = runBlocking {
        connection.close()

        Thread.sleep(300)
        assertEquals(0, socket.connects.get())
    }

    @Test
    fun `a socket that went down in the background or offline is left to come back with the app`() =
        runBlocking {
            foreground = false

            socket.drop()

            Thread.sleep(300)
            assertEquals(0, socket.connects.get())
        }

    @Test
    fun `core's lines below a warning are never written, nor even put into words`() {
        val written = CopyOnWriteArrayList<String>()
        val log = CoreLog { written += it }.taggedLogger("SCSocketSession")

        log.v { error("a frame below a warning was put into words") }
        log.d { error("a frame below a warning was put into words") }
        log.i { error("a frame below a warning was put into words") }
        log.w { "the socket is slow" }
        log.log(StreamLogger.LogLevel.Error, IOException("chat.stream-io-api.com:443")) {
            "the socket failed"
        }

        assertEquals(
            listOf(
                "Stream Chat: the socket is slow",
                "Stream Chat: the socket failed (IOException)",
            ),
            written.toList(),
        )
    }
}
