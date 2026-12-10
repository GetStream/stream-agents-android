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
import io.getstream.agents.android.core.InternalAgentsApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

/**
 * An agent's reply as Stream's v2 API answers a channel query with it: custom data nested under
 * `custom`, the message's and each attachment's, and times in nanoseconds since 1970.
 */
private const val REPLY =
    """
    {
      "id": "m1",
      "cid": "agent:c1",
      "type": "regular",
      "text": "Your refund is on its way.",
      "user": {"id": "a1", "name": "Juno"},
      "created_at": 1765380000000000000,
      "updated_at": 1765380001500000000,
      "deleted_at": null,
      "shadowed": false,
      "attachments": [
        {
          "type": "ai_tool_call",
          "custom": {
            "id": "c1",
            "name": "issue_refund",
            "status": "awaiting_approval",
            "duration_ms": 1200,
            "arguments": {"order_id": "A-1042", "amount": 5}
          }
        },
        {
          "type": "image",
          "image_url": "https://example.com/a.png",
          "thumb_url": "https://example.com/a-thumb.png",
          "mime_type": "image/png",
          "file_size": 2048,
          "title": "a.png",
          "custom": {"title": "not this", "caption": "a parcel"}
        }
      ],
      "custom": {
        "ai_generated": true,
        "generating": false,
        "support_runtime": {"role": "assistant", "turn_id": "t1", "command_id": "r1"},
        "reasoning": {"id": "s1", "offset": 0, "text": "Looking"}
      },
      "reaction_counts": {},
      "reply_count": 0
    }
    """

class ChatJsonTest {
    @Test
    fun `a reply reads its text, author, times and custom data as Stream Chat's client did`() {
        val message = assertNotNull(chatMessage(json(REPLY))).shown

        assertEquals("m1", message.id)
        assertEquals("Your refund is on its way.", message.text)
        assertEquals("a1", message.userId)
        assertEquals(Instant.fromEpochSeconds(1_765_380_000), message.createdAt)
        assertNull(message.deletedAt)
        assertEquals(true, message.custom["ai_generated"])
        assertEquals(false, message.custom["generating"])
        assertEquals(
            mapOf("role" to "assistant", "turn_id" to "t1", "command_id" to "r1"),
            message.custom["support_runtime"],
        )
        // A number is a Double, as Moshi read one: 0 is 0.0.
        assertEquals(
            mapOf("id" to "s1", "offset" to 0.0, "text" to "Looking"),
            message.custom["reasoning"],
        )
        // Fields Stream Chat defines are not custom data.
        assertFalse("reaction_counts" in message.custom)
        assertFalse("custom" in message.custom)
        assertFalse("text" in message.custom)
    }

    @Test
    fun `an attachment's custom data sits beside its own fields, which win`() {
        val (step, image) = assertNotNull(chatMessage(json(REPLY))).shown.attachments

        assertEquals("ai_tool_call", step.type)
        // `name` is a field Stream Chat defines, even when the router nests it.
        assertEquals("issue_refund", step.name)
        assertEquals(
            mapOf(
                "id" to "c1",
                "status" to "awaiting_approval",
                "duration_ms" to 1200.0,
                "arguments" to mapOf("order_id" to "A-1042", "amount" to 5.0),
            ),
            step.extra,
        )
        assertEquals(
            ChannelAttachment(
                type = "image",
                title = "a.png",
                mimeType = "image/png",
                fileSize = 2048,
                imageUrl = "https://example.com/a.png",
                thumbUrl = "https://example.com/a-thumb.png",
                extra = mapOf("caption" to "a parcel"),
            ),
            image,
        )
    }

