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
import io.getstream.agents.android.core.ChannelAttachment
import io.getstream.agents.android.core.ChannelMessage
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.wire
import kotlin.math.abs
import kotlin.time.Instant
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * A message of a Stream Chat channel as it was read, with what decides whether and where the
 * channel shows it: [shown] is what a conversation reads.
 */
internal data class ChatMessage(
    val shown: ChannelMessage,
    /**
     * When Stream last changed it: its `updated_at`, or its `deleted_at` once deleted, since
     * deleting it leaves `updated_at` as it was. Null when it carries neither.
     */
    val changedAt: Instant?,
    /**
     * Written by somebody shadow banned: Stream sends it, and Stream Chat's own clients hide it.
     */
    val isShadowed: Boolean,
    /** A reply in a thread the channel does not show. */
    val isThreadReply: Boolean,
) {
    val id: String
        get() = shown.id
}

/** One of Stream Chat's socket events, as much of it as a channel reads. */
internal class ChatEvent(
    val type: String,
    /** The channel it is about, `type:id`, or empty. */
    val cid: String,
    /** The message a `message.*` event carries, as it is now. */
    val message: ChatMessage?,
    /** Whether a `message.deleted` removed the message for good rather than marking it deleted. */
    val isHardDelete: Boolean,
    /**
     * What a `channel.truncated` cut the channel at: the messages created before it went. Null when
     * it names no time, and then they all went.
     */
    val truncatedAt: Instant? = null,
    /** The user it is about, as whose messages a `user.messages.deleted` deleted, or empty. */
    val userId: String = "",
    /** When Stream sent it, or null when it does not say. */
    val createdAt: Instant? = null,
) {
    companion object {
        /** Null for a frame that is not a JSON object with a type. */
        fun of(raw: String): ChatEvent? {
            val fields = parse(raw) ?: return null
            val type = fields.text("type") ?: return null
            return ChatEvent(
                type = type,
                cid = fields.text("cid").orEmpty(),
                message = (fields["message"] as? JsonObject)?.let(::chatMessage),
                isHardDelete = (fields["hard_delete"] as? JsonPrimitive)?.booleanOrNull == true,
                truncatedAt =
                    timestamp((fields["channel"] as? JsonObject)?.get("truncated_at"))
                        ?: timestamp(fields["truncated_at"]),
                userId = (fields["user"] as? JsonObject)?.text("id").orEmpty(),
                createdAt = timestamp(fields["created_at"]),
            )
        }
    }
}

/**
 * Stream Chat refused a request: [status] is the HTTP status, and [code] Stream's own number for
 * why, such as [EXPIRED_TOKEN], or null when the body did not say.
 */
internal class ChatRefusal(val status: Int, val code: Int?, reason: String) : Exception(reason) {
    /**
     * Whether asking again cannot help: a 4xx other than a rate limit. An expired token is one,
     * unless it is renewed.
     */
    val isFinal: Boolean
        get() = status in 400..499 && status != 429

