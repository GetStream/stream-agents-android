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
import io.getstream.agents.android.core.Backend
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.StreamAgents
import io.getstream.agents.android.core.User
import io.getstream.agents.android.core.chatConnection
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.embeddedServer
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import java.net.UnknownHostException
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.json.JSONObject
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

private const val CONNECTION_OK =
    """{"type":"connection.ok","connection_id":"c1","me":{"id":"john","created_at":0,"updated_at":0,"role":"user","language":"en","blocked_user_ids":[],"teams":[],"custom":{}}}"""

/** What the Stream Chat socket subscribes to, as the first frame it sends says. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ChatProductsTest {
    private val auths = Channel<String>(Channel.UNLIMITED)

    private val chat =
        embeddedServer(CIO, port = 0, host = "127.0.0.1") {
                install(WebSockets)
                routing {
                    webSocket("/api/v2/connect") {
                        auths.send((incoming.receive() as Frame.Text).readText())
                        send(Frame.Text(CONNECTION_OK))
                        for (frame in incoming) Unit
                    }
                }
            }
            .start()

    private val port = runBlocking { chat.engine.resolvedConnectors().first().port }

    /** Sends Stream Chat's socket to [chat] instead. */
    private val toChat =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                val url = request.url.newBuilder().scheme("http").host("127.0.0.1").port(port)
                chain.proceed(request.newBuilder().url(url.build()).build())
            }
            .build()

    private var agents: StreamAgents? = null

    @After
    fun stop() {
        // Closed first, so a connect still pending is cancelled rather than waited for.
        agents?.close()
        agents?.let { runBlocking { it.disconnect() } }
        chat.stop(0, 0)
    }

    private fun connected(calls: Boolean): Pair<List<String>, Backend> = runBlocking {
        val backend = Backend(apiKey = "key", okHttpClient = toChat, calls = calls)
        val agents = StreamAgents(backend, RuntimeEnvironment.getApplication())
        this@ChatProductsTest.agents = agents
        agents.setUser(User("john"), "token")
        withTimeout(10.seconds) {
            agents.connect()
            backend.chatConnection(RuntimeEnvironment.getApplication()).connected()
        }
        val products =
            JSONObject(withTimeout(10.seconds) { auths.receive() }).getJSONArray("products")
        List(products.length()) { products.getString(it) } to backend
    }

    @Test
    fun `without calls the socket connects for chat alone, and names no call`() {
        val (products, backend) = connected(calls = false)

        assertEquals(listOf("chat"), products)
        assertNull(backend.coordinatorConnectionId())
    }

    @Test
    fun `with calls the socket connects for video too, and a call names it`() {
        val (products, backend) = connected(calls = true)

        assertEquals(listOf("chat", "video"), products)
        assertEquals("c1", backend.coordinatorConnectionId())
    }

    @Test
    fun `an unreachable Stream Chat is a transport failure`() {
        val offline =
            OkHttpClient.Builder()
                .addInterceptor { throw UnknownHostException("chat.stream-io-api.com") }
                .build()
        val agents =
            StreamAgents(
                Backend(apiKey = "key", okHttpClient = offline),
                RuntimeEnvironment.getApplication(),
            )
        this.agents = agents
        agents.setUser(User("john"), "token")

        assertFailsWith<AgentsException.Transport> {
            runBlocking { withTimeout(10.seconds) { agents.connect() } }
        }
    }
}
