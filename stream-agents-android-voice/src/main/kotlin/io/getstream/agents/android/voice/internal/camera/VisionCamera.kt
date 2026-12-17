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

package io.getstream.agents.android.voice.internal.camera

import android.graphics.SurfaceTexture
import kotlinx.coroutines.flow.StateFlow

/** This device's camera, sampled for the agent and shown in a preview, never sent on the call. */
internal interface VisionCamera {
    val state: StateFlow<CameraState>

    /** What the preview shows, or null while the camera is not on. */
    val preview: StateFlow<PreviewGeometry?>

    /** Turns the camera on, unless it is on or opening. Any thread. */
    fun start()

    /** Turns the camera off, unless it is off. Any thread; never waits for it to close. */
    fun stop()

    /** Draws the preview into [texture], in place of any other. Main thread. */
    fun attachPreview(texture: SurfaceTexture)

    /** Stops drawing into [texture], if it is the one attached. */
    fun detachPreview(texture: SurfaceTexture)
}
