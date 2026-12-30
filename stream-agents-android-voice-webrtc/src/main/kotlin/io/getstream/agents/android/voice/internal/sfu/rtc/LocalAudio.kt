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

import org.webrtc.AudioSource
import org.webrtc.AudioTrack

/** The microphone track a call publishes. */
internal interface LocalAudio {
    /** The track id, which the publisher's offer names in its `a=msid` line. */
    val trackId: String

    val isEnabled: Boolean

    /** False sends silence in place of the microphone; the track stays published. */
    fun setEnabled(enabled: Boolean)
}

/** [LocalAudio] over a WebRTC audio source and track, which [dispose] frees. */
internal class WebRtcLocalAudio(
    private val source: AudioSource,
    val track: AudioTrack,
    /** The media stream the track is sent in. */
    val streamId: String,
) : LocalAudio {
    @Volatile private var disposed = false

    override val trackId: String = track.id()

    override val isEnabled: Boolean
        get() = !disposed && track.enabled()

    override fun setEnabled(enabled: Boolean) {
        if (!disposed) track.setEnabled(enabled)
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        track.dispose()
        source.dispose()
    }
}
