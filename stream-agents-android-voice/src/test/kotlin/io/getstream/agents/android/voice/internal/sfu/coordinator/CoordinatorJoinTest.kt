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

package io.getstream.agents.android.voice.internal.sfu.coordinator

import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.Arrived
import io.getstream.agents.android.voice.Reply
import io.getstream.agents.android.voice.transport.IceServerDto
import io.getstream.agents.android.voice.transport.SfuJoinException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.OkHttpClient

class CoordinatorJoinTest {
    private val fake = FakeCoordinator()

    /** The tokens the join asked for, by the refused token it passed: null for the first. */
    private val asked = CopyOnWriteArrayList<String?>()

    /** Join answers, in order, after which every join is answered with [FakeCoordinator.joined]. */
    private val joinReplies = java.util.concurrent.ConcurrentLinkedQueue<Reply>()

    init {
        fake.answer = { arrived ->
            when {
                arrived.method == "HEAD" ->
                    Reply(200, headers = mapOf("X-Amz-Cf-Pop" to "AMS58-P4"))
                arrived.path.endsWith("/join") ->
                    joinReplies.poll() ?: Reply(200, FakeCoordinator.joined())
                else -> Reply(404, FakeCoordinator.refused(404, 16, "no such route"))
            }
        }
    }

    @AfterTest
    fun close() {
        fake.close()
    }

    private fun coordinator(
        http: OkHttpClient = fake.client,
        baseUrl: String = "https://video.stream-io-api.com",
        location: LocationHint = LocationHint(fake.client),
    ) =
        RestCoordinatorJoin(
            http = http,
            apiKey = "key-1",
            token = { refused ->
                asked += refused
                "user-token-${asked.size}"
            },
            clientHeader = CLIENT,
            location = location,
            baseUrl = baseUrl,
        )

    private fun <T> within(block: suspend () -> T): T = runBlocking {
        withTimeout(20.seconds) { block() }
    }

    @Test
    fun `a join posts create and location with the raw token and the long client header`() {
        val credentials = within {
            coordinator().join("default", "abc", create = true, connectionId = "conn-1")
        }

        val join = fake.joins().single()
        assertEquals("POST", join.method)
        assertEquals("/video/call/default/abc/join", join.path)
        assertEquals(listOf("key-1"), join.query["api_key"])
        assertEquals(listOf("conn-1"), join.query["connection_id"])
        assertEquals("user-token-1", join.header("Authorization"))
        assertEquals("jwt", join.header("stream-auth-type"))
        assertEquals(CLIENT, join.header("X-Stream-Client"))
        val body = Json.parseToJsonElement(join.body).jsonObject
        assertEquals(setOf("create", "location"), body.keys)
        assertTrue(body.getValue("create").jsonPrimitive.boolean)
        assertEquals("AMS", body.getValue("location").jsonPrimitive.content)
        assertEquals("video.stream-io-api.com", fake.hosts.last())
        assertEquals(listOf<String?>(null), asked)

        assertEquals("https://sfu-a1.stream-io-video.com/twirp", credentials.sfuUrl)
        assertEquals("wss://sfu-a1.stream-io-video.com/ws", credentials.wsEndpoint)
        assertEquals("sfu-a1.stream-io-video.com", credentials.edgeName)
        assertEquals("sfu-token-1", credentials.token)
        // The server with no URL is skipped.
        assertEquals(
            listOf(IceServerDto(listOf("turn:turn.stream-io-api.com:3478"), "u1", "p1")),
            credentials.iceServers,
        )
    }

    @Test
    fun `no connection id leaves the parameter out`() {
        within { coordinator().join("default", "abc", create = false, connectionId = null) }

        val join = fake.joins().single()
        assertFalse("connection_id" in join.query)
        assertFalse(
            Json.parseToJsonElement(join.body).jsonObject.getValue("create").jsonPrimitive.boolean
        )
    }

    @Test
    fun `a call id is one path segment`() {
        within { coordinator().join("agent", "a/b?c", create = false, connectionId = null) }

        assertEquals("/video/call/agent/a%2Fb%3Fc/join", fake.joins().single().path)
    }

