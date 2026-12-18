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

import io.getstream.agents.android.voice.internal.sfu.audio.AudioRouting
import io.getstream.agents.android.voice.internal.sfu.coordinator.CoordinatorJoin
import io.getstream.agents.android.voice.internal.sfu.coordinator.CoordinatorLink
import io.getstream.agents.android.voice.internal.sfu.rtc.PeerFactory
import okhttp3.OkHttpClient

/**
 * What one [SfuCall] is built from.
 *
 * @param http carries the SFU socket and its signalling calls: the app's client.
 * @param join asks the coordinator for an SFU.
 * @param link the coordinator socket's connection id and the call's end, when there is one.
 * @param peers the call's WebRTC, which [SfuCall.leave] disposes: a call joined again needs a new
 *   one.
 * @param audio where the call's audio is routed. The call never starts or stops it itself; whoever
 *   joins does, around [SfuCall.join] and [SfuCall.leave].
 * @param clientHeaderLong the long `X-Stream-Client`, for the SFU socket.
 * @param clientHeaderShort the short one, for the SFU's signalling calls.
 * @param network the device's default network: a change of it reconnects the call, and a reconnect
 *   waits while there is none.
 * @param offlineLimitMs how long a call that lost the SFU waits for a network before it gives up.
 * @param joinLimitMs how long a first join may take, with its tries and its waits for a network.
 * @param reconnectAnswerMs how long a reconnect waits for the SFU to answer on a socket that
 *   opened, before it gives that try up.
 */
internal class SfuDependencies(
    val http: OkHttpClient,
    val join: CoordinatorJoin,
    val link: CoordinatorLink,
    val peers: PeerFactory,
    val audio: AudioRouting,
    val clientHeaderLong: String,
    val clientHeaderShort: String,
    val network: NetworkSignal = NoNetworkSignal,
    val offlineLimitMs: Long = SfuCall.OFFLINE_LIMIT_MS,
    val reconnectAnswerMs: Long = SfuCall.RECONNECT_ANSWER_MS,
    val joinLimitMs: Long = SfuCall.JOIN_LIMIT_MS,
)
