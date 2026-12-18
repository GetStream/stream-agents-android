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
import kotlin.test.assertSame
import kotlin.test.assertTrue

class StereoSdpTest {
    private fun sdp(vararg sections: String) =
        (listOf("v=0", "o=- 1 2 IN IP4 127.0.0.1", "s=-", "t=0 0") +
                sections.flatMap { it.lines() })
            .joinToString("\r\n", postfix = "\r\n")

    private fun audio(mid: String, fmtp: String, direction: String = "sendonly") =
        "m=audio 9 UDP/TLS/RTP/SAVPF 111 63\na=mid:$mid\na=$direction\n" +
            "a=rtpmap:111 opus/48000/2\na=rtcp-fb:111 transport-cc\na=fmtp:111 $fmtp\n" +
            "a=rtpmap:63 red/48000/2\na=fmtp:63 111/111"

    private val video = "m=video 0 UDP/TLS/RTP/SAVPF 96\na=mid:2\na=inactive\na=rtpmap:96 VP8/90000"

    @Test
    fun `the answer asks for stereo in a section the offer offered it in`() {
        val offer = sdp(audio("0", "minptime=10;stereo=1;useinbandfec=1"))
        val answer = sdp(audio("0", "minptime=10;useinbandfec=1", "recvonly"))

        val munged = StereoSdp.enable(offer, answer)

        assertEquals(answer.replace("useinbandfec=1\r\n", "useinbandfec=1;stereo=1\r\n"), munged)
    }

    @Test
    fun `only the sections offered stereo change, and nothing but their opus fmtp`() {
        val offer = sdp(audio("0", "stereo=1"), audio("1", "minptime=10"), video)
        val answer =
            sdp(audio("0", "minptime=10", "recvonly"), audio("1", "minptime=10", "recvonly"), video)

        val lines = StereoSdp.enable(offer, answer).split("\r\n")

        assertEquals(1, lines.count { it == "a=fmtp:111 minptime=10;stereo=1" })
        assertEquals(1, lines.count { it == "a=fmtp:111 minptime=10" })
        assertTrue("a=fmtp:63 111/111" in lines)
        assertEquals(answer.split("\r\n").size, lines.size)
    }

    @Test
    fun `an answer with no stereo offered, or with stereo already, is returned as it is`() {
        val mono = sdp(audio("0", "minptime=10"))
        val answer = sdp(audio("0", "minptime=10", "recvonly"))
        assertSame(answer, StereoSdp.enable(mono, answer))

        val stereoAnswer = sdp(audio("0", "minptime=10;stereo=1", "recvonly"))
        assertSame(stereoAnswer, StereoSdp.enable(sdp(audio("0", "stereo=1")), stereoAnswer))
    }

    @Test
    fun `stereo=1 is read as a parameter, not as text`() {
        val offer = sdp(audio("0", "sprop-stereo=1"))
        val answer = sdp(audio("0", "minptime=10", "recvonly"))

        assertSame(answer, StereoSdp.enable(offer, answer))
    }

    @Test
    fun `the payload type is read from the rtpmap, whatever its number, and LF endings are kept`() {
        val offer =
            "v=0\nm=audio 9 RTP/SAVPF 109\na=mid:a\na=fmtp:109 stereo=1\na=rtpmap:109 OPUS/48000/2\n"
        val answer =
            "v=0\nm=audio 9 RTP/SAVPF 109\na=mid:a\na=rtpmap:109 opus/48000/2\na=fmtp:109 minptime=10\n"

        assertEquals(
            answer.replace("minptime=10", "minptime=10;stereo=1"),
            StereoSdp.enable(offer, answer),
        )
    }

    @Test
    fun `garbage in either is not a failure`() {
        assertEquals("nonsense", StereoSdp.enable("m=audio\na=fmtp:", "nonsense"))
        assertEquals("", StereoSdp.enable(sdp(audio("0", "stereo=1")), ""))
    }
}
