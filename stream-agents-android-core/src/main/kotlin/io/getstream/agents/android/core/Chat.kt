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

package io.getstream.agents.android.core

import android.content.Context
import io.getstream.agents.android.core.chat.ChannelId
import io.getstream.agents.android.core.chat.WatchedChannel
import io.getstream.agents.android.core.chat.openChat
import io.getstream.chat.android.client.ChatClient
import io.getstream.chat.android.client.api.state.watchChannelAsState
import io.getstream.chat.android.client.channel.ChannelClient
import io.getstream.chat.android.client.channel.state.ChannelState
import io.getstream.chat.android.client.token.TokenProvider
import io.getstream.chat.android.models.Message
import io.getstream.chat.android.models.User
import io.getstream.result.Result
import java.util.concurrent.atomic.AtomicReference
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking

private const val KIND = "chat"

/** The last client built here, so the process-wide instance can be told apart from the app's. */
@Volatile private var builtHere: ChatClient? = null

/**
 * Hands over the app's own Stream Chat client, so every conversation opens on it rather than on a
 * second one. Connecting it, as the user `setUser` named, stays the app's job, and
 * [StreamAgents.disconnect] leaves it alone.
 */
public fun StreamAgents.use(client: ChatClient) {
    backend.give(KIND, client)
}

/**
 * The Stream Chat channel this conversation is kept in.
 *
 * It opens on the client handed over with [use], or else on one built here and connected as the
 * user `setUser` named, with the agents' key, which every session then shares. `ChatClient` is one
 * per process, so one the app built without handing it over is used if it is connected as the same
 * user and refused otherwise, rather than replaced. A client handed over and connected as somebody
 * else is refused, and so is one still connected once no user is set, as after signing out: it can
 * only be the last user's.
 */
public suspend fun AgentSession.chat(context: Context): ChannelClient {
    val (client, channel) = open(context)
    return client.channel(channel)
}

/**
 * The state of the Stream Chat channel this conversation is kept in: its messages, oldest first, as
 * the client keeps them, live and again after a reconnect.
 *
 * It is watched in [scope] on the same client as [chat], with the latest [messageLimit] messages
 * loaded, and is null until the client is ready. The client watches the channel again after a
 * reconnect only while this flow is held, so keep it for as long as the conversation is shown.
 * Stream Chat's `ChatClient.loadOlderMessages(cid, messageLimit)` loads the messages before these
 * into the same state.
 */
public suspend fun AgentSession.channelState(
    context: Context,
    scope: CoroutineScope,
    messageLimit: Int = 30,
): StateFlow<ChannelState?> {
    val (client, channel) = open(context)
    return client.watchChannelAsState(channel, messageLimit, scope)
}

/**
 * The client [chat] opens on, connected as the user `setUser` named, and the conversation's channel
 * id.
 */
private suspend fun AgentSession.open(context: Context): Pair<ChatClient, String> {
    val channel = session.conversationId
    if (channel.isEmpty()) {
        throw AgentsException.Configuration(
            "this session keeps no transcript, so there is no channel to read: an incognito " +
                "session never has one"
        )
    }
    if (ChatClient.isInitialized && ChatClient.instance() !== builtHere) {
        adopt(backend, ChatClient.instance())
    }
    val client =
        backend.shared(
            KIND,
            open = { connect(context, backend, it.apiKey, it.user, it.token) },
            disconnect = { it.disconnect(flushPersistence = false).await() },
        )
    client.getCurrentUser()?.id?.let { backend.checkConnectedAs("chat", it, "conversation") }
    return client to channel
}

/** Uses a client the app built without handing it over, if it is connected as the same user. */
private fun adopt(backend: Backend, existing: ChatClient) {
    val connected = existing.getCurrentUser()?.id
    if (connected == null || connected != backend.user?.id) {
        throw AgentsException.Configuration(
            "this process already has a ChatClient, connected as ${connected ?: "nobody"}: " +
                "connect it as the user setUser named and hand it over with agents.use(client), " +
                "since building another would replace it"
        )
    }
    backend.give(KIND, existing)
}

/**
 * A client connected as the agents' user, asking them for a fresh token when Stream says it
 * expired.
 */
private suspend fun connect(
    context: Context,
    backend: Backend,
    apiKey: String,
    user: io.getstream.agents.android.core.User,
    token: String,
): ChatClient {
    val client = ChatClient.Builder(apiKey, context.applicationContext).build()
    builtHere = client
    val unused = AtomicReference<String?>(token)
    // The token the client holds, which asking again says was refused.
    val holding = AtomicReference(token)
    // Stream calls this on a worker thread of its own, and waits for the answer.
    val tokens =
        object : TokenProvider {
            override fun loadToken(): String =
                unused.getAndSet(null)
                    ?: runBlocking { backend.refreshedStreamToken(holding.get()) }
                        .also(holding::set)
        }
    val connecting =
        client.connectUser(User(id = user.id, name = user.name, image = user.image), tokens).await()
    if (connecting is Result.Failure) throw AgentsException.ChatFailed(connecting.value.message)
    return client
}

