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

/** Which way a still has to be turned to stand upright. */
internal object JpegOrientation {
    /**
     * The clockwise degrees a still from a camera mounted at [sensorOrientation] is turned to stand
     * upright on a display turned [displayRotationDegrees] from its natural orientation, as the
     * WebRTC camera capturer turns its frames. A front lens turns the other way, since the display
     * turns against what it faces.
     */
    fun degrees(sensorOrientation: Int, displayRotationDegrees: Int, lens: Lens): Int =
        when (lens) {
            Lens.BACK -> (sensorOrientation - displayRotationDegrees).mod(360)
            Lens.FRONT -> (sensorOrientation + displayRotationDegrees).mod(360)
        }
}