    companion object {
        /** Stream's code for a token that has expired, which a fresh one gets past. */
        const val EXPIRED_TOKEN: Int = 40

        /**
         * What Stream Chat's error body, `{"code": 40, "message": "...", "StatusCode": 401}`, says
         * went wrong. One that is not that keeps only the status.
         */
        fun of(status: Int, body: String): ChatRefusal {
            val error = parse(body)
            val code =
                (error?.get("code") as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull
            val said = error?.text("message")
            return ChatRefusal(
                status = status,
                code = code?.toInt(),
                reason =
                    "Stream Chat answered $status" +
                        (if (code != null) " (code $code)" else "") +
                        (if (said != null) ": $said" else ""),
            )
        }
    }
}

/**
 * The messages of a channel query's answer, oldest first, as Stream lists them. Throws
 * [AgentsException.ChatFailed] for an answer that is not JSON or lists no messages, which would
 * otherwise read as a channel with none.
 */
internal fun chatPage(body: String): List<ChatMessage> {
    val answer =
        parse(body) ?: throw AgentsException.ChatFailed("Stream Chat's channel is not JSON")
    val messages =
        answer["messages"] as? JsonArray
            ?: throw AgentsException.ChatFailed("Stream Chat sent a channel without its messages")
    return messages.mapNotNull { (it as? JsonObject)?.let(::chatMessage) }
}

/**
 * A message as Stream Chat writes it, or null for one with no id.
 *
 * Its custom data is read as Stream Chat's Android client read it into `extraData`: every field it
 * does not know of, at the top or nested under `custom`, where Stream's v2 API writes it, with a
 * number as a `Double`. An attachment's is read the same way.
 */
internal fun chatMessage(json: JsonObject): ChatMessage? {
    val id = json.text("id") ?: return null
    val fields = flattened(json)
    val updatedAt = timestamp(json["updated_at"])
    val deletedAt = timestamp(json["deleted_at"])
    val createdAt = timestamp(json["created_at"])
    val changedAt = listOfNotNull(updatedAt, deletedAt).maxOrNull()
    val markedDeleted = json.text("type") == "deleted"
    return ChatMessage(
        shown =
            ChannelMessage(
                id = id,
                text = json.text("text").orEmpty(),
                userId = (json["user"] as? JsonObject)?.text("id").orEmpty(),
                createdAt = createdAt,
                deletedAt =
                    deletedAt
                        ?: if (markedDeleted) changedAt ?: createdAt ?: Instant.fromEpochSeconds(0)
                        else null,
                attachments =
                    (json["attachments"] as? JsonArray).orEmpty().mapNotNull {
                        (it as? JsonObject)?.let(::chatAttachment)
                    },
                custom = fields.filterKeys { it !in MESSAGE_FIELDS }.mapValues { plain(it.value) },
            ),
        changedAt = changedAt,
        isShadowed = (json["shadowed"] as? JsonPrimitive)?.booleanOrNull == true,
        isThreadReply =
            !json.text("parent_id").isNullOrEmpty() &&
                (json["show_in_channel"] as? JsonPrimitive)?.booleanOrNull != true,
    )
}

private fun chatAttachment(json: JsonObject): ChannelAttachment {
    val fields = flattened(json)
    return ChannelAttachment(
        type = fields.text("type").orEmpty(),
        title = fields.text("title"),
        name = fields.text("name"),
        mimeType = fields.text("mime_type"),
        fileSize = (fields["file_size"] as? JsonPrimitive)?.wholeNumber() ?: 0,
        assetUrl = fields.text("asset_url"),
        imageUrl = fields.text("image_url"),
        thumbUrl = fields.text("thumb_url"),
        titleLink = fields.text("title_link"),
        extra = fields.filterKeys { it !in ATTACHMENT_FIELDS }.mapValues { plain(it.value) },
    )
}

/** [json]'s fields with those nested under `custom` beside them; a field of its own wins. */
private fun flattened(json: JsonObject): Map<String, JsonElement> {
    val custom = json["custom"] as? JsonObject ?: return json - "custom"
    return LinkedHashMap<String, JsonElement>(json.size + custom.size).apply {
        putAll(json)
        remove("custom")
        for ((key, value) in custom) putIfAbsent(key, value)
    }
}

/**
 * [element] in plain Kotlin values, as Stream Chat's Android client read custom data: an object is
 * a `Map`, an array a `List`, and a number a `Double`, so `5` reads as `5.0`.
 */
internal fun plain(element: JsonElement): Any? =
    when (element) {
        is JsonNull -> null
        is JsonObject -> element.mapValues { plain(it.value) }
        is JsonArray -> element.map(::plain)
        is JsonPrimitive ->
            when {
                element.isString -> element.content
                element.booleanOrNull != null -> element.booleanOrNull
                else -> element.doubleOrNull ?: element.content
            }
    }

/**
 * A time Stream wrote: RFC 3339 text, or a number since 1970 in nanoseconds, as its v2 API writes
 * one, or in micro-, milli- or whole seconds for one that is too small to be nanoseconds. Null for
 * anything else.
 */
internal fun timestamp(element: JsonElement?): Instant? {
    val value = element as? JsonPrimitive ?: return null
    if (value is JsonNull) return null
    if (value.isString) {
        return try {
            Instant.parse(value.content)
        } catch (_: IllegalArgumentException) {
            null
        }
    }
    val number = value.doubleOrNull?.takeIf { it.isFinite() } ?: return null
    val nanos =
        when {
            abs(number) >= 1e17 -> number
            abs(number) >= 1e14 -> number * 1e3
            abs(number) >= 1e11 -> number * 1e6
            else -> number * 1e9
        }
    val whole = value.longOrNull?.takeIf { abs(number) >= 1e17 }
    return if (whole != null) {
        Instant.fromEpochSeconds(whole / NANOS, whole % NANOS)
    } else {
        Instant.fromEpochSeconds((nanos / NANOS).toLong(), (nanos % NANOS).toLong())
    }
}

/** A number that holds a whole one, or null: anybody in the channel writes an attachment. */
private fun JsonPrimitive.wholeNumber(): Long? {
    if (isString) return null
    longOrNull?.let {
        return it
    }
    val number = doubleOrNull ?: return null
    return if (number.isFinite() && number % 1.0 == 0.0 && abs(number) < Long.MAX_VALUE) {
        number.toLong()
    } else {
        null
    }
}

private fun parse(text: String): JsonObject? =
    try {
        wire.parseToJsonElement(text) as? JsonObject
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

private fun Map<String, JsonElement>.text(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private const val NANOS = 1_000_000_000L

/** A message's fields Stream Chat's Android client reads as its own, not as custom data. */
private val MESSAGE_FIELDS =
    setOf(
        "id",
        "cid",
        "text",
        "html",
        "type",
        "user",
        "attachments",
        "parent_id",
        "show_in_channel",
        "command",
        "silent",
        "shadowed",
        "created_at",
        "updated_at",
        "deleted_at",
        "message_text_updated_at",
        "deleted_for_me",
        "latest_reactions",
        "own_reactions",
        "reaction_counts",
        "reaction_scores",
        "reaction_groups",
        "reply_count",
        "deleted_reply_count",
        "mentioned_users",
        "thread_participants",
        "quoted_message_id",
        "quoted_message",
        "pinned",
        "pinned_at",
        "pinned_by",
        "pin_expires",
        "i18n",
        "image_labels",
        "poll_id",
        "poll",
        "restricted_visibility",
        "reminder",
        "shared_location",
        "member",
        "channel",
        "moderation",
        "moderation_details",
        "draft",
        "before_message_send_failed",
    )

/**
 * An attachment's fields [ChannelAttachment] holds as its own. Every other field, Stream Chat's
 * `text` included, is in [ChannelAttachment.extra]: the router writes a reasoning step's text
 * there.
 */
private val ATTACHMENT_FIELDS =
    setOf(
        "type",
        "title",
        "name",
        "mime_type",
        "file_size",
        "asset_url",
        "image_url",
        "thumb_url",
        "title_link",
    )
