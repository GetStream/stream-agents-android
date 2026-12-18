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

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.ExifInterface
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What a camera's still becomes, through Android's real codecs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class JpegFramesTest {
    /** A [width] by [height] JPEG, red on its left half and blue on its right. */
    private fun jpeg(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.BLUE)
        canvas.drawRect(0f, 0f, width / 2f, height.toFloat(), Paint().apply { color = Color.RED })
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 95, out)
        bitmap.recycle()
        return out.toByteArray()
    }

    /** [jpeg] saying in EXIF that it has to be turned [orientation] to stand upright. */
    private fun withExif(jpeg: ByteArray, orientation: Int): ByteArray {
        val file = File.createTempFile("still", ".jpg")
        try {
            file.writeBytes(jpeg)
            ExifInterface(file.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                saveAttributes()
            }
            return file.readBytes()
        } finally {
            file.delete()
        }
    }

    private fun decode(jpeg: ByteArray): Bitmap =
        assertNotNull(BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size))

    private fun Bitmap.isRedAt(x: Int, y: Int): Boolean {
        val pixel = getPixel(x, y)
        return Color.red(pixel) > 180 && Color.blue(pixel) < 80
    }

    private fun Bitmap.isBlueAt(x: Int, y: Int): Boolean {
        val pixel = getPixel(x, y)
        return Color.blue(pixel) > 180 && Color.red(pixel) < 80
    }

    @Test
    fun anUprightStillKeepsItsSizeAndSides() {
        val still = decode(assertNotNull(JpegFrames.normalize(jpeg(80, 40))))

        assertEquals(80 to 40, still.width to still.height)
        assertTrue(still.isRedAt(10, 20))
        assertTrue(still.isBlueAt(70, 20))
    }

    @Test
    fun aStillTurnedAQuarterClockwiseInExifStandsUpright() {
        val still =
            decode(
                assertNotNull(
                    JpegFrames.normalize(
                        withExif(jpeg(80, 40), ExifInterface.ORIENTATION_ROTATE_90)
                    )
                )
            )

        // Turned a quarter clockwise, the left half becomes the top.
        assertEquals(40 to 80, still.width to still.height)
        assertTrue(still.isRedAt(20, 10))
        assertTrue(still.isBlueAt(20, 70))
    }

    @Test
    fun aStillTurnedAQuarterAnticlockwiseInExifStandsUpright() {
        val still =
            decode(
                assertNotNull(
                    JpegFrames.normalize(
                        withExif(jpeg(80, 40), ExifInterface.ORIENTATION_ROTATE_270)
                    )
                )
            )

        assertEquals(40 to 80, still.width to still.height)
        assertTrue(still.isBlueAt(20, 10))
        assertTrue(still.isRedAt(20, 70))
    }

    @Test
    fun aStillUpsideDownInExifStandsUpright() {
        val still =
            decode(
                assertNotNull(
                    JpegFrames.normalize(
                        withExif(jpeg(80, 40), ExifInterface.ORIENTATION_ROTATE_180)
                    )
                )
            )

        assertEquals(80 to 40, still.width to still.height)
        assertTrue(still.isBlueAt(10, 20))
        assertTrue(still.isRedAt(70, 20))
    }

    @Test
    fun theStillKeptCarriesNoOrientationOfItsOwn() {
        val kept =
            assertNotNull(
                JpegFrames.normalize(withExif(jpeg(80, 40), ExifInterface.ORIENTATION_ROTATE_90))
            )

        // No tag at all reads as undefined here; either way nothing turns the picture again.
        val orientation =
            ExifInterface(ByteArrayInputStream(kept))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        assertTrue(
            orientation == ExifInterface.ORIENTATION_NORMAL ||
                orientation == ExifInterface.ORIENTATION_UNDEFINED,
            "orientation $orientation",
        )
    }

    @Test
    fun aLargeStillIsScaledSoItsLongestSideFits() {
        val still = decode(assertNotNull(JpegFrames.normalize(jpeg(4000, 3000))))

        assertEquals(1024 to 768, still.width to still.height)
    }

    @Test
    fun aLargeTurnedStillIsScaledAndTurned() {
        val still =
            decode(
                assertNotNull(
                    JpegFrames.normalize(
                        withExif(jpeg(1920, 1080), ExifInterface.ORIENTATION_ROTATE_90)
                    )
                )
            )

        assertEquals(576 to 1024, still.width to still.height)
    }

    @Test
    fun bytesThatAreNoPictureAreNone() {
        assertNull(JpegFrames.normalize(ByteArray(0)))
        assertNull(JpegFrames.normalize(ByteArray(512) { it.toByte() }))
    }
}
