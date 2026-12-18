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

package io.getstream.agents.android.voice

import android.graphics.SurfaceTexture
import android.view.Surface
import android.view.TextureView
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.getstream.agents.android.voice.internal.camera.PreviewGeometry
import io.getstream.agents.android.voice.internal.camera.PreviewTransform
import io.getstream.agents.android.voice.internal.camera.VisionCamera

/**
 * What this device's camera shows while [voice] has it on: the picture the agent looks at when it
 * asks. Draws nothing while the camera is off. Fills its bounds, cropping the picture's edges
 * rather than leaving bars; a front lens is shown mirrored.
 */
@Composable
public fun VoiceCameraPreview(voice: VoiceSession, modifier: Modifier = Modifier) {
    val on by voice.isCameraEnabled.collectAsStateWithLifecycle()
    if (!on) return
    val camera = voice.camera
    val geometry by camera.preview.collectAsStateWithLifecycle()
    val preview = remember(camera) { PreviewSurface(camera) }
    DisposableEffect(preview) { onDispose { preview.detach() } }
    AndroidView(
        factory = { context -> TextureView(context).also(preview::bind) },
        modifier = modifier,
        update = { view -> preview.show(view, geometry) },
    )
}

/** Hands a [TextureView]'s surface to [camera] while it exists, and keeps its picture upright. */
private class PreviewSurface(private val camera: VisionCamera) :
    TextureView.SurfaceTextureListener {
    private var texture: SurfaceTexture? = null
    private var view: TextureView? = null
    private var geometry: PreviewGeometry? = null

    fun bind(view: TextureView) {
        this.view = view
        view.surfaceTextureListener = this
        view.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> transform() }
        view.surfaceTexture?.let { attach(it) }
    }

    fun show(view: TextureView, geometry: PreviewGeometry?) {
        this.view = view
        this.geometry = geometry
        transform()
    }

    fun detach() {
        texture?.let(camera::detachPreview)
        texture = null
    }

    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
        attach(surface)
    }

    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
        transform()
    }

    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
        camera.detachPreview(surface)
        if (texture === surface) texture = null
        return true
    }

    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit

    private fun attach(surface: SurfaceTexture) {
        if (texture === surface) return
        texture = surface
        camera.attachPreview(surface)
        transform()
    }

    private fun transform() {
        val view = view ?: return
        val geometry = geometry ?: return
        val rotation =
            when (view.display?.rotation) {
                Surface.ROTATION_90 -> 90
                Surface.ROTATION_180 -> 180
                Surface.ROTATION_270 -> 270
                else -> 0
            }
        view.setTransform(PreviewTransform.matrix(view.width, view.height, geometry, rotation))
    }
}
