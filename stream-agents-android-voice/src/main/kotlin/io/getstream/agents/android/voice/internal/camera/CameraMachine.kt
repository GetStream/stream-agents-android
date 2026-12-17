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

/** Why the camera stopped on its own. */
internal enum class CameraFailure {
    /** The device has no camera this SDK can look through. */
    NO_CAMERA,

    /** The app does not hold `CAMERA`. */
    NO_PERMISSION,

    /** Another app, or too many others, have the camera. */
    IN_USE,

    /** A device policy turned the camera off. */
    DISABLED,

    /** The camera went away while open, such as when the app went to the background. */
    DISCONNECTED,

    /** The camera or its service failed. */
    ERROR,
}

/** What the camera is doing. */
internal sealed interface CameraState {
    data object Off : CameraState

    data object Opening : CameraState

    data class On(val lens: Lens) : CameraState

    /** It stopped on its own and stays off until it is started again. */
    data class Failed(val reason: CameraFailure) : CameraState
}

/**
 * What to do next as the camera calls back: Camera2's callbacks in, the calls to make out, with
 * nothing of Camera2 in between, so every turn is tested on the JVM. Touched only on the camera's
 * thread.
 *
 * - Starting while opening or on does nothing.
 * - Stopping wins over opening: the camera is closed as soon as it has opened.
 * - A preview attached or detached while on makes the capture session again; the camera stays open.
 * - Every failure closes the camera and reports why, once. Nothing is tried again.
 */
internal class CameraMachine {
    sealed interface Event {
        /** Turn the camera [id], facing [lens], on. */
        data class Start(val id: String, val lens: Lens) : Event

        data object Stop : Event

        data object Opened : Event

        data object Configured : Event

        /** The capture session could not be made, or could not be set running. */
        data object ConfigureFailed : Event

        /** `CameraDevice.StateCallback.onError`'s [code]. */
        data class Error(val code: Int) : Event

        data object Disconnected : Event

        data object Closed : Event

        data class PreviewAttached(val token: Any) : Event

        data class PreviewDetached(val token: Any) : Event

        /** The camera could not be opened at all, so nothing is open to close. */
        data class OpenRefused(val failure: CameraFailure) : Event
    }

    sealed interface Command {
        data class Open(val id: String) : Command

        /** Make the capture session, drawing to [preview] if there is one. */
        data class Configure(val preview: Any?) : Command

        data object StartRepeating : Command

        data object Close : Command

        data class Report(val state: CameraState) : Command
    }

    private enum class Phase {
        /** Nothing open: off, or failed. */
        IDLE,
        OPENING,
        CONFIGURING,
        ON,
        CLOSING,
    }

    private var phase = Phase.IDLE
    private var reported: CameraState = CameraState.Off
    private var current: Event.Start? = null

    /** Stopped while opening: close as soon as it opens. */
    private var stopWhenOpened = false

    /** Started again while closing: open once it has closed. */
    private var next: Event.Start? = null

    /** The preview changed while the session was being made: make it again once it is. */
    private var previewChanged = false
    private var preview: Any? = null

    /** Whether nothing is open or being opened or closed, so the camera's thread may end. */
    val idle: Boolean
        get() = phase == Phase.IDLE

    /** Whether a start would do nothing: the camera is opening or on. */
    val active: Boolean
        get() = phase == Phase.OPENING || phase == Phase.CONFIGURING || phase == Phase.ON

