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
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** What [Backend.shared] keeps the conversation's Stream Chat connection under. */
private const val KIND = "chat"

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
        backend.shared(KIND, open = { openChat(context, backend, it) }, disconnect = { it.close() })
    return WatchedChannel(cid, connection, scope, messageLimit).also { it.start() }
}

/** Reads the window of thinking a live update of a reply carries, if it carries one. */
@InternalAgentsApi
public fun LiveReasoning.read(message: ChannelMessage) {
    val window = message.custom["reasoning"] as? Map<*, *> ?: return
    val id = window["id"] as? String ?: return
    val offset = window["offset"] as? Number ?: return
    val text = window["text"] as? String ?: return
    add(text, offset.toInt(), message.id, id)
}

/**
 * The custom data of each agent reply in [messages], oldest first, that shows the socket's UI, by
 * message id: its own custom data, with `ai_ui` replaced. A message missing from it shows its own.
 */
@InternalAgentsApi
public fun LiveUI.overlay(messages: List<ChannelMessage>): Map<String, Map<String, Any?>> =
    overlayCustom(messages.map { it.id to it.custom })

/**
 * Hands over the app's own Stream Chat client. The conversation's channel no longer opens on it: it
 * is read over a connection of this SDK's own, so the client is left as the app has it.
 */
@Deprecated("The conversation's channel no longer opens on Stream Chat's client; this does nothing")
@Suppress("UNUSED_PARAMETER")
public fun StreamAgents.use(client: ChatClient) {}
