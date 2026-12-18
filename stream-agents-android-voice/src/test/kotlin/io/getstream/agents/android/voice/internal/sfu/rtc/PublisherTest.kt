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

import io.getstream.agents.android.voice.internal.sfu.proto.models.Error as SfuError
import io.getstream.agents.android.voice.internal.sfu.proto.models.ErrorCode
import io.getstream.agents.android.voice.internal.sfu.proto.models.TrackInfo
import io.getstream.agents.android.voice.internal.sfu.proto.models.TrackType
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SetPublisherRequest
import io.getstream.agents.android.voice.internal.sfu.twirp.SfuSignalException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest

class PublisherTest {
    private val peer = ScriptedPeer()
    private val signal = FakeSignalClient()
    private var session = "session-1"
    private val publisher = Publisher(peer, signal, sessionId = { session })

    private fun audioTrack(mid: String = "0", id: String = "mic", muted: Boolean = false) =
        TrackInfo(track_id = id, track_type = TrackType.TRACK_TYPE_AUDIO, mid = mid, muted = muted)

    @Test
    fun `the offer goes to the SFU with the session id and one audio track by its mid`() = runTest {
        peer.addAudio(FakeLocalAudio("mic"))

        publisher.negotiate()

        val request = signal.sent<SetPublisherRequest>().single()
        assertEquals("session-1", request.session_id)
        assertEquals(listOf(audioTrack()), request.tracks)
        assertEquals(SdpKind.OFFER to request.sdp, peer.local)
        assertEquals(SdpKind.ANSWER to FakeSignalClient.PUBLISHER_ANSWER, peer.remote)
        assertEquals(listOf(audioTrack()), publisher.announcedTracks())
    }

    @Test
    fun `an ICE restart offers new credentials and reads the session id again`() = runTest {
        peer.addAudio(FakeLocalAudio("mic"))
        publisher.negotiate()
        session = "session-1b"

        publisher.negotiate(iceRestart = true)

        val (first, restart) = signal.sent<SetPublisherRequest>()
        assertNotEquals(first.sdp, restart.sdp)
        assertTrue("a=ice-ufrag:ufrag1" in restart.sdp)
        assertEquals("session-1b", restart.session_id)
        assertEquals(listOf(audioTrack()), restart.tracks)
    }

    @Test
    fun `with no audio added nothing is sent and nothing is announced`() = runTest {
        publisher.negotiate()

        assertTrue(signal.requests.isEmpty())
        assertNull(peer.local)
        assertEquals(emptyList(), publisher.announcedTracks())
    }

    @Test
    fun `a refusal throws and leaves the answer unset and the last tracks announced`() = runTest {
        peer.addAudio(FakeLocalAudio("mic"))
        publisher.negotiate()
        peer.addAudio(FakeLocalAudio("second"))
        signal.refuseNext =
            SfuError(code = ErrorCode.ERROR_CODE_REQUEST_VALIDATION_FAILED, message = "no")

        val error = assertFailsWith<SfuSignalException> { publisher.negotiate() }

        assertEquals("SetPublisher", error.rpc)
        assertEquals(2, signal.sent<SetPublisherRequest>().last().tracks.size)
        assertEquals(SdpKind.ANSWER to FakeSignalClient.PUBLISHER_ANSWER, peer.remote)
        assertEquals(listOf(audioTrack()), publisher.announcedTracks())
    }

    @Test
    fun `WebRTC refusing the offer sends nothing`() = runTest {
        peer.addAudio(FakeLocalAudio("mic"))
        peer.failNextSet = "bad offer"

        assertFailsWith<RtcException> { publisher.negotiate() }

        assertTrue(signal.requests.isEmpty())
    }

    @Test
    fun `announced tracks say whether the microphone is muted`() = runTest {
        peer.addAudio(FakeLocalAudio("mic"))
        publisher.negotiate()

        assertEquals(listOf(audioTrack(muted = true)), publisher.announcedTracks(muted = true))
    }
}
