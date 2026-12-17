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

import android.hardware.camera2.CameraDevice
import io.getstream.agents.android.voice.internal.camera.CameraMachine.Command
import io.getstream.agents.android.voice.internal.camera.CameraMachine.Event
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CameraMachineTest {
    private val machine = CameraMachine()
    private val back = Event.Start("0", Lens.BACK)

    private fun on(event: Event) = machine.on(event)

    private fun failed(reason: CameraFailure) = Command.Report(CameraState.Failed(reason))

    /** Started, opened, the session made and running. */
    private fun running() {
        on(back)
        on(Event.Opened)
        on(Event.Configured)
    }

    @Test
    fun `starting opens the camera, makes the session, and reports it on`() {
        assertEquals(listOf(Command.Report(CameraState.Opening), Command.Open("0")), on(back))
        assertEquals(listOf(Command.Configure(null)), on(Event.Opened))
        assertEquals(
            listOf(Command.StartRepeating, Command.Report(CameraState.On(Lens.BACK))),
            on(Event.Configured),
        )
        assertFalse(machine.idle)
    }

    @Test
    fun `starting while opening or on does nothing`() {
        on(back)
        assertTrue(machine.active)
        assertEquals(emptyList(), on(back))
        on(Event.Opened)
        assertEquals(emptyList(), on(back))
        on(Event.Configured)
        assertEquals(emptyList(), on(Event.Start("1", Lens.FRONT)))
    }

    @Test
    fun `stopping while on closes the camera, and it is idle once closed`() {
        running()

        assertEquals(listOf(Command.Close, Command.Report(CameraState.Off)), on(Event.Stop))
        assertFalse(machine.idle)
        assertFalse(machine.active)
        assertEquals(emptyList(), on(Event.Closed))
        assertTrue(machine.idle)
    }

    @Test
    fun `stopping while off does nothing`() {
        assertEquals(emptyList(), on(Event.Stop))
        assertTrue(machine.idle)
    }

    @Test
    fun `stopping wins over opening, closing the camera as soon as it opens`() {
        on(back)

        assertEquals(listOf(Command.Report(CameraState.Off)), on(Event.Stop))
        assertEquals(listOf(Command.Close), on(Event.Opened))
        assertEquals(emptyList(), on(Event.Closed))
        assertTrue(machine.idle)
    }

    @Test
    fun `starting again before the stopped camera opens carries on opening it`() {
        on(back)
        on(Event.Stop)

        assertEquals(listOf(Command.Report(CameraState.Opening)), on(back))
        assertEquals(listOf(Command.Configure(null)), on(Event.Opened))
    }

    @Test
    fun `starting while closing opens again once closed`() {
        running()
        on(Event.Stop)

        assertEquals(listOf(Command.Report(CameraState.Opening)), on(Event.Start("1", Lens.FRONT)))
        assertEquals(listOf(Command.Open("1")), on(Event.Closed))
        on(Event.Opened)
        assertEquals(
            listOf(Command.StartRepeating, Command.Report(CameraState.On(Lens.FRONT))),
            on(Event.Configured),
        )
    }

    @Test
    fun `stopping again while closing forgets the start in between`() {
        running()
        on(Event.Stop)
        on(back)

        assertEquals(listOf(Command.Report(CameraState.Off)), on(Event.Stop))
        assertEquals(emptyList(), on(Event.Closed))
        assertTrue(machine.idle)
    }

    @Test
    fun `a preview attached or detached while on makes the session again, the camera kept open`() {
        val texture = Any()
        running()

        assertEquals(listOf(Command.Configure(texture)), on(Event.PreviewAttached(texture)))
        assertEquals(listOf(Command.StartRepeating), on(Event.Configured))
        assertEquals(emptyList(), on(Event.PreviewDetached(Any())))
        assertEquals(listOf(Command.Configure(null)), on(Event.PreviewDetached(texture)))
        assertEquals(listOf(Command.StartRepeating), on(Event.Configured))
    }

    @Test
    fun `a preview attached before starting is drawn to from the first session`() {
        val texture = Any()

        assertEquals(emptyList(), on(Event.PreviewAttached(texture)))
        on(back)
        assertEquals(listOf(Command.Configure(texture)), on(Event.Opened))
    }

    @Test
    fun `a preview attached while the session is made makes it again before running`() {
        val texture = Any()
        on(back)
        on(Event.Opened)

        assertEquals(emptyList(), on(Event.PreviewAttached(texture)))
        assertEquals(listOf(Command.Configure(texture)), on(Event.Configured))
        assertEquals(
            listOf(Command.StartRepeating, Command.Report(CameraState.On(Lens.BACK))),
            on(Event.Configured),
        )
    }

    @Test
    fun `attaching the attached preview again changes nothing`() {
        val texture = Any()
        running()
        on(Event.PreviewAttached(texture))
        on(Event.Configured)

        assertEquals(emptyList(), on(Event.PreviewAttached(texture)))
    }

    @Test
    fun `each camera error closes the camera and reports why`() {
        val reasons =
            mapOf(
                CameraDevice.StateCallback.ERROR_CAMERA_IN_USE to CameraFailure.IN_USE,
                CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE to CameraFailure.IN_USE,
                CameraDevice.StateCallback.ERROR_CAMERA_DISABLED to CameraFailure.DISABLED,
                CameraDevice.StateCallback.ERROR_CAMERA_DEVICE to CameraFailure.ERROR,
                CameraDevice.StateCallback.ERROR_CAMERA_SERVICE to CameraFailure.ERROR,
                99 to CameraFailure.ERROR,
            )
        reasons.forEach { (code, reason) ->
            val machine = CameraMachine()
            machine.on(back)
            machine.on(Event.Opened)
            machine.on(Event.Configured)

            assertEquals(listOf(Command.Close, failed(reason)), machine.on(Event.Error(code)))
            assertEquals(emptyList(), machine.on(Event.Closed))
            assertTrue(machine.idle)
        }
    }

    @Test
    fun `a camera disconnected closes and reports it`() {
        running()

        assertEquals(
            listOf(Command.Close, failed(CameraFailure.DISCONNECTED)),
            on(Event.Disconnected),
        )
    }

    @Test
    fun `a session that cannot be made is an error`() {
        on(back)
        on(Event.Opened)

        assertEquals(listOf(Command.Close, failed(CameraFailure.ERROR)), on(Event.ConfigureFailed))
    }

    @Test
    fun `a session that cannot be set running is an error`() {
        running()

        assertEquals(listOf(Command.Close, failed(CameraFailure.ERROR)), on(Event.ConfigureFailed))
    }

    @Test
    fun `an error while opening closes and reports it`() {
        on(back)

        assertEquals(
            listOf(Command.Close, failed(CameraFailure.IN_USE)),
            on(Event.Error(CameraDevice.StateCallback.ERROR_CAMERA_IN_USE)),
        )
    }

    @Test
    fun `an error after stopping is not reported`() {
        on(back)
        on(Event.Stop)

        assertEquals(listOf(Command.Close), on(Event.Disconnected))
        on(Event.Closed)
        running()
        on(Event.Stop)
        assertEquals(
            emptyList(),
            on(Event.Error(CameraDevice.StateCallback.ERROR_CAMERA_DEVICE)),
        )
    }

    @Test
    fun `a camera that cannot be opened is reported, with nothing to wait for`() {
        assertEquals(
            listOf(Command.Close, failed(CameraFailure.NO_CAMERA)),
            on(Event.OpenRefused(CameraFailure.NO_CAMERA)),
        )
        assertTrue(machine.idle)

        on(back)
        assertEquals(
            listOf(Command.Close, failed(CameraFailure.NO_PERMISSION)),
            on(Event.OpenRefused(CameraFailure.NO_PERMISSION)),
        )
        assertTrue(machine.idle)
    }

    @Test
    fun `a start refused while the last camera closes is reported once`() {
        running()
        on(Event.Stop)
        on(back)

        assertEquals(listOf(failed(CameraFailure.IN_USE)), on(Event.OpenRefused(CameraFailure.IN_USE)))
        assertEquals(emptyList(), on(Event.Closed))
        assertTrue(machine.idle)
    }

    @Test
    fun `a failure is never retried, and stays until stopped or started`() {
        running()
        on(Event.Disconnected)

        assertEquals(emptyList(), on(Event.Closed))
        assertEquals(emptyList(), on(Event.Disconnected))
        assertEquals(listOf(Command.Report(CameraState.Off)), on(Event.Stop))
        assertEquals(listOf(Command.Report(CameraState.Opening), Command.Open("0")), on(back))
    }

    @Test
    fun `a failed camera can be started again`() {
        on(Event.OpenRefused(CameraFailure.IN_USE))

        assertEquals(listOf(Command.Report(CameraState.Opening), Command.Open("0")), on(back))
    }
}
