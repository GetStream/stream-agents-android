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

package io.getstream.agents.android.voice.internal.camera

import io.getstream.agents.android.core.CameraFrames
import io.getstream.agents.android.core.InternalAgentsApi
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Which way a camera faces. A camera on a cable faces neither and is not used. */
internal enum class Lens {
    BACK,
    FRONT,
}

/** A picture's size in pixels, as a camera lists it: landscape, width first. */
internal data class Size(val width: Int, val height: Int) {
    val longest: Int
        get() = max(width, height)

    val shortest: Int
        get() = min(width, height)

    val area: Long
        get() = width.toLong() * height

    /** The longest side over the shortest, so a size and its portrait twin compare equal. */
    val ratio: Double
        get() = if (shortest == 0) 0.0 else longest.toDouble() / shortest
}

/** What a camera says about itself, read from its `CameraCharacteristics`. */
internal data class CameraInfo(
    val id: String,
    val lens: Lens,
    val sensorOrientation: Int,
    /** Sizes it writes `ImageFormat.JPEG` at. */
    val jpegSizes: List<Size>,
    /** Sizes it draws to a `SurfaceTexture` at. */
    val previewSizes: List<Size>,
    /** Sizes it writes `ImageFormat.YUV_420_888` at. */
    val keepAliveSizes: List<Size>,
)

/** The camera chosen, and the size of each picture it is asked for. */
internal data class CameraSpec(
    val id: String,
    val lens: Lens,
    val sensorOrientation: Int,
    val jpegSize: Size,
    val previewSize: Size,
    val keepAliveSize: Size,
)

/** Which camera the agent looks through, and at what sizes. */
internal object CameraChooser {
    /** The widest the preview is asked for: what a phone shows it at, and cheap to draw. */
    private val PREVIEW_AT_MOST = Size(1280, 720)

    /** The least a preview of another shape is asked for, on its short side. */
    private const val PREVIEW_AT_LEAST = 320

    /** The least the camera runs at while nothing shows it. */
    private val KEEP_ALIVE_AT_LEAST = Size(320, 240)

    private const val WIDE = 16.0 / 9.0
    private const val SAME_SHAPE = 0.02

    /**
     * The first back camera that can do all three pictures, else the first such front camera, else
     * null: this device has no camera to look through.
     *
     * - The still is the largest 16:9 size no longer than [longest], else the largest of any shape
     *   no longer than it, else the smallest there is, scaled down after.
     * - The preview is the largest size of the still's shape within 1280×720, so what the person
     *   sees is what the agent sees, else the smallest at least 320 on its short side.
     * - While nothing shows the preview, the camera keeps running into the smallest YUV size of at
     *   least 320×240, so exposure and focus stay settled for the next still.
     */
    fun choose(cameras: List<CameraInfo>, longest: Int = CameraFrames.LONGEST_SIDE): CameraSpec? {
        val usable =
            cameras.filter {
                it.jpegSizes.isNotEmpty() &&
                    it.previewSizes.isNotEmpty() &&
                    it.keepAliveSizes.isNotEmpty()
            }
        val camera =
            usable.firstOrNull { it.lens == Lens.BACK }
                ?: usable.firstOrNull { it.lens == Lens.FRONT }
                ?: return null
        val jpeg = jpegSize(camera.jpegSizes, longest)
        return CameraSpec(
            id = camera.id,
            lens = camera.lens,
            sensorOrientation = camera.sensorOrientation,
            jpegSize = jpeg,
            previewSize = previewSize(camera.previewSizes, jpeg),
            keepAliveSize = keepAliveSize(camera.keepAliveSizes),
        )
    }

    private fun jpegSize(sizes: List<Size>, longest: Int): Size {
        val fitting = sizes.filter { it.longest <= longest }
        return fitting.filter { sameShape(it.ratio, WIDE) }.maxByOrNull { it.area }
            ?: fitting.maxByOrNull { it.area }
            ?: sizes.minBy { it.area }
    }

    private fun previewSize(sizes: List<Size>, jpeg: Size): Size =
        sizes
            .filter {
                sameShape(it.ratio, jpeg.ratio) &&
                    it.longest <= PREVIEW_AT_MOST.longest &&
                    it.shortest <= PREVIEW_AT_MOST.shortest
            }
            .maxByOrNull { it.area }
            ?: sizes.filter { it.shortest >= PREVIEW_AT_LEAST }.minByOrNull { it.area }
            ?: sizes.minBy { it.area }

    private fun keepAliveSize(sizes: List<Size>): Size =
        sizes
            .filter {
                it.longest >= KEEP_ALIVE_AT_LEAST.longest &&
                    it.shortest >= KEEP_ALIVE_AT_LEAST.shortest
            }
            .minByOrNull { it.area } ?: sizes.maxBy { it.area }

    private fun sameShape(a: Double, b: Double) = abs(a - b) < SAME_SHAPE
}
