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

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import io.getstream.agents.android.core.CameraFrames
import io.getstream.agents.android.core.InternalAgentsApi
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** A camera's still, made into the picture the agent is shown. */
internal object JpegFrames {
    /**
     * [jpeg] upright, at most [longest] on its longest side, encoded again at [quality], with no
     * EXIF. A camera may turn the pixels itself or only say in EXIF which way is up, so the picture
     * is always decoded and turned as its EXIF says. Null for bytes that are not a picture: that
     * frame is skipped.
     */
    fun normalize(
        jpeg: ByteArray,
        longest: Int = CameraFrames.LONGEST_SIDE,
        quality: Int = CameraFrames.QUALITY,
    ): ByteArray? =
        try {
            encode(jpeg, longest, quality)
        } catch (e: IOException) {
            null
        } catch (e: RuntimeException) {
            // A codec that gives up on a picture is a frame not kept; the next one is tried.
            null
        }

    private fun encode(jpeg: ByteArray, longest: Int, quality: Int): ByteArray? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        val width = bounds.outWidth
        val height = bounds.outHeight
        if (width <= 0 || height <= 0) return null

        // Decoded at the largest power-of-two step down that still covers [longest], then scaled
        // the rest of the way: a 12 MP still never sits in memory at full size.
        var sample = 1
        while (max(width, height) / (sample * 2) >= longest) sample *= 2
        val decoded =
            BitmapFactory.decodeByteArray(
                jpeg,
                0,
                jpeg.size,
                BitmapFactory.Options().apply { inSampleSize = sample },
            ) ?: return null

        val scale = min(1f, longest.toFloat() / max(decoded.width, decoded.height))
        val scaled =
            if (scale < 1f) {
                Bitmap.createScaledBitmap(
                        decoded,
                        max(1, (decoded.width * scale).roundToInt()),
                        max(1, (decoded.height * scale).roundToInt()),
                        true,
                    )
                    .also { if (it !== decoded) decoded.recycle() }
            } else {
                decoded
            }

        val turn = upright(orientation(jpeg))
        val upright =
            if (turn.isIdentity) {
                scaled
            } else {
                Bitmap.createBitmap(scaled, 0, 0, scaled.width, scaled.height, turn, true).also {
                    if (it !== scaled) scaled.recycle()
                }
            }

        val out = ByteArrayOutputStream()
        try {
            if (!upright.compress(Bitmap.CompressFormat.JPEG, quality, out)) return null
        } finally {
            upright.recycle()
        }
        return out.toByteArray()
    }

    /** The EXIF orientation, or normal when there is none or it cannot be read. */
    private fun orientation(jpeg: ByteArray): Int =
        try {
            ExifInterface(ByteArrayInputStream(jpeg))
                .getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        } catch (e: IOException) {
            ExifInterface.ORIENTATION_NORMAL
        }

    /** What turns a picture with EXIF [orientation] upright, mirrored ones included. */
    private fun upright(orientation: Int): Matrix =
        Matrix().apply {
            when (orientation) {
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> {
                    setRotate(90f)
                    postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                ExifInterface.ORIENTATION_TRANSVERSE -> {
                    setRotate(-90f)
                    postScale(-1f, 1f)
                }
                ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
            }
        }
}
