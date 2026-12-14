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

package io.getstream.agents.android.core.chat

import io.getstream.agents.android.core.AgentsException
import io.getstream.agents.android.core.described
import io.getstream.agents.android.core.warn
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.URLBuilder
import io.ktor.http.appendPathSegments
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject

/** The socket a Stream Chat connection reads events from. */
internal interface ChatSocket {
    /**
     * The socket's connection id while it is connected, a new one each time it opens, else null.
     */
    val connectionId: StateFlow<String?>

    /** Whether the socket is closed and nothing is opening it again. */
    val isDown: StateFlow<Boolean>

    /**
     * Opens the socket again. Throws what it failed with: [AgentsException.ChatFailed], whose cause
     * is a [ChatRefusal], when Stream refused it.
     */
    suspend fun connect()

    /** Calls [onFrame] with every product event the socket reads, as its JSON text. */
    fun listen(onFrame: (String) -> Unit): AutoCloseable

    /** Closes the socket for good. */
    suspend fun close()
}

/** The token a Stream Chat connection sends, the one its socket holds. */
internal interface ChatTokens {
    /** The token held, asked for when none is. */
    suspend fun token(): String

    /** Lets the token held go, as Stream said it expired: the next [token] asks for a new one. */
    fun expire()
}

/**
 * The one connection to Stream Chat a user's sessions share: its socket's events, and requests
 * about a channel sent with the socket's token.
 *
 * The last channel following a channel to go stops watching it, so Stream stops sending its events;
 * a channel watched again over the same socket waits for that to be taken first.
 *
 * A socket that went down without [close], as when Stream closed it or stopped answering its health
 * checks, is opened again while [mayConnect] says the app is in the foreground with a network, each
 * attempt after a wait of 1 s doubling to 25 s, cut to a random point in its second half, and
 * started over once a socket stayed open 10 s. In the background or offline it is left down:
 * Stream's Android core opens it again when the app comes back or the network does. Each channel is
 * watched again, and read again, over the socket that opens, since Stream does not send what it
 * missed. A socket Stream refused for good, as a 4xx other than an expired token or a rate limit
 * says, is not opened again here until it opens some other way, and [connected] throws why.
 */
