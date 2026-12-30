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

@file:OptIn(InternalAgentsApi::class)

package io.getstream.agents.android.voice.internal.sfu

import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.internal.sfu.coordinator.CoreCoordinatorLink
import io.getstream.agents.android.voice.internal.sfu.rtc.RtcFactory
import io.getstream.agents.android.voice.transport.VoiceCall
import io.getstream.agents.android.voice.transport.VoiceCallRequest
import io.getstream.agents.android.voice.transport.VoiceTransport

/** Voice over the audio-only WebRTC. Named in `META-INF/services`, which is how it is found. */
internal class WebRtcTransport : VoiceTransport {
    override val needsMicrophoneAlone: Boolean = false

    override fun call(request: VoiceCallRequest): VoiceCall =
        SfuCall(
            request.scope,
            SfuDependencies(
                http = request.http,
                join = request.coordinator,
                link = CoreCoordinatorLink(request.connectionId),
                peers = RtcFactory(request.context),
                clientHeaderLong = request.clientHeader,
                clientHeaderShort = request.shortClientHeader,
                network = request.network,
            ),
        )
}
