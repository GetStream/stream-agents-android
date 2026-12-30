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
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SdpTracksTest {
    private val offer =
        listOf(
                "v=0",
                "o=- 1 2 IN IP4 127.0.0.1",
                "s=-",
                "t=0 0",
                "a=group:BUNDLE 0 1",
                "m=audio 9 UDP/TLS/RTP/SAVPF 111",
                "a=mid:0",
                "a=sendonly",
                "a=msid:stream-a track-a",
                "a=rtpmap:111 opus/48000/2",
                "m=audio 9 UDP/TLS/RTP/SAVPF 111",
                "a=mid:1",
                "a=recvonly",
                "a=msid:- track-b",
                "m=audio 0 UDP/TLS/RTP/SAVPF 111",
                "a=mid:2",
                "a=sendonly",
                "a=msid:stream-c track-c",
            )
            .joinToString("\r\n", postfix = "\r\n")

    @Test
    fun `each m-section is read with its kind, port, mid, direction and msid`() {
        val media = SdpTracks.media(offer)

        assertEquals(
            listOf(
                SdpMedia("audio", 9, "0", "sendonly", "stream-a", "track-a"),
                SdpMedia("audio", 9, "1", "recvonly", "-", "track-b"),
                SdpMedia("audio", 0, "2", "sendonly", "stream-c", "track-c"),
            ),
            media,
        )
    }

    @Test
    fun `only audio sections that send and were not rejected are sent audio`() {
        assertEquals(listOf("0"), SdpTracks.sentAudio(offer).map { it.mid })
    }

    @Test
    fun `video is found in any section, rejected or not`() {
        assertFalse(SdpTracks.hasVideo(offer))
        assertTrue(SdpTracks.hasVideo(offer + "m=video 0 UDP/TLS/RTP/SAVPF 96\r\na=mid:3\r\n"))
    }

    @Test
    fun `a description is written back as it was read`() {
        assertEquals(offer, Sdp.parse(offer).write())
        val lf = "v=0\nm=audio 9 RTP 0\na=mid:0"
        assertEquals(lf, Sdp.parse(lf).write())
    }

    @Test
    fun `a section without a mid, msid or direction is read with nulls`() {
        val media = SdpTracks.media("v=0\r\nm=audio 9/2 RTP/AVP 0\r\n").single()

        assertEquals(SdpMedia("audio", 9, null, null, null, null), media)
        assertTrue(SdpTracks.media("v=0\r\ns=-\r\n").isEmpty())
    }
}
