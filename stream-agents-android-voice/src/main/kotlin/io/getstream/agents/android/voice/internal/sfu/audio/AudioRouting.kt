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

package io.getstream.agents.android.voice.internal.sfu.audio

/**
 * Where a call's audio is played and recorded from, for as long as the call runs.
 *
 * [start] puts the device in `MODE_IN_COMMUNICATION` and takes audio focus; [stop] gives focus back
 * and returns the device to the mode it had before, `MODE_NORMAL` when that was a call mode.
 */
internal interface AudioRouting {
    /**
     * Starts routing the call's audio. A Bluetooth or wired headset wins when one is connected;
     * otherwise the speaker when [preferSpeaker], else the earpiece. Calling it again while started
     * changes nothing.
     */
    fun start(preferSpeaker: Boolean = true)

    /** Stops routing and restores what [start] changed. Calling it while stopped does nothing. */
    fun stop()
}
