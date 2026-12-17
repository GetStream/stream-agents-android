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

import io.getstream.agents.android.voice.internal.sfu.proto.models.PeerType
import io.getstream.agents.android.voice.internal.sfu.proto.signal.ICERestartRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SendAnswerRequest
import io.getstream.agents.android.voice.internal.sfu.twirp.SignalClient
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The receiving side of a call: answers the SFU's offers, asking for stereo where the SFU offers
 * it, and asks the SFU to restart ICE. One offer is answered at a time.
 */
internal class Subscriber(
    private val peer: SubscriberPeer,
    private val signal: SignalClient,
    private val sessionId: () -> String,
) {
    private val answering = Mutex()

    /**
     * The SFU's offer → remote description → answer, stereo where offered → local description →
     * `SendAnswer`. A video section in the offer is answered as WebRTC answers it, which the
     * audio-only build rejects; that is logged and is not a failure.
     */
    suspend fun onOffer(sdp: String) {
        answering.withLock {
            if (SdpTracks.hasVideo(sdp)) {
                rtcWarn("The SFU offered video to an audio-only call; it is declined.")
            }
            peer.setRemote(SdpKind.OFFER, sdp)
            val answer = StereoSdp.enable(offer = sdp, answer = peer.createAnswer())
            peer.setLocal(SdpKind.ANSWER, answer)
            signal.sendAnswer(
                    SendAnswerRequest(
                        peer_type = PeerType.PEER_TYPE_SUBSCRIBER,
                        sdp = answer,
                        session_id = sessionId(),
                    )
                )
        }
    }

    /** Asks the SFU to restart ICE on this side; its new offer comes as a subscriber offer. */
    suspend fun restartIce() {
        signal.iceRestart(
            ICERestartRequest(session_id = sessionId(), peer_type = PeerType.PEER_TYPE_SUBSCRIBER)
        )
    }
}