    @Test
    fun `an expired token is renewed once and the join tried again`() {
        joinReplies += Reply(401, FakeCoordinator.refused(401, 40, "token is expired"))

        val credentials = within {
            coordinator()
                .join(
                    callType = "default",
                    callId = "abc",
                    create = false,
                    connectionId = null,
                    migratingFrom = "edge-a",
                )
        }

        for (request in fake.joins()) {
            val body = Json.parseToJsonElement(request.body).jsonObject
            assertEquals(JsonPrimitive("edge-a"), body["migrating_from"])
        }
        assertEquals("sfu-token-1", credentials.token)
        assertEquals(listOf(null, "user-token-1"), asked)
        assertEquals(
            listOf("user-token-1", "user-token-2"),
            fake.joins().map { it.header("Authorization") },
        )
    }

    @Test
    fun `code 40 renews the token whatever the status`() {
        joinReplies += Reply(400, FakeCoordinator.refused(400, 40, "token is expired"))

        within { coordinator().join("default", "abc", create = false, connectionId = null) }

        assertEquals(2, fake.joins().size)
        assertEquals(listOf(null, "user-token-1"), asked)
    }

    @Test
    fun `a second refusal of the token stands`() {
        joinReplies += Reply(401, FakeCoordinator.refused(401, 40, "token is expired"))
        joinReplies += Reply(401, FakeCoordinator.refused(401, 40, "token is expired"))

        val e =
            assertFailsWith<SfuJoinException> {
                within { coordinator().join("default", "abc", create = false, connectionId = null) }
            }

        assertEquals(401, e.httpStatus)
        assertFalse(e.isRetryable)
        assertEquals(40, e.code)
        assertEquals(2, fake.joins().size)
        assertEquals(2, asked.size)
    }

    @Test
    fun `a server error is tried three times in all`() {
        repeat(3) { joinReplies += Reply(503, FakeCoordinator.refused(503, -1, "unavailable")) }

        val e =
            assertFailsWith<SfuJoinException> {
                within { coordinator().join("default", "abc", create = false, connectionId = null) }
            }

        assertEquals(503, e.httpStatus)
        assertTrue(e.isRetryable)
        assertEquals(3, fake.joins().size)
        // A server error is not the token's fault.
        assertEquals(listOf<String?>(null), asked)
    }

    @Test
    fun `a server error then an answer joins`() {
        joinReplies += Reply(500, "not json")

        val credentials = within {
            coordinator().join("default", "abc", create = false, connectionId = null)
        }

        assertEquals("sfu-token-1", credentials.token)
        assertEquals(2, fake.joins().size)
    }

    @Test
    fun `any other refusal stands at once`() {
        joinReplies +=
            Reply(403, FakeCoordinator.refused(403, 17, "User 'x' is not allowed to join"))

        val e =
            assertFailsWith<SfuJoinException> {
                within { coordinator().join("default", "abc", create = false, connectionId = null) }
            }

        assertEquals(403, e.httpStatus)
        assertFalse(e.isRetryable)
        assertEquals(17, e.code)
        assertEquals(1, fake.joins().size)
        assertTrue("not allowed" in e.message.orEmpty())
    }

    @Test
    fun `an answer without credentials is unreadable`() {
        joinReplies += Reply(200, """{"call":{},"credentials":{"server":{"url":"u"}}}""")

        val e =
            assertFailsWith<SfuJoinException> {
                within { coordinator().join("default", "abc", create = false, connectionId = null) }
            }

        assertEquals(200, e.httpStatus)
        assertNull(e.code)
        assertEquals(1, fake.joins().size)
    }

