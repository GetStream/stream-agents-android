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

package io.getstream.agents.android.voice.internal.sfu.twirp

import io.getstream.agents.android.voice.internal.sfu.proto.models.ICETrickle
import io.getstream.agents.android.voice.internal.sfu.proto.signal.ICERestartRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.ICERestartResponse
import io.getstream.agents.android.voice.internal.sfu.proto.signal.ICETrickleResponse
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SendAnswerRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SendAnswerResponse
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SetPublisherRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SetPublisherResponse
import io.getstream.agents.android.voice.internal.sfu.proto.signal.UpdateMuteStatesRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.UpdateMuteStatesResponse

/**
 * The SFU's signalling calls an audio call makes, beside its socket.
 *
 * Each returns the SFU's answer only when it carries no error. Anything else, an error in the
 * answer, an HTTP status or a lost connection, is thrown as [SfuSignalException], once the calls
 * worth trying again have been.
 */
internal interface SignalClient {
    /** Sends the publisher's offer and announces its tracks; the answer holds the SFU's SDP. */
    suspend fun setPublisher(request: SetPublisherRequest): SetPublisherResponse

    /** Answers a subscriber offer the socket brought. */
    suspend fun sendAnswer(request: SendAnswerRequest): SendAnswerResponse

    /** Sends one of this device's ICE candidates for either peer connection. */
    suspend fun iceTrickle(request: ICETrickle): ICETrickleResponse

    /** Tells the SFU which of this device's tracks are muted. */
    suspend fun updateMuteStates(request: UpdateMuteStatesRequest): UpdateMuteStatesResponse

    /** Asks the SFU to restart ICE on its side of a peer connection. */
    suspend fun iceRestart(request: ICERestartRequest): ICERestartResponse
}
