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
import io.getstream.agents.android.core.ChannelMessage
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.until
import io.getstream.agents.android.core.wire
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/**
 * A socket the test opens, drops and sends frames over. [connect] opens it as the next connection,
 * `conn-2`, `conn-3`..., or fails with [refusal] while [refusals] are left.
 */
internal class FakeSocket : ChatSocket {
    val id = MutableStateFlow<String?>("conn-1")
    val down = MutableStateFlow(false)
    val connects = AtomicInteger()
    val refusals = AtomicInteger()
    @Volatile var refusal: Exception = IOException("no route")
    private val listeners = CopyOnWriteArrayList<(String) -> Unit>()
    var closed = false

    override val connectionId: StateFlow<String?>
        get() = id

    override val isDown: StateFlow<Boolean>
        get() = down

    override suspend fun connect() {
        connects.incrementAndGet()
        if (refusals.getAndUpdate { maxOf(0, it - 1) } > 0) throw refusal
        id.value = "conn-${connects.get() + 1}"
        down.value = false
    }

    /** Stream closing the socket, or its health check going unanswered. */
    fun drop() {
        id.value = null
        down.value = true
    }

    override fun listen(onFrame: (String) -> Unit): AutoCloseable {
        listeners += onFrame
        return AutoCloseable { listeners -= onFrame }
    }

    override suspend fun close() {
        closed = true
        id.value = null
        down.value = true
    }

    fun send(frame: String) = listeners.forEach { it(frame) }
}

/** Tokens `t1`, `t2`, ... a new one each time the one held is let go. */
internal class FakeTokens : ChatTokens {
    val expired = AtomicInteger()

    override suspend fun token(): String = "t${expired.get() + 1}"

    override fun expire() {
        expired.incrementAndGet()
    }
}

/** One request Stream Chat was sent, as the test reads it. */
private class Sent(request: HttpRequestData) {
    val path: String = request.url.encodedPath
    val connectionId: String? = request.url.parameters["connection_id"]
    val apiKey: String? = request.url.parameters["api_key"]
    val token: String? = request.headers["Authorization"]
    val authType: String? = request.headers["stream-auth-type"]
    val client: String? = request.headers["X-Stream-Client"]
    val body: JsonObject = wire.parseToJsonElement((request.body as TextContent).text).jsonObject
}

private fun assertNotNullMessage(json: String): ChatMessage =
    assertNotNull(chatMessage(wire.parseToJsonElement(json).jsonObject))

private fun message(
    id: String,
    text: String = id,
    updatedAt: String = "2026-12-10T10:00:00Z",
    extra: String = "",
    user: String = "a1",
    createdAt: String = "2026-12-10T09:00:00Z",
) =
    """{"id": "$id", "text": "$text", "user": {"id": "$user"},
        "created_at": "$createdAt", "updated_at": "$updatedAt"$extra}"""

private const val attachment = """, "attachments": [{"type": "image", "image_url": "https://x"}]"""

private fun page(vararg messages: String) =
    """{"channel": {"cid": "agent:c1"}, "messages": [${messages.joinToString()}]}"""

private fun event(type: String, message: String, cid: String = "agent:c1", extra: String = "") =
    """{"type": "$type", "cid": "$cid", "message": $message$extra}"""

class WatchedChannelTest {
    private val socket = FakeSocket()
    private val tokens = FakeTokens()
    private val sent = CopyOnWriteArrayList<Sent>()

    /** What Stream answers each request with; each test scripts it. */
    @Volatile
    private var answer: suspend (Sent) -> Pair<HttpStatusCode, String> = {
        HttpStatusCode.Created to page()
    }

    private val http =
        HttpClient(
            MockEngine { request ->
                val one = Sent(request)
                sent += one
                val (status, body) = answer(one)
                respond(body, status, headersOf("Content-Type", "application/json"))
            }
        )
    private val connectionScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val connection =
        ChatConnection(
            socket,
            tokens,
            http,
            apiKey = "key",
            client = "agents-test",
            connectionScope,
        )
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @AfterTest
    fun close() {
        scope.cancel()
        connectionScope.cancel()
        http.close()
    }

