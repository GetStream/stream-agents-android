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

package io.getstream.agents.android.voice.internal.sfu

import io.getstream.agents.android.voice.internal.sfu.proto.event.JoinRequest
import io.getstream.agents.android.voice.internal.sfu.proto.event.ReconnectDetails
import io.getstream.agents.android.voice.internal.sfu.proto.models.TrackInfo
import io.getstream.agents.android.voice.internal.sfu.proto.models.WebsocketReconnectStrategy

/**
 * The join requests an audio call sends as the first frame of each SFU socket. The offers are the
 * capabilities of one audio transceiver each, never video.
 */
internal object JoinRequests {
    /** The first join of a session. */
    fun first(
        token: String,
        sessionId: String,
        unifiedSessionId: String,
        subscriberSdp: String,
        publisherSdp: String,
    ): JoinRequest =
        JoinRequest(
            token = token,
            session_id = sessionId,
            unified_session_id = unifiedSessionId,
            subscriber_sdp = subscriberSdp,
            publisher_sdp = publisherSdp,
            client_details = SfuClientDetails.clientDetails(),
        )

    /**
     * A fast reconnect: the same [sessionId] back on the SFU it was on ([fromSfuId]), with the
     * tracks it [announced] and no video subscriptions, since an audio call has none.
     */
    fun fast(
        token: String,
        sessionId: String,
        unifiedSessionId: String,
        subscriberSdp: String,
        publisherSdp: String,
        announced: List<TrackInfo>,
        attempt: Int,
        fromSfuId: String,
    ): JoinRequest =
        first(token, sessionId, unifiedSessionId, subscriberSdp, publisherSdp)
            .copy(
                reconnect_details =
                    ReconnectDetails(
                        strategy = WebsocketReconnectStrategy.WEBSOCKET_RECONNECT_STRATEGY_FAST,
                        announced_tracks = announced,
                        subscriptions = emptyList(),
                        reconnect_attempt = attempt,
                        from_sfu_id = fromSfuId,
                    )
            )
}
