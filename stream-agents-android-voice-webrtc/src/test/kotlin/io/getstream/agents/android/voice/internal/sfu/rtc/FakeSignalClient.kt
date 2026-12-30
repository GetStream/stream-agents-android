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
import io.getstream.agents.android.voice.internal.sfu.twirp.SfuSignalException
import io.getstream.agents.android.voice.internal.sfu.twirp.SignalClient
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The SFU's signalling calls with no network: it keeps every request it was sent, in order, and
 * answers as scripted. As the real client does, a call the SFU refused throws [SfuSignalException]
 * with the SFU's error.
 */
internal class FakeSignalClient(
    /** The SDP `SetPublisher` answers with. */
    var publisherAnswer: String = PUBLISHER_ANSWER
) : SignalClient {
    /** Every request, oldest first. */
    val requests: MutableList<Any> = CopyOnWriteArrayList()

    /** When set, the next call is refused with this error. */
    var refuseNext: SfuError? = null

    inline fun <reified T> sent(): List<T> = requests.filterIsInstance<T>()

    override suspend fun setPublisher(request: SetPublisherRequest): SetPublisherResponse {
        record("SetPublisher", request)
        return SetPublisherResponse(sdp = publisherAnswer, session_id = request.session_id)
    }

    override suspend fun sendAnswer(request: SendAnswerRequest): SendAnswerResponse {
        record("SendAnswer", request)
        return SendAnswerResponse()
    }

    override suspend fun iceTrickle(request: ICETrickle): ICETrickleResponse {
        record("IceTrickle", request)
        return ICETrickleResponse()
    }

    override suspend fun updateMuteStates(
        request: UpdateMuteStatesRequest
    ): UpdateMuteStatesResponse {
        record("UpdateMuteStates", request)
        return UpdateMuteStatesResponse()
    }

    override suspend fun iceRestart(request: ICERestartRequest): ICERestartResponse {
        record("IceRestart", request)
        return ICERestartResponse()
    }

    private fun record(rpc: String, request: Any) {
        requests += request
        refuseNext?.let {
            refuseNext = null
            throw SfuSignalException(rpc, httpStatus = 200, error = it)
        }
    }

    companion object {
        const val PUBLISHER_ANSWER: String =
            "v=0\r\no=- 9 2 IN IP4 127.0.0.1\r\ns=-\r\nt=0 0\r\n" +
                "m=audio 9 UDP/TLS/RTP/SAVPF 111\r\na=mid:0\r\na=recvonly\r\n" +
                "a=rtpmap:111 opus/48000/2\r\n"
    }
}