    fun on(event: Event): List<Command> {
        val out = mutableListOf<Command>()
        when (event) {
            is Event.Start -> start(event, out)
            Event.Stop -> stop(out)
            Event.Opened ->
                if (phase == Phase.OPENING) {
                    if (stopWhenOpened) {
                        stopWhenOpened = false
                        phase = Phase.CLOSING
                        out += Command.Close
                    } else {
                        phase = Phase.CONFIGURING
                        previewChanged = false
                        out += Command.Configure(preview)
                    }
                }
            Event.Configured ->
                if (phase == Phase.CONFIGURING) {
                    if (previewChanged) {
                        previewChanged = false
                        out += Command.Configure(preview)
                    } else {
                        phase = Phase.ON
                        out += Command.StartRepeating
                        report(CameraState.On(checkNotNull(current).lens), out)
                    }
                }
            // A session that could not be made, or not set running once made.
            Event.ConfigureFailed ->
                if (phase == Phase.CONFIGURING || phase == Phase.ON) {
                    fail(CameraFailure.ERROR, out)
                }
            is Event.Error -> if (active) fail(failure(event.code), out)
            Event.Disconnected -> if (active) fail(CameraFailure.DISCONNECTED, out)
            Event.Closed -> closed(out)
            is Event.PreviewAttached -> previewIs(event.token, out)
            is Event.PreviewDetached -> if (preview === event.token) previewIs(null, out)
            is Event.OpenRefused -> refused(event.failure, out)
        }
        return out
    }

    private fun start(event: Event.Start, out: MutableList<Command>) {
        when (phase) {
            Phase.IDLE -> {
                current = event
                phase = Phase.OPENING
                stopWhenOpened = false
                report(CameraState.Opening, out)
                out += Command.Open(event.id)
            }
            Phase.OPENING -> {
                if (stopWhenOpened) {
                    stopWhenOpened = false
                    report(CameraState.Opening, out)
                }
            }
            Phase.CONFIGURING,
            Phase.ON -> Unit
            Phase.CLOSING -> {
                next = event
                report(CameraState.Opening, out)
            }
        }
    }

    private fun stop(out: MutableList<Command>) {
        when (phase) {
            Phase.IDLE -> Unit
            Phase.OPENING -> stopWhenOpened = true
            Phase.CONFIGURING,
            Phase.ON -> {
                phase = Phase.CLOSING
                out += Command.Close
            }
            Phase.CLOSING -> next = null
        }
        report(CameraState.Off, out)
    }

    private fun closed(out: MutableList<Command>) {
        if (phase != Phase.CLOSING) return
        val again = next
        next = null
        if (again == null) {
            phase = Phase.IDLE
            current = null
        } else {
            current = again
            phase = Phase.OPENING
            stopWhenOpened = false
            out += Command.Open(again.id)
        }
    }

    private fun previewIs(token: Any?, out: MutableList<Command>) {
        if (preview === token) return
        preview = token
        when (phase) {
            Phase.ON -> {
                phase = Phase.CONFIGURING
                previewChanged = false
                out += Command.Configure(token)
            }
            Phase.CONFIGURING -> previewChanged = true
            else -> Unit
        }
    }

    private fun refused(failure: CameraFailure, out: MutableList<Command>) {
        when (phase) {
            // Nothing opened, so nothing will close: done here.
            Phase.IDLE,
            Phase.OPENING -> {
                val stopped = phase == Phase.OPENING && stopWhenOpened
                phase = Phase.IDLE
                current = null
                stopWhenOpened = false
                out += Command.Close
                if (!stopped) report(CameraState.Failed(failure), out)
            }
            // Asked to start again while the last camera closes, and this one can't be had.
            Phase.CLOSING ->
                if (next != null) {
                    next = null
                    report(CameraState.Failed(failure), out)
                }
            Phase.CONFIGURING,
            Phase.ON -> Unit
        }
    }

    private fun fail(failure: CameraFailure, out: MutableList<Command>) {
        val stopped = phase == Phase.OPENING && stopWhenOpened
        phase = Phase.CLOSING
        stopWhenOpened = false
        out += Command.Close
        if (!stopped) report(CameraState.Failed(failure), out)
    }

    private fun report(state: CameraState, out: MutableList<Command>) {
        if (state == reported) return
        reported = state
        out += Command.Report(state)
    }

    private fun failure(code: Int): CameraFailure =
        when (code) {
            CameraDevice.StateCallback.ERROR_CAMERA_IN_USE,
            CameraDevice.StateCallback.ERROR_MAX_CAMERAS_IN_USE -> CameraFailure.IN_USE
            CameraDevice.StateCallback.ERROR_CAMERA_DISABLED -> CameraFailure.DISABLED
            else -> CameraFailure.ERROR
        }
}
