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

package io.getstream.agents.android.a2ui.compose

import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.TextStyle

/**
 * Colors and text styles for the components an A2UI reply draws. A value left unset follows the
 * MaterialTheme around the reply, and so does each field left unset in a text style.
 *
 * @param accent The color of filled buttons, selected controls and the input in focus.
 * @param onAccent The color of text and icons on [accent].
 * @param text The color of text and icons, what a person types into an input included.
 * @param secondaryText The color of captions, quotes, and an input's label and supporting text.
 * @param surface The background of cards, dialogs and pickers.
 * @param subtleSurface The background of media that has nothing to show yet.
 * @param border The color of outlines and dividers.
 * @param error The color of validation messages and of an input whose checks fail.
 * @param body The style of body text.
 * @param caption The style of captions and validation messages.
 * @param label The style of the label above a choice list or slider.
 * @param headings Heading styles from the largest down; the first three are used.
 */
@Immutable
public data class A2UITheme(
    val accent: Color = Color.Unspecified,
    val onAccent: Color = Color.Unspecified,
    val text: Color = Color.Unspecified,
    val secondaryText: Color = Color.Unspecified,
    val surface: Color = Color.Unspecified,
    val subtleSurface: Color = Color.Unspecified,
    val border: Color = Color.Unspecified,
    val error: Color = Color.Unspecified,
    val body: TextStyle? = null,
    val caption: TextStyle? = null,
    val label: TextStyle? = null,
    val headings: List<TextStyle> = emptyList(),
)

/** The theme of the reply that holds the composition, when its renderer has one. */
internal val LocalA2UITheme = staticCompositionLocalOf<A2UITheme?> { null }

/**
 * Draws [content] with [theme]: its colors as the roles of the color scheme the components read,
 * and its text styles through the `a2ui*Style` functions. Without a theme [content] draws as it is.
 */
@Composable
internal fun A2UIThemed(theme: A2UITheme?, content: @Composable () -> Unit) {
    if (theme == null) {
        content()
        return
    }
    // MaterialTheme sets the text style to its own body style and the indication to its ripple;
    // text that names no style, and what a person taps, keep the ones around the reply.
    val textStyle = LocalTextStyle.current
    val indication = LocalIndication.current
    val base = MaterialTheme.colorScheme
    val colorScheme = remember(theme, base) { theme.colorScheme(base) }
    MaterialTheme(
        colorScheme = colorScheme,
        shapes = MaterialTheme.shapes,
        typography = MaterialTheme.typography,
    ) {
        // The color of body text is the content color, which no role of the scheme sets here.
        val contentColor = theme.text.takeOrElse { LocalContentColor.current }
        CompositionLocalProvider(
            LocalA2UITheme provides theme,
            LocalTextStyle provides textStyle,
            LocalIndication provides indication,
            LocalContentColor provides contentColor,
            content = content,
        )
    }
}

/** [base] with the roles the theme's colors stand for replaced by the ones that are set. */
internal fun A2UITheme.colorScheme(base: ColorScheme): ColorScheme =
    base.copy(
        primary = accent.takeOrElse { base.primary },
        onPrimary = onAccent.takeOrElse { base.onPrimary },
        onSurface = text.takeOrElse { base.onSurface },
        onBackground = text.takeOrElse { base.onBackground },
        onSurfaceVariant = secondaryText.takeOrElse { base.onSurfaceVariant },
        surface = surface.takeOrElse { base.surface },
        surfaceContainerHigh = surface.takeOrElse { base.surfaceContainerHigh },
        surfaceVariant = subtleSurface.takeOrElse { base.surfaceVariant },
        outline = border.takeOrElse { base.outline },
        outlineVariant = border.takeOrElse { base.outlineVariant },
        error = error.takeOrElse { base.error },
    )

// Each helper is the typography's style with the fields the theme's style sets put over it.

/** The style of body text. */
@Composable
internal fun a2uiBodyStyle(): TextStyle =
    MaterialTheme.typography.bodyMedium.merge(LocalA2UITheme.current?.body)

/** The style of captions and validation messages. */
@Composable
internal fun a2uiCaptionStyle(): TextStyle =
    MaterialTheme.typography.bodySmall.merge(LocalA2UITheme.current?.caption)

/** The style of the label above a choice list or slider. */
@Composable
internal fun a2uiLabelStyle(): TextStyle =
    MaterialTheme.typography.labelLarge.merge(LocalA2UITheme.current?.label)

/** The style of a heading of [level], 1 the largest of three. */
@Composable
internal fun a2uiHeadingStyle(level: Int): TextStyle {
    val typography = MaterialTheme.typography
    val default =
        when (level) {
            1 -> typography.headlineSmall
            2 -> typography.titleLarge
            else -> typography.titleMedium
        }
    return default.merge(LocalA2UITheme.current?.headings?.getOrNull(level - 1))
}