    @Test
    fun `custom data at the top of a message, as Stream's first API writes it, reads the same`() {
        val message =
            assertNotNull(
                    chatMessage(
                        json(
                            """{"id": "m2", "text": "hi", "user": {"id": "ana"},
                                "created_at": "2026-12-10T15:20:00.5Z", "ai_generated": false,
                                "attachments": [{"type": "file", "asset_url": "u", "file_size": 3.5}]}"""
                        )
                    )
                )
                .shown

        assertEquals(Instant.parse("2026-12-10T15:20:00.5Z"), message.createdAt)
        assertEquals(mapOf<String, Any?>("ai_generated" to false), message.custom)
        // A size that is not a whole number reads as none rather than failing the message.
        assertEquals(0L, message.attachments.single().fileSize)
    }

    @Test
    fun `a message marked deleted, shadowed or in a thread says so, and one with no id is none`() {
        val deleted =
            assertNotNull(
                chatMessage(json("""{"id": "m3", "deleted_at": "2026-12-10T15:21:00Z"}"""))
            )
        val markedOnly = assertNotNull(chatMessage(json("""{"id": "m4", "type": "deleted"}""")))
        val shadowed = assertNotNull(chatMessage(json("""{"id": "m5", "shadowed": true}""")))
        val reply = assertNotNull(chatMessage(json("""{"id": "m6", "parent_id": "m1"}""")))
        val shownReply =
            assertNotNull(
                chatMessage(json("""{"id": "m7", "parent_id": "m1", "show_in_channel": true}"""))
            )

        assertEquals(Instant.parse("2026-12-10T15:21:00Z"), deleted.shown.deletedAt)
        assertEquals(deleted.shown.deletedAt, deleted.changedAt)
        assertNotNull(markedOnly.shown.deletedAt)
        assertTrue(shadowed.isShadowed)
        assertTrue(reply.isThreadReply)
        assertFalse(shownReply.isThreadReply)
        assertNull(chatMessage(json("""{"text": "no id"}""")))
    }

    @Test
    fun `an event reads its type, channel and message, and a frame that is not one is skipped`() {
        val event =
            assertNotNull(
                ChatEvent.of(
                    """{"type": "message.deleted", "cid": "agent:c1", "hard_delete": true,
                        "message": {"id": "m1"}}"""
                )
            )

        assertEquals("message.deleted", event.type)
        assertEquals("agent:c1", event.cid)
        assertEquals("m1", event.message?.id)
        assertTrue(event.isHardDelete)
        assertNull(ChatEvent.of("""{"cid": "agent:c1"}"""))
        assertNull(ChatEvent.of("not json"))
    }

    @Test
    fun `a refusal reads Stream's code and message, and a body that is not one keeps the status`() {
        val expired =
            ChatRefusal.of(401, """{"code": 40, "message": "token expired", "StatusCode": 401}""")
        val proxy = ChatRefusal.of(502, "<html>bad gateway</html>")

        assertEquals(40, expired.code)
        assertEquals("Stream Chat answered 401 (code 40): token expired", expired.message)
        assertTrue(expired.isFinal)
        assertNull(proxy.code)
        assertFalse(proxy.isFinal)
        assertFalse(ChatRefusal.of(429, "{}").isFinal)
    }

    @Test
    fun `a page reads its messages oldest first, and one that is not JSON fails`() {
        val page =
            chatPage("""{"channel": {}, "messages": [{"id": "a"}, {"nope": 1}, {"id": "b"}]}""")

        assertEquals(listOf("a", "b"), page.map { it.id })
        assertFailsWith<AgentsException.ChatFailed> { chatPage("<html>") }
    }

    @Test
    fun `times in milli- or whole seconds are read too`() {
        val at = Instant.fromEpochSeconds(1_765_380_000)

        assertEquals(at, timestamp(kotlinx.serialization.json.JsonPrimitive(1_765_380_000_000L)))
        assertEquals(at, timestamp(kotlinx.serialization.json.JsonPrimitive(1_765_380_000L)))
        assertNull(timestamp(kotlinx.serialization.json.JsonPrimitive("yesterday")))
    }

    private fun json(text: String) =
        io.getstream.agents.android.core.wire.parseToJsonElement(text)
            as kotlinx.serialization.json.JsonObject
}
