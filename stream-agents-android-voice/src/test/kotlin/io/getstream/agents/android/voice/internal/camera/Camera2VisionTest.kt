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

import android.Manifest
import android.app.Application
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.params.StreamConfigurationMap
import io.getstream.agents.android.core.CameraFrames
import io.getstream.agents.android.core.InternalAgentsApi
import java.lang.reflect.Array as Arrays
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.flow.StateFlow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowCameraCharacteristics

/**
 * [Camera2Vision] against Robolectric's Camera2: which camera it opens, what it reports, and that
 * it lets go of everything once stopped. Real capture is checked on a device.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class Camera2VisionTest {
    private val app: Application = RuntimeEnvironment.getApplication()
    private val cameras = shadowOf(app.getSystemService(CameraManager::class.java))

    private fun allowCamera() = shadowOf(app).grantPermissions(Manifest.permission.CAMERA)

    /** A camera facing [facing] that lists a few sizes of each picture. */
    private fun addCamera(id: String, facing: Int, sensorOrientation: Int = 90) {
        val characteristics = ShadowCameraCharacteristics.newCameraCharacteristics()
        shadowOf(characteristics).apply {
            set(CameraCharacteristics.LENS_FACING, facing)
            set(CameraCharacteristics.SENSOR_ORIENTATION, sensorOrientation)
            set(
                CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP,
                streams(
                    BLOB to Size(1920, 1080),
                    BLOB to Size(1024, 576),
                    PRIVATE to Size(1920, 1080),
                    PRIVATE to Size(1280, 720),
                    YUV to Size(640, 480),
                    YUV to Size(320, 240),
                ),
            )
        }
        cameras.addCamera(id, characteristics)
    }

    /**
     * A camera's list of output sizes. Its constructor is hidden from apps, so it is reached the
     * way the camera service's own metadata builds it.
     */
    private fun streams(vararg outputs: Pair<Int, Size>): StreamConfigurationMap {
        val configuration = Class.forName("android.hardware.camera2.params.StreamConfiguration")
        val duration = Class.forName("android.hardware.camera2.params.StreamConfigurationDuration")
        val made =
            configuration.getConstructor(
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType,
            )
        val configurations = Arrays.newInstance(configuration, outputs.size)
        outputs.forEachIndexed { i, (format, size) ->
            Arrays.set(configurations, i, made.newInstance(format, size.width, size.height, false))
        }
        val none = Arrays.newInstance(duration, 0)
        // (configurations, min frame durations, stall durations, then depth, dynamic depth, HEIC
        // and JPEG/R, each as the same three, high-speed video, reprocessing, list high-res).
        val constructor =
            StreamConfigurationMap::class.java.constructors.first { it.parameterCount == 18 }
        val arguments = arrayOfNulls<Any>(18)
        arguments[0] = configurations
        arguments[1] = none
        arguments[2] = none
        arguments[17] = false
        return constructor.newInstance(*arguments) as StreamConfigurationMap
    }

    private fun <T> await(flow: StateFlow<T>, what: String, until: (T) -> Boolean): T {
        val deadline = System.nanoTime() + WAIT_NANOS
        while (!until(flow.value)) {
            check(System.nanoTime() < deadline) { "Waited for $what; still ${flow.value}" }
            Thread.sleep(10)
        }
        return flow.value
    }

    private fun cameraThreadRuns() =
        Thread.getAllStackTraces().keys.any { it.name == THREAD && it.isAlive }

    private fun awaitCameraThreadEnded() {
        val deadline = System.nanoTime() + WAIT_NANOS
        while (cameraThreadRuns()) {
            check(System.nanoTime() < deadline) { "The camera's thread is still running" }
            Thread.sleep(10)
        }
    }

    @Test
    fun aDeviceWithNoCameraFails() {
        allowCamera()
        val vision = Camera2Vision(app, CameraFrames())

        vision.start()

        assertEquals(
            CameraState.Failed(CameraFailure.NO_CAMERA),
            await(vision.state, "a failure") { it is CameraState.Failed },
        )
        awaitCameraThreadEnded()
    }

    @Test
    fun anAppWithoutTheCameraPermissionFailsWithoutOpeningIt() {
        addCamera("0", CameraCharacteristics.LENS_FACING_BACK)
        val vision = Camera2Vision(app, CameraFrames())

        vision.start()

        assertEquals(
            CameraState.Failed(CameraFailure.NO_PERMISSION),
            await(vision.state, "a failure") { it is CameraState.Failed },
        )
    }

    @Test
    fun theBackCameraOpensAndStopsAndItsThreadEnds() {
        allowCamera()
        addCamera("1", CameraCharacteristics.LENS_FACING_FRONT, sensorOrientation = 270)
        addCamera("0", CameraCharacteristics.LENS_FACING_BACK)
        val vision = Camera2Vision(app, CameraFrames())

        vision.start()

        assertEquals(
            CameraState.On(Lens.BACK),
            await(vision.state, "the camera on") {
                it is CameraState.On || it is CameraState.Failed
            },
        )
        assertEquals(
            PreviewGeometry(Size(1280, 720), sensorOrientation = 90, mirror = false),
            vision.preview.value,
        )

        vision.stop()

        await(vision.state, "the camera off") { it == CameraState.Off }
        assertNull(vision.preview.value)
        awaitCameraThreadEnded()
    }

    @Test
    fun aFrontCameraAloneIsUsedAndShownMirrored() {
        allowCamera()
        addCamera("1", CameraCharacteristics.LENS_FACING_FRONT, sensorOrientation = 270)
        val vision = Camera2Vision(app, CameraFrames())

        vision.start()

        assertEquals(
            CameraState.On(Lens.FRONT),
            await(vision.state, "the camera on") {
                it is CameraState.On || it is CameraState.Failed
            },
        )
        assertEquals(true, vision.preview.value?.mirror)
        vision.stop()
        await(vision.state, "the camera off") { it == CameraState.Off }
    }

    @Test
    fun stoppingAFailedCameraTurnsItOff() {
        allowCamera()
        val vision = Camera2Vision(app, CameraFrames())
        vision.start()
        await(vision.state, "a failure") { it is CameraState.Failed }

        vision.stop()

        await(vision.state, "the camera off") { it == CameraState.Off }
    }

    private companion object {
        const val THREAD = "stream-agents-camera"
        const val WAIT_NANOS = 5_000_000_000L

        /** The camera service's own formats a camera lists its sizes under. */
        const val BLOB = 0x21
        const val PRIVATE = 0x22
        const val YUV = ImageFormat.YUV_420_888
    }
}