/** Reads the window of thinking a live update of a reply carries, if it carries one. */
public fun LiveReasoning.read(message: Message) {
    val window = message.extraData["reasoning"] as? Map<*, *> ?: return
    val id = window["id"] as? String ?: return
    val offset = window["offset"] as? Number ?: return
    val text = window["text"] as? String ?: return
    add(text, offset.toInt(), message.id, id)
}

/**
 * The custom data of each agent reply in [messages], oldest first, that shows the socket's UI, by
 * message id: its own `extraData`, with `ai_ui` replaced. A message missing from it shows its own.
 */
public fun LiveUI.overlay(messages: List<Message>): Map<String, Map<String, Any?>> =
    overlayCustom(messages.map { it.id to it.extraData })

/** What [Backend.shared] keeps the conversation's Stream Chat connection under. */
private const val CHANNEL_KIND = "chat-channel"

/**
 * A message of the Stream Chat channel a conversation is kept in, as much of it as a conversation
 * with an agent shows.
 *
 * [custom] is its custom data, such as the router's `ai_generated` and `generating`: every field
 * Stream Chat does not define, whether at the top of the message or under its `custom`, in plain
 * Kotlin values, with every number a `Double`, so `5` reads as `5.0`.
 */
@InternalAgentsApi
public data class ChannelMessage(
    val id: String,
    val text: String = "",
    /** Who wrote it, the author's user id. */
    val userId: String = "",
    val createdAt: Instant? = null,
    /** When it was marked deleted, or null. A message deleted for good is gone instead. */
    val deletedAt: Instant? = null,
    val attachments: List<ChannelAttachment> = emptyList(),
    val custom: Map<String, Any?> = emptyMap(),
)

/**
 * One of a [ChannelMessage]'s attachments: the fields Stream Chat defines, and [extra], every other
 * field, read as [ChannelMessage.custom] is. [fileSize] is 0 when it names none, or none that is a
 * whole number.
 */
@InternalAgentsApi
public data class ChannelAttachment(
    val type: String = "",
    val title: String? = null,
    val name: String? = null,
    val mimeType: String? = null,
    val fileSize: Long = 0,
    val assetUrl: String? = null,
    val imageUrl: String? = null,
    val thumbUrl: String? = null,
    val titleLink: String? = null,
    val extra: Map<String, Any?> = emptyMap(),
)

/**
 * The Stream Chat channel a conversation is kept in, watched for as long as the scope it was opened
 * in lasts, and again each time its connection opens again.
 */
@InternalAgentsApi
public interface ConversationChannel {
    /**
     * Its messages as far as they are loaded, oldest first, live: a thread's replies and messages
     * of somebody shadow banned are not among them, and a message marked deleted is, with
     * [ChannelMessage.deletedAt] set.
     */
    public val messages: StateFlow<List<ChannelMessage>>

    /** Whether the oldest message loaded is the channel's first. */
    public val endOfOlder: StateFlow<Boolean>

    /** Whether [loadOlder] is reading a page. */
    public val loadingOlder: StateFlow<Boolean>

    /**
     * Loads the page of messages before the oldest one loaded into [messages]; does nothing at the
     * channel's first message or while a page is being read. Throws [AgentsException] when Stream
     * Chat could not be reached or refused.
     */
    public suspend fun loadOlder()

    /**
     * Each update of a message as it comes, even one [messages] already shows newer: each carries
     * its own window of a reply's thinking, for [LiveReasoning.read].
     */
    public val updates: Flow<ChannelMessage>
}

/**
 * The Stream Chat channel this conversation is kept in, watched in [scope] with the latest
 * [messageLimit] messages loaded, a page of [messageLimit] at a time after.
 *
 * Every session of the user shares one connection to Stream Chat, with the agents' key and the user
 * `setUser` named; signing out disconnects it. When [scope] ends the channel stops being watched,
 * unless another holds it. Throws [AgentsException.Configuration] for an incognito session, which
 * has no channel, [AgentsException.ChatFailed] when Stream Chat refused the connection or the
 * channel, and [AgentsException.Transport] when it could not be reached.
 */
@InternalAgentsApi
public suspend fun AgentSession.conversationChannel(
    context: Context,
    scope: CoroutineScope,
    messageLimit: Int = 30,
): ConversationChannel {
    val channel = session.conversationId
    if (channel.isEmpty()) {
        throw AgentsException.Configuration(
            "this session keeps no transcript, so there is no channel to read: an incognito " +
                "session never has one"
        )
    }
    val cid = ChannelId.of(channel)
    val connection =
        backend.shared(
            CHANNEL_KIND,
            open = { openChat(context, backend, it) },
            disconnect = { it.close() },
        )
    return WatchedChannel(cid, connection, scope, messageLimit).also { it.start() }
}
