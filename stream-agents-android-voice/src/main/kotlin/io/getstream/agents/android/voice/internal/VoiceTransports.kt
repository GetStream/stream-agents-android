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

package io.getstream.agents.android.voice.internal

import io.getstream.agents.android.core.AgentsException
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.transport.VoiceTransport
import java.util.ServiceLoader

/** Finds the one voice transport the app ships. */
internal object VoiceTransports {
    private const val ARTIFACTS =
        "io.getstream:stream-agents-android-voice-webrtc or " +
            "io.getstream:stream-agents-android-voice-piccolo"

    @Volatile private var installed: VoiceTransport? = null

    /**
     * The transport on the app's classpath, kept once found.
     *
     * @throws AgentsException.Configuration when there is none, or more than one.
     */
    fun installed(): VoiceTransport =
        installed
            ?: load(checkNotNull(VoiceTransport::class.java.classLoader)).also { installed = it }

    /** The one transport [loader] sees. */
    fun load(loader: ClassLoader): VoiceTransport {
        val found = ServiceLoader.load(VoiceTransport::class.java, loader).toList()
        return when (found.size) {
            0 ->
                throw AgentsException.Configuration(
                    "a voice call needs a transport: add $ARTIFACTS to the app"
                )
            1 -> found.single()
            else ->
                throw AgentsException.Configuration(
                    "a voice call uses one transport and the app has ${found.size}: " +
                        "keep only one of $ARTIFACTS"
                )
        }
    }
}
