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

import io.getstream.agents.android.voice.internal.sfu.proto.models.TrackInfo
import io.getstream.agents.android.voice.internal.sfu.proto.models.TrackType
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SetPublisherRequest
import io.getstream.agents.android.voice.internal.sfu.twirp.SignalClient
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The publishing side of a call: offers the microphone's send-only audio to the SFU and takes its
 * answer. One negotiation runs at a time. A failed one throws, `SfuSignalException` for the SFU's
 * refusal and [RtcException] for WebRTC's, and leaves the last answer in place.
 */
internal class Publisher(
    private val peer: PublisherPeer,
    private val signal: SignalClient,
    private val sessionId: () -> String,
) {
    private val negotiating = Mutex()

    /** The offer the SFU last accepted the tracks of, which [announcedTracks] reads. */
    @Volatile private var announcedOffer: String? = null

    /**
     * Offer → local description → `SetPublisher` with the session id and the audio track by its mid
     * → the SFU's answer as the remote description. With [iceRestart], the offer gathers new ICE
     * credentials. The track is announced with [muted] as the microphone is now: the SFU takes what
     * an offer says over what it was told before. Nothing is sent while no audio track is added.
     */
    suspend fun negotiate(iceRestart: Boolean = false, muted: Boolean = false) {
        negotiating.withLock {
            val offer = peer.createOffer(iceRestart)
            val tracks = tracksOf(offer, muted)
            if (tracks.isEmpty()) {
                rtcWarn("The publisher has no audio to offer; nothing was negotiated.")
                return
            }
            peer.setLocal(SdpKind.OFFER, offer)
            val response =
                signal.setPublisher(
                    SetPublisherRequest(sdp = offer, session_id = sessionId(), tracks = tracks)
                )
            announcedOffer = offer
            peer.setRemote(SdpKind.ANSWER, response.sdp)
        }
    }

    /**
     * The tracks the last accepted offer announced, for a reconnect's `announced_tracks`, with
     * [muted] as the microphone is now. Empty before the first negotiation.
     */
    fun announcedTracks(muted: Boolean = false): List<TrackInfo> =
        announcedOffer?.let { tracksOf(it, muted) }.orEmpty()

    private fun tracksOf(offer: String, muted: Boolean): List<TrackInfo> =
        SdpTracks.sentAudio(offer).mapNotNull { media ->
            val mid = media.mid ?: return@mapNotNull null
            TrackInfo(
                track_id = media.msidTrack.orEmpty(),
                track_type = TrackType.TRACK_TYPE_AUDIO,
                mid = mid,
                muted = muted,
            )
        }
}
