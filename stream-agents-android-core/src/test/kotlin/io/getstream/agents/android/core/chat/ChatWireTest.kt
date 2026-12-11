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

import io.getstream.agents.android.core.AgentEvent
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.LiveReasoning
import io.getstream.agents.android.core.LiveUI
import io.getstream.agents.android.core.SessionSocketState
import io.getstream.agents.android.core.overlay
import io.getstream.agents.android.core.read
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * A channel query's answer in Stream Chat's v2 shape, for a conversation of a question and the
 * agent's reply being written: the channel, its members, and its messages oldest first, each with
 * its custom data under `custom` and its times in nanoseconds.
 */
private const val QUERY_ANSWER =
    """
    {
      "channel": {
        "id": "conversation-1", "type": "agent", "cid": "agent:conversation-1",
        "created_at": 1765380000000000000, "updated_at": 1765380000000000000,
        "created_by": {"id": "ana"}, "frozen": false, "disabled": false, "member_count": 2,
        "config": {"name": "agent", "typing_events": true, "read_events": false},
        "custom": {"agent_id": "a1"}
      },
      "members": [{"user_id": "ana", "user": {"id": "ana"}}, {"user_id": "a1", "user": {"id": "a1"}}],
      "messages": [
        {
          "id": "q1", "cid": "agent:conversation-1", "type": "regular", "text": "Where is my parcel?",
          "user": {"id": "ana", "name": "Ana"}, "attachments": [], "mentioned_users": [],
          "created_at": 1765380001000000000, "updated_at": 1765380001000000000,
          "shadowed": false, "silent": false, "pinned": false, "reply_count": 0,
          "custom": {"support_runtime": {"role": "user", "command_id": "r1"}}
        },
        {
          "id": "m1", "cid": "agent:conversation-1", "type": "regular", "text": "",
          "user": {"id": "a1", "name": "Juno"},
          "attachments": [
            {"type": "ai_reasoning", "custom": {"id": "s1", "text": "Looking up", "status": "streaming"}}
          ],
          "mentioned_users": [],
          "created_at": 1765380002000000000, "updated_at": 1765380002500000000,
          "shadowed": false, "silent": false, "pinned": false, "reply_count": 0,
          "custom": {
            "ai_generated": true,
            "generating": true,
            "support_runtime": {"role": "assistant", "turn_id": "t1", "command_id": "r1"},
            "reasoning": {"id": "s1", "offset": 0, "text": "Looking up"}
          }
        }
      ],
      "read": [], "watcher_count": 1, "duration": "4.21ms"
    }
    """

/** What Stream sends as the reply is written: its next window of thinking, then its UI so far. */
private val UPDATES =
    listOf(
        """
        {"type": "message.updated", "cid": "agent:conversation-1", "channel_type": "agent",
         "channel_id": "conversation-1", "created_at": 1765380003000000000,
         "user": {"id": "a1"},
         "message": {
           "id": "m1", "cid": "agent:conversation-1", "type": "regular", "text": "",
           "user": {"id": "a1"}, "attachments": [],
           "created_at": 1765380002000000000, "updated_at": 1765380003000000000,
           "custom": {
             "ai_generated": true, "generating": true,
             "support_runtime": {"role": "assistant", "turn_id": "t1", "command_id": "r1"},
             "reasoning": {"id": "s1", "offset": 10, "text": " the parcel"}
           }
         }}
        """,
        """
        {"type": "message.updated", "cid": "agent:conversation-1", "channel_type": "agent",
         "channel_id": "conversation-1", "created_at": 1765380004000000000,
         "user": {"id": "a1"},
         "message": {
           "id": "m1", "cid": "agent:conversation-1", "type": "regular",
           "text": "It left the depot this morning.",
           "user": {"id": "a1"}, "attachments": [],
           "created_at": 1765380002000000000, "updated_at": 1765380004000000000,
           "custom": {
             "ai_generated": true, "generating": true,
             "support_runtime": {"role": "assistant", "turn_id": "t1", "command_id": "r1"},
             "ai_ui": {"v": 1, "format": "openui", "status": "streaming", "content": "root = Card([])"}
           }
         }}
        """,
    )

class ChatWireTest {
    @Test
    fun `a channel query's answer reads as the conversation shows it`() {
        val held = ChannelMessages()
        held.loadLatest(chatPage(QUERY_ANSWER), limit = 25)

        val (question, reply) = held.shown
        assertEquals("Where is my parcel?", question.text)
        assertEquals("ana", question.userId)
        assertEquals(
            mapOf("role" to "user", "command_id" to "r1"),
            question.custom["support_runtime"],
        )
        assertEquals("a1", reply.userId)
        assertEquals(true, reply.custom["ai_generated"])
        assertEquals(true, reply.custom["generating"])
        assertEquals(
            mapOf("role" to "assistant", "turn_id" to "t1", "command_id" to "r1"),
            reply.custom["support_runtime"],
        )
        val step = reply.attachments.single()
        assertEquals("ai_reasoning", step.type)
        assertEquals(
            mapOf("id" to "s1", "text" to "Looking up", "status" to "streaming"),
            step.extra,
        )
        assertTrue(held.endOfOlder)
    }

    @Test
    fun `a reply's updates carry its thinking, and its UI shows the socket's until it settles`() {
        val held = ChannelMessages()
        held.loadLatest(chatPage(QUERY_ANSWER), limit = 25)
        val reasoning = LiveReasoning()
        reasoning.read(held.shown.last())

        for (frame in UPDATES) {
            val event = assertNotNull(ChatEvent.of(frame))
            reasoning.read(assertNotNull(event.message).shown)
            assertTrue(held.apply(event))
        }

        assertEquals("Looking up the parcel", reasoning["m1", "s1"])
        val reply = held.shown.last()
        assertEquals("It left the depot this morning.", reply.text)
        assertEquals(
            mapOf(
                "v" to 1.0,
                "format" to "openui",
                "status" to "streaming",
                "content" to "root = Card([])",
            ),
            reply.custom["ai_ui"],
        )

        // The socket streamed more of turn t1's card than Chat holds: the reply shows the socket's.
        val live = LiveUI()
        live.observe(
            listOf(
                    """{"type":"responding","turn_id":"t1"}""",
                    """{"type":"ui_delta","turn_id":"t1","format":"openui","delta":"root = Card([hdr])\nhdr = CardHeader(\"Parcel\")\n"}""",
                )
                .fold(SessionSocketState()) { conversation, frame ->
                    conversation.reduce(requireNotNull(AgentEvent.decode(frame)))
                }
        )
        val shown = live.overlay(held.shown)
        assertEquals(setOf("m1"), shown.keys)
        assertEquals(
            "root = Card([hdr])\nhdr = CardHeader(\"Parcel\")",
            (shown["m1"]?.get("ai_ui") as Map<*, *>)["content"],
        )

        // Once Chat says the reply is written, what Chat stored shows.
        val settled =
            assertNotNull(
                ChatEvent.of(
                    UPDATES.last()
                        .replace("\"generating\": true", "\"generating\": false")
                        .replace("\"status\": \"streaming\"", "\"status\": \"complete\"")
                        .replace("1765380004000000000", "1765380005000000000")
                )
            )
        held.apply(settled)
        assertNull(live.overlay(held.shown)["m1"])
    }
}
