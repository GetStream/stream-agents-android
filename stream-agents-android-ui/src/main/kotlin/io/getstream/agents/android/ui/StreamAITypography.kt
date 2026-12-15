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

@file:Suppress("MagicNumber")

package io.getstream.agents.android.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * The type scale the AI components use, built from the [MaterialTheme] typography roles so an app's
 * font family, and any other attribute the roles set, carries through.
 *
 * Size, line height and letter spacing come from the design scale, as does the weight of the
 * headings, so a custom typography does not change them: the bubble padding and the empty-state
 * layout are sized for these values.
 */
internal object StreamAIType {
    /** Heading lg: 20/24 SemiBold. */
    val headingLg: TextStyle
        @Composable
        @ReadOnlyComposable
        get() = MaterialTheme.typography.titleLarge.sized(20, 24, FontWeight.SemiBold)

    /** Heading md: 18/24 SemiBold. */
    val headingMd: TextStyle
        @Composable
        @ReadOnlyComposable
        get() = MaterialTheme.typography.titleMedium.sized(18, 24, FontWeight.SemiBold)

    /** Heading sm: 16/20 SemiBold. */
    val headingSm: TextStyle
        @Composable
        @ReadOnlyComposable
        get() = MaterialTheme.typography.titleSmall.sized(16, 20, FontWeight.SemiBold)

    /** Heading xs: 14/20 SemiBold. */
    val headingXs: TextStyle
        @Composable
        @ReadOnlyComposable
        get() = MaterialTheme.typography.labelLarge.sized(14, 20, FontWeight.SemiBold)

    /** Body: 16/20. */
    val body: TextStyle
        @Composable @ReadOnlyComposable get() = MaterialTheme.typography.bodyLarge.sized(16, 20)

    /** Caption: 14/20. */
    val caption: TextStyle
        @Composable @ReadOnlyComposable get() = MaterialTheme.typography.bodyMedium.sized(14, 20)

    /** Metadata: 12/16. */
    val metadata: TextStyle
        @Composable @ReadOnlyComposable get() = MaterialTheme.typography.bodySmall.sized(12, 16)
}

/** Copies [this] with the given size and line height in sp, [weight] if set, and zero tracking. */
private fun TextStyle.sized(fontSize: Int, lineHeight: Int, weight: FontWeight? = null): TextStyle =
    copy(
        fontSize = fontSize.sp,
        lineHeight = lineHeight.sp,
        letterSpacing = 0.sp,
        fontWeight = weight ?: fontWeight,
    )
