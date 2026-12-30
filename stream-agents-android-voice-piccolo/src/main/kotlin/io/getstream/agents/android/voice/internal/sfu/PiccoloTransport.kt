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
import io.getstream.agents.android.voice.transport.VoiceCall
import io.getstream.agents.android.voice.transport.VoiceCallRequest
import io.getstream.agents.android.voice.transport.VoiceTransport

/** Voice over Piccolo. Named in `META-INF/services`, which is how it is found. */
internal class PiccoloTransport : VoiceTransport {
    override val needsMicrophoneAlone: Boolean = true

    override fun call(request: VoiceCallRequest): VoiceCall {
        val link =
            piccoloLink(
                context = request.context,
                coordinator = request.coordinator,
                connectionId = request.connectionId,
                network = request.network,
            )
        link.onRemoteMute = { request.onRemoteMute(link) }
        return link
    }
}
