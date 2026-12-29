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

package io.getstream.agents.android.voice

/** How this device connects to the voice call. */
public enum class VoiceSignaling {
    /** Use WebRTC for signaling and audio. */
    WebRtc,

    /**
     * Use Piccolo for signaling and audio. Add `io.getstream.piccolo:piccolo:2.1.2` from
     * `https://raw.githubusercontent.com/GetStream/PiccoloRTC/maven` with
     * `includeModule("io.getstream.piccolo", "piccolo")`. The default WebRTC transport needs no
     * extra dependency or repository.
     */
    Piccolo;

    /** Defaults for voice calls. */
    public companion object {
        /** Use WebRTC unless the caller selects another transport. */
        public val Default: VoiceSignaling = WebRtc
    }
}