    @Test
    fun `cancelling while reading a stalled body closes the connection`() = runBlocking {
        val reading = CompletableDeferred<Unit>()
        val listener =
            object : EventListener() {
                override fun responseBodyStart(call: Call) {
                    reading.complete(Unit)
                }
            }
        val http = OkHttpClient.Builder().eventListener(listener).build()
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { server ->
            server.soTimeout = 5000
            val base = "http://127.0.0.1:${server.localPort}"
            val joining = launch {
                coordinator(http, base).join("agent", "abc", create = false, connectionId = null)
            }
            withContext(Dispatchers.IO) {
                server.accept().use { socket ->
                    socket.soTimeout = 5000
                    val input = socket.getInputStream()
                    val reader = input.bufferedReader()
                    val headers =
                        generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }
                    val length =
                        headers.toList().single {
                            it.startsWith("Content-Length:", ignoreCase = true)
                        }
                    repeat(length.substringAfter(':').trim().toInt()) { reader.read() }
                    val response =
                        listOf("HTTP/1.1 200 OK", "Content-Length: 100", "", "{")
                            .joinToString("\r\n")
                    socket.getOutputStream().write(response.toByteArray())
                    withTimeout(3.seconds) { reading.await() }
                    withTimeout(2.seconds) { joining.cancelAndJoin() }
                    assertEquals(-1, input.read())
                }
            }
        }
    }

    @Test
    fun `no answer at all is tried three times and says no host`() {
        val gone = ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }

        val e =
            assertFailsWith<SfuJoinException> {
                within {
                    coordinator(http = OkHttpClient(), baseUrl = "http://127.0.0.1:$gone")
                        .join("default", "abc", create = false, connectionId = null)
                }
            }

        assertNull(e.httpStatus)
        assertTrue(e.cause is java.io.IOException)
        assertTrue(e.isRetryable)
        assertFalse("127.0.0.1" in e.message.orEmpty())
        assertFalse("$gone" in e.message.orEmpty())
    }

    @Test
    fun `credentials never print the token or a TURN password`() {
        val credentials = within {
            coordinator().join("default", "abc", create = false, connectionId = null)
        }

        val shown = credentials.toString()
        assertFalse("sfu-token-1" in shown)
        assertFalse("p1" in credentials.iceServers.single().toString())
        assertTrue("[redacted]" in shown)
        assertTrue("sfu-a1.stream-io-video.com" in shown)
    }

    @Test
    fun `a refusal names no token`() {
        joinReplies += Reply(403, FakeCoordinator.refused(403, 17, "forbidden"))

        val e =
            assertFailsWith<SfuJoinException> {
                within { coordinator().join("default", "abc", create = false, connectionId = null) }
            }

        assertFalse("user-token" in e.message.orEmpty())
        assertFalse("key-1" in e.message.orEmpty())
    }

    @Test
    fun `the location is the first three letters of the edge and is kept`() {
        val hint = LocationHint(fake.client)

        val first = within { hint.get() }
        val second = within { hint.get() }

        assertEquals("AMS", first)
        assertEquals("AMS", second)
        val heads = fake.requests.filter { it.method == "HEAD" }
        assertEquals(1, heads.size)
        assertEquals("/", heads.single().path)
        assertEquals(listOf("hint.stream-io-video.com"), fake.hosts)
        assertNull(heads.single().header("Authorization"))
    }

    @Test
    fun `an answer without the header is missing-location`() {
        fake.answer = { Reply(200) }
        val hint = LocationHint(fake.client)

        assertEquals("missing-location", within { hint.get() })
        assertEquals("missing-location", within { hint.get() })
        assertEquals(1, fake.requests.size)
    }

    @Test
    fun `no hint after three tries is missing-location and asked again next time`() {
        fake.answer = { Reply(503) }
        val hint = LocationHint(fake.client)

        assertEquals("missing-location", within { hint.get() })
        assertEquals(3, fake.requests.size)

        fake.answer = { Reply(200, headers = mapOf("X-Amz-Cf-Pop" to "FRA56-P1")) }
        assertEquals("FRA", within { hint.get() })
        assertEquals(4, fake.requests.size)
    }

    @Test
    fun `a join without a hint still joins`() {
        val answerJoins = fake.answer
        fake.answer = { arrived: Arrived ->
            if (arrived.method == "HEAD") Reply(500) else answerJoins(arrived)
        }

        within { coordinator().join("default", "abc", create = false, connectionId = null) }

        val body = Json.parseToJsonElement(fake.joins().single().body).jsonObject
        assertEquals("missing-location", body.getValue("location").jsonPrimitive.content)
    }

    @Test
    fun `join retryability treats only network failures and 5xx as retryable`() {
        assertFalse(SfuJoinException(302, null, "redirect").isRetryable)
        assertFalse(SfuJoinException(200, null, "bad").isRetryable)
        assertFalse(SfuJoinException(403, 17, "forbidden").isRetryable)
        assertTrue(SfuJoinException(500, null, "err").isRetryable)
        assertTrue(SfuJoinException(null, null, "io").isRetryable)
    }

    private companion object {
        const val CLIENT =
            "stream-agents-android-v0.9.3|os=Android 14|api_version=34|device_model=Google Pixel 7"
    }
}