    private suspend fun watch(limit: Int = 3, wait: (Int) -> Long = { 50 }): WatchedChannel =
        WatchedChannel(ChannelId.of("agent:c1"), connection, scope, limit, wait).also { it.start() }

    private val WatchedChannel.texts: List<String>
        get() = messages.value.map(ChannelMessage::text)

    @Test
    fun `the channel is watched over the socket with its token and key, newest messages first read`() =
        runBlocking {
            answer = { HttpStatusCode.Created to page(message("m1"), message("m2")) }

            val channel = watch()

            val query = sent.single()
            assertEquals("/api/v2/chat/channels/agent/c1/query", query.path)
            assertEquals("conn-1", query.connectionId)
            assertEquals("key", query.apiKey)
            assertEquals("t1", query.token)
            assertEquals("jwt", query.authType)
            assertEquals("agents-test", query.client)
            assertEquals(
                """{"state":true,"watch":true,"messages":{"limit":3}}""",
                query.body.toString(),
            )
            assertEquals(listOf("m1", "m2"), channel.texts)
            // Fewer than a page: the channel's first message is loaded.
            assertTrue(channel.endOfOlder.value)
        }

    @Test
    fun `an update that arrives while the watch is answered is applied after it, not undone by it`() =
        runBlocking {
            answer = {
                socket.send(
                    event("message.updated", message("m1", "edited", "2026-12-10T10:00:05Z"))
                )
                HttpStatusCode.Created to page(message("m1", "first", "2026-12-10T10:00:01Z"))
            }

            val channel = watch()

            until { channel.texts == listOf("edited") }
        }

    @Test
    fun `an update older than what the watch read does not undo it, and later ones apply in order`() =
        runBlocking {
            answer = {
                HttpStatusCode.Created to page(message("m1", "read", "2026-12-10T10:00:05Z"))
            }
            val channel = watch()
            val updates = CopyOnWriteArrayList<String>()
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                channel.updates.collect { updates += it.text }
            }

            socket.send(event("message.updated", message("m1", "stale", "2026-12-10T10:00:01Z")))
            socket.send(event("message.updated", message("m1", "newer", "2026-12-10T10:00:09Z")))
            // After one that is newer, Stream's order is taken over the clock's.
            socket.send(event("message.updated", message("m1", "skewed", "2026-12-10T10:00:08Z")))

