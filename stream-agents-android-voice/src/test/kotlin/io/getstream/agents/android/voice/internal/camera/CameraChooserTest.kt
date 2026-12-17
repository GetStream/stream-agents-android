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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class CameraChooserTest {
    private fun camera(
        id: String,
        lens: Lens,
        jpeg: List<Size> = listOf(Size(1920, 1080), Size(1024, 576), Size(640, 480)),
        preview: List<Size> = listOf(Size(1920, 1080), Size(1280, 720), Size(640, 480)),
        keepAlive: List<Size> = listOf(Size(176, 144), Size(320, 240), Size(640, 480)),
    ) = CameraInfo(id, lens, sensorOrientation = 90, jpeg, preview, keepAlive)

    @Test
    fun `the back camera is chosen over the front one`() {
        val spec = CameraChooser.choose(listOf(camera("1", Lens.FRONT), camera("0", Lens.BACK)))

        assertEquals("0", spec?.id)
        assertEquals(Lens.BACK, spec?.lens)
    }

    @Test
    fun `the front camera is chosen when there is no back one`() {
        val spec = assertNotNull(CameraChooser.choose(listOf(camera("1", Lens.FRONT))))

        assertEquals("1" to Lens.FRONT, spec.id to spec.lens)
    }

    @Test
    fun `no camera, or none that lists every picture, is none`() {
        assertNull(CameraChooser.choose(emptyList()))
        assertNull(CameraChooser.choose(listOf(camera("0", Lens.BACK, jpeg = emptyList()))))
        assertNull(CameraChooser.choose(listOf(camera("0", Lens.BACK, preview = emptyList()))))
        assertNull(CameraChooser.choose(listOf(camera("0", Lens.BACK, keepAlive = emptyList()))))
    }

    @Test
    fun `a back camera that cannot do every picture gives way to a front one that can`() {
        val spec =
            CameraChooser.choose(
                listOf(camera("0", Lens.BACK, jpeg = emptyList()), camera("1", Lens.FRONT))
            )

        assertEquals("1", spec?.id)
    }

    @Test
    fun `the still is the largest 16 to 9 size that fits, and the preview its shape`() {
        val spec =
            assertNotNull(
                CameraChooser.choose(
                    listOf(
                        camera(
                            "0",
                            Lens.BACK,
                            jpeg =
                                listOf(
                                    Size(4032, 3024),
                                    Size(1920, 1080),
                                    Size(1024, 768),
                                    Size(1024, 576),
                                    Size(640, 360),
                                ),
                            preview =
                                listOf(
                                    Size(1920, 1080),
                                    Size(1280, 960),
                                    Size(1280, 720),
                                    Size(640, 360),
                                ),
                        )
                    )
                )
            )

        assertEquals(Size(1024, 576), spec.jpegSize)
        assertEquals(Size(1280, 720), spec.previewSize)
        assertEquals(Size(320, 240), spec.keepAliveSize)
        assertEquals(90, spec.sensorOrientation)
    }

    @Test
    fun `with no 16 to 9 size that fits, the largest of any shape that fits is taken`() {
        val spec =
            assertNotNull(
                CameraChooser.choose(
                    listOf(
                        camera(
                            "0",
                            Lens.BACK,
                            jpeg = listOf(Size(4000, 3000), Size(1024, 768), Size(800, 600)),
                            preview = listOf(Size(1280, 960), Size(960, 720), Size(640, 480)),
                        )
                    )
                )
            )

        assertEquals(Size(1024, 768), spec.jpegSize)
        assertEquals(Size(960, 720), spec.previewSize)
    }

    @Test
    fun `with only sizes larger than the frames, the smallest is taken and scaled down later`() {
        val spec =
            CameraChooser.choose(
                listOf(
                    camera("0", Lens.BACK, jpeg = listOf(Size(4000, 3000), Size(2048, 1536)))
                )
            )

        assertEquals(Size(2048, 1536), spec?.jpegSize)
    }

    @Test
    fun `the longest side the still may have is the caller's`() {
        val spec = CameraChooser.choose(listOf(camera("0", Lens.BACK)), longest = 2000)

        assertEquals(Size(1920, 1080), spec?.jpegSize)
    }

    @Test
    fun `a preview of the still's shape that is too large gives way to the smallest of 320 or more`() {
        val spec =
            CameraChooser.choose(
                listOf(
                    camera(
                        "0",
                        Lens.BACK,
                        jpeg = listOf(Size(1024, 576)),
                        preview = listOf(Size(176, 144), Size(640, 480), Size(1600, 1200)),
                    )
                )
            )

        assertEquals(Size(640, 480), spec?.previewSize)
    }

    @Test
    fun `a camera with only tiny YUV sizes keeps running at the largest of them`() {
        val spec =
            CameraChooser.choose(
                listOf(
                    camera("0", Lens.BACK, keepAlive = listOf(Size(176, 144), Size(160, 120)))
                )
            )

        assertEquals(Size(176, 144), spec?.keepAliveSize)
    }
}
