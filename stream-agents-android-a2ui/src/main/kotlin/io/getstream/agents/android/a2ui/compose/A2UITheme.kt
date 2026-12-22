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

import androidx.compose.foundation.Indication
import androidx.compose.foundation.LocalIndication
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.TimePickerColors
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.text.TextStyle

/**
 * Colors and text styles for the catalog's components an A2UI reply draws; the app's own components
 * keep the app's look. A value left unset follows the MaterialTheme around the reply, and so does
 * each field left unset in a text style.
 *
 * @param accent The color of filled buttons, selected controls and the input in focus.
 * @param onAccent The color of text and icons on [accent].
 * @param text The color of text and icons, what a person types into an input included.
 * @param secondaryText The color of captions, quotes, and an input's label and supporting text.
 * @param surface The background of cards, dialogs and pickers.
 * @param subtleSurface The background of media that has nothing to show yet and of a time picker's
 *   clock face; the clock face takes [surface] when this is unset.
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

/** What the app around a themed reply draws with, given back to the app's own components. */
@Immutable
internal class AppLook(
    val colorScheme: ColorScheme,
    val contentColor: Color,
    val textStyle: TextStyle,
    val indication: Indication,
)

/** The look of the app around the themed reply that holds the composition. */
internal val LocalAppLook = staticCompositionLocalOf<AppLook?> { null }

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
    val outerContentColor = LocalContentColor.current
    val colorScheme = remember(theme, base) { theme.colorScheme(base) }
    val appLook =
        remember(base, outerContentColor, textStyle, indication) {
            AppLook(base, outerContentColor, textStyle, indication)
        }
    MaterialTheme(
        colorScheme = colorScheme,
        shapes = MaterialTheme.shapes,
        typography = MaterialTheme.typography,
    ) {
        // The color of body text is the content color, which no role of the scheme sets here.
        val contentColor = theme.text.takeOrElse { LocalContentColor.current }
        CompositionLocalProvider(
            LocalA2UITheme provides theme,
            LocalAppLook provides appLook,
            LocalTextStyle provides textStyle,
            LocalIndication provides indication,
            LocalContentColor provides contentColor,
            content = content,
        )
    }
}

/**
 * Draws [content], one of the app's own components, with the look of the app around the themed
 * reply, as if no theme were there. Outside a themed reply [content] draws as it is.
 */
@Composable
internal fun A2UIAppLook(content: @Composable () -> Unit) {
    val look = LocalAppLook.current
    if (look == null) {
        content()
        return
    }
    MaterialTheme(
        colorScheme = look.colorScheme,
        shapes = MaterialTheme.shapes,
        typography = MaterialTheme.typography,
    ) {
        CompositionLocalProvider(
            LocalA2UITheme provides null,
            LocalAppLook provides null,
            LocalTextStyle provides look.textStyle,
            LocalIndication provides look.indication,
            LocalContentColor provides look.contentColor,
            content = content,
        )
    }
}

/**
 * Draws [content], what a button holds, with the colors of the theme's text styles cleared, so its
 * text takes the button's content color. Outside a themed reply [content] draws as it is.
 */
@Composable
internal fun A2UIButtonContent(content: @Composable () -> Unit) {
    val theme = LocalA2UITheme.current
    if (theme == null) {
        content()
        return
    }
    val cleared = remember(theme) { theme.withoutTextColors() }
    CompositionLocalProvider(LocalA2UITheme provides cleared, content = content)
}

/** The theme with no color in its body, caption and heading styles. */
internal fun A2UITheme.withoutTextColors(): A2UITheme =
    copy(
        body = body?.copy(color = Color.Unspecified),
        caption = caption?.copy(color = Color.Unspecified),
        headings = headings.map { it.copy(color = Color.Unspecified) },
    )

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
        surfaceContainerHighest =
            subtleSurface.takeOrElse { surface.takeOrElse { base.surfaceContainerHighest } },
        surfaceVariant = subtleSurface.takeOrElse { base.surfaceVariant },
        outline = border.takeOrElse { base.outline },
        outlineVariant = border.takeOrElse { base.outlineVariant },
        error = error.takeOrElse { base.error },
    )

/** The colors of a selected control: its background, and its text and icons. */
internal class SelectedColors(val container: Color, val content: Color)

/**
 * The colors selected chips, hours, minutes and periods are drawn in, from the themed [scheme]: the
 * theme's accent and the color on it, or `null` to keep each control's own when there is no accent.
 */
internal fun A2UITheme?.selectedColors(scheme: ColorScheme): SelectedColors? =
    if (this?.accent?.isSpecified == true) SelectedColors(scheme.primary, scheme.onPrimary)
    else null

/** The colors of a filter chip, with the selected one in [selectedColors]. */
@Composable
internal fun a2uiFilterChipColors(): SelectableChipColors {
    val selected =
        LocalA2UITheme.current.selectedColors(MaterialTheme.colorScheme)
            ?: return FilterChipDefaults.filterChipColors()
    return FilterChipDefaults.filterChipColors(
        selectedContainerColor = selected.container,
        selectedLabelColor = selected.content,
        selectedLeadingIconColor = selected.content,
        selectedTrailingIconColor = selected.content,
    )
}

/** The colors of a time picker, with the selected hour or minute and period in [selectedColors]. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun a2uiTimePickerColors(): TimePickerColors {
    val selected =
        LocalA2UITheme.current.selectedColors(MaterialTheme.colorScheme)
            ?: return TimePickerDefaults.colors()
    return TimePickerDefaults.colors(
        timeSelectorSelectedContainerColor = selected.container,
        timeSelectorSelectedContentColor = selected.content,
        periodSelectorSelectedContainerColor = selected.container,
        periodSelectorSelectedContentColor = selected.content,
    )
}

/**
 * The color text in [own], a style of the theme's, is drawn in: the style's own color when it sets
 * one, and [otherwise] when it doesn't.
 */
internal fun themedColor(own: TextStyle?, otherwise: Color): Color =
    own?.color?.takeOrElse { otherwise } ?: otherwise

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
