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

package io.getstream.agents.android.voice.transport

import android.content.Context
import io.getstream.agents.android.core.InternalAgentsApi
import kotlinx.coroutines.CoroutineScope
import okhttp3.OkHttpClient

/**
 * How a voice call's audio travels. Each transport is an artifact of its own, which names its
 * implementation in `META-INF/services`; an app ships exactly one.
 */
@InternalAgentsApi
public interface VoiceTransport {
    /** Whether its call needs the microphone to itself, with no other voice call on the device. */
    public val needsMicrophoneAlone: Boolean

    /** A call to join once. Builds nothing that needs freeing before [VoiceCall.join]. */
    public fun call(request: VoiceCallRequest): VoiceCall
}

/**
 * What a transport builds a call from.
 *
 * @param context the application's.
 * @param scope what the call does in the background is a child of this.
 * @param http the app's HTTP client.
 * @param coordinator asks Stream's coordinator for an SFU.
 * @param connectionId the coordinator socket's connection id, when there is one.
 * @param clientHeader the long `X-Stream-Client`, with the device.
 * @param shortClientHeader the short one, with the product and release alone.
 * @param network the device's default network.
 * @param onRemoteMute called with the call when somebody else muted this device on it.
 */
@InternalAgentsApi
public class VoiceCallRequest(
    public val context: Context,
    public val scope: CoroutineScope,
    public val http: OkHttpClient,
    public val coordinator: CoordinatorJoin,
    public val connectionId: String?,
    public val clientHeader: String,
    public val shortClientHeader: String,
    public val network: NetworkSignal,
    public val onRemoteMute: (VoiceCall) -> Unit,
)
