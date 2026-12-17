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

import android.util.Log
import io.getstream.agents.android.voice.internal.sfu.proto.models.Error as SfuError
import io.getstream.agents.android.voice.internal.sfu.proto.models.ErrorCode
import io.getstream.agents.android.voice.internal.sfu.proto.models.PeerType
import io.getstream.agents.android.voice.internal.sfu.proto.signal.ICERestartRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SendAnswerRequest
import io.getstream.agents.android.voice.internal.sfu.twirp.SfuSignalException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class SubscriberTest {
    private val peer = ScriptedPeer()
    private val signal = FakeSignalClient()
    private val subscriber = Subscriber(peer, signal, sessionId = { "session-1" })

    private val stereoOffer =
        "v=0\r\no=- 5 2 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\n" +
            "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=mid:0\r\na=sendonly\r\n" +
            "a=msid:prefix:TRACK_TYPE_AUDIO track-1\r\n" +
            "a=rtpmap:111 opus/48000/2\r\na=fmtp:111 minptime=10;stereo=1;useinbandfec=1\r\n"

    private val videoSection =
        "m=video 9 UDP/TLS/RTP/SAVPF 96\r\na=mid:1\r\na=sendonly\r\na=rtpmap:96 VP8/90000\r\n"

    @Test
    fun `the offer is answered with stereo, set locally and sent with the session id`() = runTest {
        subscriber.onOffer(stereoOffer)

        val request = signal.sent<SendAnswerRequest>().single()
        assertEquals(PeerType.PEER_TYPE_SUBSCRIBER, request.peer_type)
        assertEquals("session-1", request.session_id)
        assertTrue("a=fmtp:111 minptime=10;useinbandfec=1;stereo=1\r\n" in request.sdp)
        assertEquals(SdpKind.OFFER to stereoOffer, peer.remote)
        assertEquals(SdpKind.ANSWER to request.sdp, peer.local)
    }

    @Test
    fun `a mono offer is answered as WebRTC answered it`() = runTest {
        subscriber.onOffer(stereoOffer.replace(";stereo=1", ""))

        assertEquals(ScriptedPeer.MONO_ANSWER, signal.sent<SendAnswerRequest>().single().sdp)
    }

    @Test
    fun `an offer with video is still answered, with a warning`() = runTest {
        val before = Log.logged.size

        subscriber.onOffer(stereoOffer + videoSection)

        assertEquals(1, signal.sent<SendAnswerRequest>().size)
        val warnings = Log.logged.drop(before).filter { it.priority == Log.WARN }
        assertTrue(warnings.any { "video" in it.message.orEmpty() })
        assertTrue(
            warnings.none { "a=" in it.message.orEmpty() || "127.0.0.1" in it.message.orEmpty() }
        )
    }

    @Test
    fun `WebRTC refusing the offer sends no answer`() = runTest {
        peer.failNextSet = "bad offer"

        assertFailsWith<RtcException> { subscriber.onOffer(stereoOffer) }

        assertTrue(signal.requests.isEmpty())
        assertNull(peer.local)
    }

    @Test
    fun `an ICE restart asks the SFU for the subscriber`() = runTest {
        subscriber.restartIce()

        assertEquals(
            ICERestartRequest(session_id = "session-1", peer_type = PeerType.PEER_TYPE_SUBSCRIBER),
            signal.sent<ICERestartRequest>().single(),
        )
    }

    @Test
    fun `a refused ICE restart throws the SFU's error`() = runTest {
        val refusal = SfuError(code = ErrorCode.ERROR_CODE_PARTICIPANT_NOT_FOUND, message = "gone")
        signal.refuseNext = refusal

        val error = assertFailsWith<SfuSignalException> { subscriber.restartIce() }

        assertEquals(refusal, error.error)
    }
}