            until { channel.texts == listOf("skewed") }
            // Every update is handed on, the stale one too: each carries a window of thinking.
            until { updates == listOf("stale", "newer", "skewed") }
        }

    @Test
    fun `new, deleted and shadowed messages change what shows, and other channels' do not`() =
        runBlocking {
            answer = { HttpStatusCode.Created to page(message("m1"), message("m2")) }
            val channel = watch()

            socket.send(event("message.new", message("m3")))
            socket.send(event("message.new", message("m4"), cid = "agent:other"))
            socket.send(event("message.new", message("t1", extra = """, "parent_id": "m1"""")))
            socket.send(event("message.new", message("s1", extra = """, "shadowed": true""")))
            until { channel.texts == listOf("m1", "m2", "m3") }

            socket.send(
                event(
                    "message.deleted",
                    message("m2", extra = """, "deleted_at": "2026-12-10T10:01:00Z""""),
                )
            )
            socket.send(
                event("message.deleted", message("m3"), extra = """, "hard_delete": true""")
            )

            until { channel.messages.value.map { it.id } == listOf("m1", "m2") }
            assertNull(channel.messages.value[0].deletedAt)
            until { channel.messages.value[1].deletedAt != null }
        }

    @Test
    fun `older pages load before the oldest, until a short one says the channel's start is reached`() =
        runBlocking {
            answer = { HttpStatusCode.Created to page(message("m3"), message("m4")) }
            val channel = watch(limit = 2)
            assertFalse(channel.endOfOlder.value)

            answer = { HttpStatusCode.Created to page(message("m1"), message("m2")) }
            channel.loadOlder()
            assertEquals(listOf("m1", "m2", "m3", "m4"), channel.texts)
            assertFalse(channel.endOfOlder.value)

            answer = { HttpStatusCode.Created to page() }
            channel.loadOlder()
            assertTrue(channel.endOfOlder.value)
            assertFalse(channel.loadingOlder.value)

            val (first, second) = sent.drop(1)
            assertEquals(
                """{"state":true,"messages":{"limit":2,"id_lt":"m3"}}""",
                first.body.toString(),
            )
            assertEquals(
                "m1",
                second.body["messages"]?.jsonObject?.get("id_lt")?.toString()?.trim('"'),
            )
            // A page of older messages is read, not watched.
            assertNull(first.connectionId)

            channel.loadOlder()
            assertEquals(3, sent.size)
        }

    @Test
    fun `the channel is watched again over a socket that opens again, keeping what was loaded`() =
        runBlocking {
            answer = { HttpStatusCode.Created to page(message("m2"), message("m3")) }
            val channel = watch(limit = 2)
            answer = { HttpStatusCode.Created to page(message("m1")) }
            channel.loadOlder()

            socket.id.value = null
            answer = { HttpStatusCode.Created to page(message("m3"), message("m4")) }
            socket.id.value = "conn-2"

            until { channel.texts == listOf("m1", "m2", "m3", "m4") }
            assertEquals("conn-2", sent.last().connectionId)
            assertEquals(true, sent.last().body["watch"]?.toString()?.toBoolean())
        }

    @Test
    fun `a watch Stream fails is asked again, and one it refuses for good is not`() = runBlocking {
        answer = { HttpStatusCode.Created to page(message("m1")) }
        val channel = watch()
        val tries = AtomicInteger()
        answer = {
            if (tries.incrementAndGet() < 3) HttpStatusCode.ServiceUnavailable to "{}"
            else HttpStatusCode.Created to page(message("m1"), message("m2"))
        }

        socket.id.value = "conn-2"
        until { channel.texts == listOf("m1", "m2") }
        assertEquals(3, tries.get())

        answer = {
            tries.incrementAndGet()
            HttpStatusCode.Forbidden to """{"code": 17, "message": "not allowed"}"""
        }
        socket.id.value = "conn-3"
        until { tries.get() == 4 }
        Thread.sleep(300)
        assertEquals(4, tries.get())
    }

    @Test
    fun `a token Stream says expired is renewed once and the question asked again`() = runBlocking {
        answer = { one ->
            if (one.token == "t1")
                HttpStatusCode.Unauthorized to """{"code": 40, "message": "expired"}"""
            else HttpStatusCode.Created to page(message("m1"))
        }

        val channel = watch()

        assertEquals(listOf("t1", "t2"), sent.map { it.token })
        assertEquals(1, tokens.expired.get())
        assertEquals(listOf("m1"), channel.texts)
    }

    @Test
    fun `a token refused for good, or expired again, is not tried again`() = runBlocking {
        answer = {
            HttpStatusCode.Unauthorized to """{"code": 43, "message": "signature invalid"}"""
        }

        val failure = assertFailsWith<AgentsException.ChatFailed> { watch() }

        assertEquals(43, assertIs<ChatRefusal>(failure.cause).code)
        assertEquals(1, sent.size)
        assertEquals(0, tokens.expired.get())

        sent.clear()
        answer = { HttpStatusCode.Unauthorized to """{"code": 40, "message": "expired"}""" }
        assertFailsWith<AgentsException.ChatFailed> { watch() }
        assertEquals(2, sent.size)
    }

    @Test
    fun `a page that lands after signing out is dropped, and nothing more is read once signed out`() =
        runBlocking {
            answer = { HttpStatusCode.Created to page(message("m2"), message("m3")) }
            val channel = watch(limit = 2)
            val landed = CompletableDeferred<Unit>()
            answer = {
                landed.await()
                HttpStatusCode.Created to page(message("m1"))
            }

            val older = scope.async { channel.loadOlder() }
            until { sent.size == 2 }
            connection.close()
            landed.complete(Unit)

            assertFailsWith<AgentsException.ChatFailed> { older.await() }
            assertEquals(listOf("m2", "m3"), channel.texts)
            assertFailsWith<AgentsException.ChatFailed> { channel.loadOlder() }
            assertEquals(2, sent.size)
        }

    @Test
    fun `a channel read again that lands after signing out is dropped, and not asked again`() =
        runBlocking {
            answer = { HttpStatusCode.Created to page(message("m1")) }
            val channel = watch()
            val landed = CompletableDeferred<Unit>()
            answer = {
                landed.await()
                HttpStatusCode.Created to page(message("m9"))
            }

            socket.id.value = "conn-2"
            until { sent.size == 2 }
            connection.close()
            landed.complete(Unit)

            Thread.sleep(300)
            assertEquals(listOf("m1"), channel.texts)
            assertEquals(2, sent.size)
        }

    @Test
    fun `what arrives while the channel is read shows with the page, never after it`() =
        runBlocking {
            answer = {
                socket.send(event("message.new", message("m2")))
                HttpStatusCode.Created to page(message("m1"))
            }

            val channel = watch()

            assertEquals(listOf("m1", "m2"), channel.texts)
        }

    @Test
    fun `an answer that lists no messages leaves what is shown`() = runBlocking {
        answer = { HttpStatusCode.Created to page(message("m1")) }
        val channel = watch()
        answer = { HttpStatusCode.Created to """{"channel": {"cid": "agent:c1"}}""" }

        socket.id.value = "conn-2"

        until { sent.size >= 2 }
        Thread.sleep(200)
        assertEquals(listOf("m1"), channel.texts)
    }

    @Test
    fun `a user's messages deleted at once are marked deleted, or go when deleted for good`() =
        runBlocking {
            answer = {
                HttpStatusCode.Created to
                    page(
                        message("m1"),
                        message("m2", user = "u2", extra = attachment),
                        message("m3", user = "u2"),
                    )
            }
            val channel = watch()

            // With no channel named, it is about every channel.
            socket.send(
                """{"type": "user.messages.deleted", "user": {"id": "u2"},
                    "created_at": "2026-12-10T11:00:00Z"}"""
            )
            until {
                channel.messages.value.map { it.deletedAt != null } == listOf(false, true, true)
            }
            assertEquals(emptyList(), channel.messages.value[1].attachments)

            socket.send(
                """{"type": "user.messages.deleted", "cid": "agent:c1", "user": {"id": "u2"},
                    "hard_delete": true}"""
            )
            until { channel.texts == listOf("m1") }
        }

    @Test
    fun `a restored message comes back where it was written, when that is among those loaded`() =
        runBlocking {
            answer = {
                HttpStatusCode.Created to
                    page(
                        message("m1", createdAt = "2026-12-10T09:01:00Z"),
                        message("m2", createdAt = "2026-12-10T09:02:00Z"),
                    )
            }
            val channel = watch()
            socket.send(
                event(
                    "message.deleted",
                    message("m1", createdAt = "2026-12-10T09:01:00Z"),
                    extra = """, "hard_delete": true""",
                )
            )
            until { channel.texts == listOf("m2") }

            socket.send(
                event(
                    "message.undeleted",
                    message(
                        "m1",
                        "back",
                        "2026-12-10T10:00:09Z",
                        createdAt = "2026-12-10T09:01:00Z",
                    ),
                )
            )

            until { channel.texts == listOf("back", "m2") }
        }

    @Test
    fun `a restored message from before those loaded waits for its page`() = runBlocking {
        answer = {
            HttpStatusCode.Created to
                page(
                    message("m2", createdAt = "2026-12-10T09:02:00Z"),
                    message("m3", createdAt = "2026-12-10T09:03:00Z"),
                )
        }
        val channel = watch(limit = 2)

        socket.send(event("message.undeleted", message("m1", createdAt = "2026-12-10T09:01:00Z")))
        socket.send(event("message.new", message("m4", createdAt = "2026-12-10T09:04:00Z")))

        until { channel.texts == listOf("m2", "m3", "m4") }
    }

    @Test
    fun `a deleted channel takes in nothing more and is never read again`() = runBlocking {
        answer = { HttpStatusCode.Created to page(message("m1")) }
        val channel = watch()

        socket.send("""{"type": "channel.deleted", "cid": "agent:c1", "channel": {}}""")
        socket.send(event("message.new", message("m2")))
        socket.id.value = "conn-2"
        Thread.sleep(300)
        assertEquals(listOf("m1"), channel.texts)
        assertEquals(1, sent.size)

        // Nor is it stopped being watched: there is nothing left to watch.
        scope.cancel()
        Thread.sleep(200)
        assertEquals(1, sent.size)
    }

    @Test
    fun `a channel the user was removed from takes in nothing more`() = runBlocking {
        answer = { HttpStatusCode.Created to page(message("m1")) }
        val channel = watch()

        socket.send("""{"type": "notification.removed_from_channel", "cid": "agent:c1"}""")
        socket.send(event("message.new", message("m2")))
        socket.id.value = "conn-2"

        Thread.sleep(300)
        assertEquals(listOf("m1"), channel.texts)
        assertEquals(1, sent.size)
    }

    @Test
    fun `the last channel following a channel to go stops watching it`() = runBlocking {
        answer = { HttpStatusCode.Created to page(message("m1")) }
        val other = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        watch()
        WatchedChannel(ChannelId.of("agent:c1"), connection, other, 3).start()

        other.cancel()
        Thread.sleep(200)
        assertTrue(sent.none { it.path.endsWith("/stop-watching") })

        scope.cancel()
        until { sent.any { it.path.endsWith("/stop-watching") } }
        val stop = sent.single { it.path.endsWith("/stop-watching") }
        assertEquals("/api/v2/chat/channels/agent/c1/stop-watching", stop.path)
        assertEquals("conn-1", stop.connectionId)
    }

    @Test
    fun `a channel truncated with no time starts over and is read again`() = runBlocking {
        answer = { HttpStatusCode.Created to page(message("m1"), message("m2")) }
        val channel = watch()

        answer = { HttpStatusCode.Created to page(message("m9")) }
        socket.send("""{"type": "channel.truncated", "cid": "agent:c1", "channel": {}}""")

        until { channel.texts == listOf("m9") }
        assertEquals(2, sent.size)
    }

    @Test
    fun `a channel truncated at a time lets go of what was written before it`() {
        val held = ChannelMessages()
        held.loadLatest(
            listOf(
                    """{"id": "old", "created_at": "2026-12-10T09:00:00Z"}""",
                    """{"id": "new", "created_at": "2026-12-10T11:00:00Z"}""",
                )
                .map { assertNotNullMessage(it) },
            limit = 5,
        )

        held.truncate(
            assertNotNull(
                    ChatEvent.of(
                        """{"type": "channel.truncated", "cid": "agent:c1",
                            "channel": {"truncated_at": "2026-12-10T10:00:00Z"}}"""
                    )
                )
                .truncatedAt
        )

        assertEquals(listOf("new"), held.shown.map { it.id })
        assertTrue(held.endOfOlder)
        held.truncate(null)
        assertEquals(emptyList(), held.shown)
    }

    @Test
    fun `a channel id that is not type and id is refused before anything is sent`() {
        assertFailsWith<AgentsException.Configuration> { ChannelId.of("conversation-1") }
        assertFailsWith<AgentsException.Configuration> { ChannelId.of("agent:") }
    }
}
