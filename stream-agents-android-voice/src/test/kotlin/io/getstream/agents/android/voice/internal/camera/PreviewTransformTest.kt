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
import android.graphics.RectF
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Where the preview lands in its view, through Android's real `Matrix`. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PreviewTransformTest {
    /** The usual phone camera: 16:9 landscape buffers from a sensor mounted a quarter turn. */
    private val back = PreviewGeometry(Size(1280, 720), sensorOrientation = 90, mirror = false)

    /** Where the picture's bounds land in the view. */
    private fun Matrix.bounds(width: Int, height: Int) =
        RectF(0f, 0f, width.toFloat(), height.toFloat()).also { mapRect(it) }

    private fun Matrix.point(x: Float, y: Float) =
        floatArrayOf(x, y).also { mapPoints(it) }.let { it[0] to it[1] }

    private fun assertNear(expected: Float, actual: Float) =
        assertEquals(expected, actual, absoluteTolerance = 0.5f)

    private fun assertBounds(expected: RectF, actual: RectF) {
        assertNear(expected.left, actual.left)
        assertNear(expected.top, actual.top)
        assertNear(expected.right, actual.right)
        assertNear(expected.bottom, actual.bottom)
    }

    @Test
    fun aPictureOfTheViewsShapeFillsItExactly() {
        val matrix = PreviewTransform.matrix(1080, 1920, back, displayRotationDegrees = 0)

        assertBounds(RectF(0f, 0f, 1080f, 1920f), matrix.bounds(1080, 1920))
    }

    @Test
    fun aTallerViewCropsThePicturesSidesRatherThanLeavingBars() {
        // 9:16 upright, covering 1080×2400: scaled to 1350×2400 and centred.
        val matrix = PreviewTransform.matrix(1080, 2400, back, displayRotationDegrees = 0)

        assertBounds(RectF(-135f, 0f, 1215f, 2400f), matrix.bounds(1080, 2400))
    }

    @Test
    fun aTurnedDisplayTurnsThePictureBack() {
        val matrix = PreviewTransform.matrix(1920, 1080, back, displayRotationDegrees = 90)

        assertBounds(RectF(0f, 0f, 1920f, 1080f), matrix.bounds(1920, 1080))
        // The picture's top, which points where the phone's top now does, is turned to the left.
        val (x, y) = matrix.point(0f, 0f)
        assertNear(0f, x)
        assertNear(1080f, y)
    }

    @Test
    fun anUpsideDownDisplayTurnsThePictureHalfway() {
        val matrix = PreviewTransform.matrix(1080, 1920, back, displayRotationDegrees = 180)

        val (x, y) = matrix.point(0f, 0f)
        assertNear(1080f, x)
        assertNear(1920f, y)
    }

    @Test
    fun aFrontLensIsLeftAsTheCameraServiceMirroredIt() {
        val front = back.copy(sensorOrientation = 270, mirror = true)
        val values = { geometry: PreviewGeometry ->
            FloatArray(9).also {
                PreviewTransform.matrix(1080, 2400, geometry, displayRotationDegrees = 0)
                    .getValues(it)
            }
        }

        assertContentEquals(values(back), values(front))
    }

    @Test
    fun anEmptyViewIsLeftAlone() {
        assertEquals(Matrix(), PreviewTransform.matrix(0, 0, back, displayRotationDegrees = 0))
    }
}