internal class ChatConnection(
    private val socket: ChatSocket,
    private val tokens: ChatTokens,
    private val http: HttpClient,
    private val apiKey: String,
    /** What `X-Stream-Client` says this SDK is. */
    private val client: String,
    /**
     * Where the socket is opened again and a `stop-watching` sent from, which outlives the channel
     * that left. Cancelled by [close].
     */
    private val scope: CoroutineScope,
    private val baseUrl: String = CHAT_URL,
    /**
     * Whether the app is in the foreground with a network, so a socket opened now can stay open.
     */
    private val mayConnect: () -> Boolean = { true },
    /** Waits [millis] before the next attempt to open the socket. */
    private val pause: suspend (millis: Long) -> Unit = { delay(it) },
    /** A point in the second half of a wait of [millis]. */
    private val jitter: (millis: Long) -> Long = { it / 2 + Random.nextLong(it / 2 + 1) },
) {
    @Volatile private var closing = false

    /** Whether [close] was called, as on signing out: nothing more is asked of Stream. */
    val isClosed: Boolean
        get() = closing

    private val listeners = CopyOnWriteArrayList<(ChatEvent) -> Unit>()
    private val reading: AutoCloseable =
        socket.listen { raw ->
            val event = ChatEvent.of(raw) ?: return@listen
            for (listener in listeners) listener(event)
        }
    private val following = HashMap<String, Int>()
    /** A `stop-watching` on its way, by channel, with the socket it was sent over. */
    private val stopping = HashMap<String, Pair<String, Job>>()

    /** Attempts to open the socket since it last stayed open [STEADY] or more. */
    private var attempts = 0

    /** Why Stream refused the socket for good, until it opens again. */
    private val refused = MutableStateFlow<AgentsException?>(null)

    init {
        scope.launch {
            socket.isDown.collectLatest { down ->
                if (down) {
                    if (refused.value == null) reopen()
                } else {
                    refused.value = null
                    delay(STEADY)
                    attempts = 0
                }
            }
        }
    }

    /**
     * Opens the socket again until it opens, [close] is called, or the app is in the background or
     * offline. Cancelled as soon as the socket is no longer down, whoever opened it. Each attempt
     * waits first, longer the more were made since the socket last stayed open, so a socket Stream
     * takes and closes at once is opened less and less often.
     */
    private suspend fun reopen() {
        while (!closing && mayConnect()) {
            pause(jitter(minOf(MAX_WAIT, FIRST_WAIT shl minOf(attempts, 5))))
            if (closing || !mayConnect()) return
            attempts++
            try {
                socket.connect()
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e is AgentsException && refusedForGood(e)) {
                    warn(
                        "Stream Chat refused the socket, so it is not opened again (${described(e)})"
                    )
                    refused.value = e
                    return
                }
                warn("the Stream Chat socket could not be opened again (${described(e)})")
            }
        }
    }

    /**
     * Whether Stream refused the socket in a way opening it again cannot change: a 4xx other than
     * an expired token, which a new one gets past, or a rate limit, which waiting does.
     */
    private fun refusedForGood(e: AgentsException): Boolean {
        val refusal = e.cause as? ChatRefusal ?: return false
        return refusal.isFinal && refusal.code != ChatRefusal.EXPIRED_TOKEN
    }

    val connectionId: StateFlow<String?>
        get() = socket.connectionId

    /**
     * The id of the socket open now, waiting for one to open. Throws what Stream refused the socket
     * with for good, rather than waiting for one that is not opened again.
     */
    suspend fun connected(): String {
        val (id, refusal) =
            combine(connectionId, refused) { id, refusal -> id to refusal }
                .first { (id, refusal) -> id != null || refusal != null }
        return id ?: throw checkNotNull(refusal)
    }

    /** Hands every event the socket reads to [listener] until the subscription is closed. */
    fun subscribe(listener: (ChatEvent) -> Unit): AutoCloseable {
        listeners += listener
        return AutoCloseable { listeners -= listener }
    }

    /** Counts one more channel following [cid]. */
    fun join(cid: ChannelId) {
        synchronized(following) { following[cid.raw] = (following[cid.raw] ?: 0) + 1 }
    }

    /**
     * Counts one channel following [cid] less, and stops watching it after the last, unless it was
     * never [watched].
     */
    fun leave(cid: ChannelId, watched: Boolean = true) {
        synchronized(following) {
            val left = (following[cid.raw] ?: return) - 1
            if (left > 0) {
                following[cid.raw] = left
                return
            }
            following.remove(cid.raw)
            if (!watched) return
            val id = connectionId.value ?: return
            stopping[cid.raw] =
                id to
                    scope.launch {
                        try {
                            post(cid, "stop-watching", buildJsonObject {}, id)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            warn(
                                "the conversation's channel could not stop being watched (${described(e)})"
                            )
                        }
                    }
        }
    }

    /** Waits for a `stop-watching` of [cid] sent over socket [id] to be taken. */
    suspend fun stopped(cid: ChannelId, id: String) {
        val (over, job) = synchronized(following) { stopping[cid.raw] } ?: return
        if (over == id) job.join()
    }

    /**
     * Asks Stream about channel [cid] with [body], over socket [connectionId] when one is named,
     * and reads the messages it answers with. A token Stream says expired is renewed once and the
     * question asked again. Throws [AgentsException.Transport] when Stream could not be reached,
     * and [AgentsException.ChatFailed], whose cause is a [ChatRefusal], when it refused. Once the
     * connection [isClosed] nothing is sent, and an answer that lands after it is dropped: both
     * throw [AgentsException.ChatFailed] with no cause.
     */
    suspend fun query(cid: ChannelId, body: JsonObject, connectionId: String?): List<ChatMessage> =
        chatPage(post(cid, "query", body, connectionId))

    private suspend fun post(
        cid: ChannelId,
        action: String,
        body: JsonObject,
        connectionId: String?,
    ): String {
        var renewed = false
        while (true) {
            if (closing) throw closed()
            val token = tokens.token()
            if (closing) throw closed()
            val url =
                URLBuilder(baseUrl)
                    .apply {
                        appendPathSegments("channels", cid.type, cid.id, action, encodeSlash = true)
                        parameters.append("api_key", apiKey)
                        connectionId?.let { parameters.append("connection_id", it) }
                    }
                    .buildString()
            val (status, text) =
                try {
                    val response =
                        http.post(url) {
                            header("Authorization", token)
                            header("stream-auth-type", "jwt")
                            header(CLIENT_HEADER, client)
                            contentType(ContentType.Application.Json)
                            setBody(body.toString())
                        }
                    response.status to response.bodyAsText()
                } catch (e: IOException) {
                    throw AgentsException.Transport(e)
                }
            // Asked before signing out, it is the last user's: not taken in after.
            if (closing) throw closed()
            if (status.isSuccess()) return text
            val refusal = ChatRefusal.of(status.value, text)
            if (refusal.code == ChatRefusal.EXPIRED_TOKEN && !renewed) {
                renewed = true
                tokens.expire()
                continue
            }
            throw AgentsException.ChatFailed(refusal.message.orEmpty(), refusal)
        }
    }

    private fun closed() =
        AgentsException.ChatFailed("the Stream Chat connection was closed, as on signing out")

    /** Stops reading and closes the socket. */
    suspend fun close() {
        closing = true
        reading.close()
        listeners.clear()
        try {
            socket.close()
        } finally {
            scope.cancel()
        }
    }

    companion object {
        const val CHAT_URL: String = "https://chat.stream-io-api.com/api/v2/chat"
        private const val CLIENT_HEADER = "X-Stream-Client"
        private const val FIRST_WAIT = 1_000L
        private const val MAX_WAIT = 25_000L
        private const val STEADY = 10_000L
    }
}

/** A channel's id as Stream Chat names it, `type:id`. */
internal class ChannelId private constructor(val type: String, val id: String) {
    val raw: String
        get() = "$type:$id"

    companion object {
        /** Throws [AgentsException.Configuration] for one that is not `type:id`. */
        fun of(cid: String): ChannelId {
            val type = cid.substringBefore(':', "")
            val id = cid.substringAfter(':', "")
            if (type.isEmpty() || id.isEmpty()) {
                throw AgentsException.Configuration(
                    "\"$cid\" is not a Stream Chat channel, such as agent:conversation-1"
                )
            }
            return ChannelId(type, id)
        }
    }
}
