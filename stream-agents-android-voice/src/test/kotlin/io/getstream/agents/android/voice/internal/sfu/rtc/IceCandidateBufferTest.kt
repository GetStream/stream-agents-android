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

package io.getstream.agents.android.voice.internal.sfu.rtc

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

class IceCandidateBufferTest {
    private fun candidate(n: Int) =
        IceCandidateInit("0", 0, "candidate:$n 1 udp 2122260223 10.0.0.$n 5000 typ host")

    @Test
    fun `candidates before the remote description are kept, then handed over in order`() {
        val buffer = IceCandidateBuffer()

        assertNull(buffer.add(candidate(1)))
        assertNull(buffer.add(candidate(2)))
        assertEquals(2, buffer.size)

        assertEquals(listOf(candidate(1), candidate(2)), buffer.remoteDescriptionSet())
        assertEquals(0, buffer.size)
    }

    @Test
    fun `once a remote description is set, a candidate is handed straight back`() {
        val buffer = IceCandidateBuffer()
        buffer.remoteDescriptionSet()

        assertEquals(candidate(3), buffer.add(candidate(3)))
        assertEquals(emptyList(), buffer.remoteDescriptionSet())
    }

    @Test
    fun `reset forgets what was kept and keeps again`() {
        val buffer = IceCandidateBuffer()
        buffer.add(candidate(1))
        buffer.remoteDescriptionSet()

        buffer.reset()

        assertNull(buffer.add(candidate(2)))
        assertEquals(listOf(candidate(2)), buffer.remoteDescriptionSet())
    }

    @Test
    fun `past its capacity the oldest are dropped`() {
        val buffer = IceCandidateBuffer(capacity = 2)
        (1..3).forEach { buffer.add(candidate(it)) }

        assertEquals(listOf(candidate(2), candidate(3)), buffer.remoteDescriptionSet())
    }

    @Test
    fun `a candidate is written as the SFU reads it, and read back`() {
        val json = IceCandidates.encode(candidate(7))
        val fields = Json.parseToJsonElement(json) as JsonObject

        assertEquals(JsonPrimitive(candidate(7).candidate), fields["candidate"])
        assertEquals(JsonPrimitive("0"), fields["sdpMid"])
        assertEquals(JsonPrimitive(0), fields["sdpMLineIndex"])
        assertEquals(JsonPrimitive(""), fields["usernameFragment"])
        assertEquals(candidate(7), IceCandidates.decode(json))
    }

    @Test
    fun `the SFU's candidate is read with or without a mid or a fragment`() {
        assertEquals(
            IceCandidateInit("1", 1, "candidate:x"),
            IceCandidates.decode(
                """{"candidate":"candidate:x","sdpMid":"1","sdpMLineIndex":1,"usernameFragment":null}"""
            ),
        )
        assertEquals(
            IceCandidateInit(null, 2, "candidate:y"),
            IceCandidates.decode("""{"candidate":"candidate:y","sdpMLineIndex":2}"""),
        )
    }

    @Test
    fun `what is not a candidate is null, never a failure`() {
        listOf(
                "",
                "not json",
                "[]",
                """{"sdpMid":"0","sdpMLineIndex":0}""",
                """{"candidate":"","sdpMid":"0"}""",
                """{"candidate":"candidate:z"}""",
                """{"candidate":5,"sdpMid":"0"}""",
            )
            .forEach { assertNull(IceCandidates.decode(it), it) }
    }
}
