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

import android.provider.Settings
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.unit.dp

/** Themeable corner shapes used by the voice components. */
@Immutable
public data class VoiceShapes(
    public val captionBand: Shape = RoundedCornerShape(10.dp),
    public val approvalCard: Shape = RoundedCornerShape(16.dp),
    public val toolCallCard: Shape = RoundedCornerShape(12.dp),
)

/** Provides the active [VoiceShapes] down the composition tree. */
public val LocalVoiceShapes: ProvidableCompositionLocal<VoiceShapes> = staticCompositionLocalOf {
    VoiceShapes()
}

/**
 * Returns `false` when the user has disabled animations via
 * `Settings.Global.ANIMATOR_DURATION_SCALE` (reduced motion / accessibility setting), so Compose
 * animations and frame loops are skipped.
 */
@Composable
internal fun rememberAnimationsEnabled(): Boolean {
    if (LocalInspectionMode.current) return true
    val context = LocalContext.current
    return remember(context) {
        runCatching {
                Settings.Global.getFloat(
                    context.contentResolver,
                    Settings.Global.ANIMATOR_DURATION_SCALE,
                    1f,
                ) > 0f
            }
            .getOrDefault(true)
    }
}
