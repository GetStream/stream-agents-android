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

import android.graphics.Matrix
import kotlin.math.max

/**
 * What the preview's pictures are: [bufferSize] as the camera writes them (landscape), from a
 * sensor mounted at [sensorOrientation], [mirror]ed when the lens faces the person.
 */
internal data class PreviewGeometry(
    val bufferSize: Size,
    val sensorOrientation: Int,
    val mirror: Boolean,
)

/** Where a `TextureView` draws the camera's preview. */
internal object PreviewTransform {
    /**
     * The `TextureView.setTransform` matrix that shows [geometry]'s picture upright on a display
     * turned [displayRotationDegrees], filling a [viewWidth] by [viewHeight] view and cropping the
     * picture's edges rather than leaving bars.
     *
     * The camera service already turns the picture for the sensor's mounting and mirrors a front
     * lens, for a display in its natural orientation, and the view stretches that over its bounds.
     * So this undoes the stretch, turns the picture back against the display's rotation, and
     * scales it to cover the view, all about the view's centre. A front lens stays mirrored, as the
     * camera service drew it, and [PreviewGeometry.mirror] needs no flip of its own here.
     */
    fun matrix(
        viewWidth: Int,
        viewHeight: Int,
        geometry: PreviewGeometry,
        displayRotationDegrees: Int,
    ): Matrix {
        val matrix = Matrix()
        if (viewWidth <= 0 || viewHeight <= 0) return matrix
        val buffer = geometry.bufferSize
        if (buffer.width <= 0 || buffer.height <= 0) return matrix

        // The picture as the camera service hands it over: upright for the natural orientation.
        val sideways = geometry.sensorOrientation.mod(180) == 90
        val naturalWidth = (if (sideways) buffer.height else buffer.width).toFloat()
        val naturalHeight = (if (sideways) buffer.width else buffer.height).toFloat()
        // And as it stands once turned against the display.
        val rotation = displayRotationDegrees.mod(360)
        val turned = rotation.mod(180) == 90
        val shownWidth = if (turned) naturalHeight else naturalWidth
        val shownHeight = if (turned) naturalWidth else naturalHeight

        val centreX = viewWidth / 2f
        val centreY = viewHeight / 2f
        val cover = max(viewWidth / shownWidth, viewHeight / shownHeight)
        matrix.setScale(naturalWidth / viewWidth, naturalHeight / viewHeight, centreX, centreY)
        matrix.postRotate(-rotation.toFloat(), centreX, centreY)
        matrix.postScale(cover, cover, centreX, centreY)
        return matrix
    }
}
