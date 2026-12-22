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

import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.dp

/** Themeable corner shapes used across Stream AI Compose components. */
@Immutable
public data class StreamAIShapes(
    public val composer: Shape = RoundedCornerShape(24.dp),
    public val userBubble: Shape = RoundedCornerShape(20.dp),
    public val imageAttachment: Shape = RoundedCornerShape(16.dp),
    public val queuedAttachment: Shape = RoundedCornerShape(12.dp),
    public val fileChip: Shape = RoundedCornerShape(14.dp),
    public val suggestionChip: Shape = RoundedCornerShape(16.dp),
    public val sourceChip: Shape = RoundedCornerShape(10.dp),
    @Deprecated("The reasoning section no longer draws a card, so this shape has no effect.")
    public val reasoningCard: Shape = RoundedCornerShape(12.dp),
    public val latexBlock: Shape = RoundedCornerShape(14.dp),
    public val toolCallCard: Shape = RoundedCornerShape(12.dp),
    public val toolActionCard: Shape = RoundedCornerShape(16.dp),
    public val banner: Shape = RoundedCornerShape(16.dp),
    public val errorCard: Shape = RoundedCornerShape(24.dp),
)

/** Provides the active [StreamAIShapes] down the composition tree. */
public val LocalStreamAIShapes: ProvidableCompositionLocal<StreamAIShapes> =
    staticCompositionLocalOf {
        StreamAIShapes()
    }

/** How a reply's Markdown text and its inline code are drawn. Unset values keep the defaults. */
@Immutable
public data class StreamAIMarkdownStyle(
    /**
     * The color of all of the reply's text, headings, tables and code included. It wins over a
     * color [textStyle] names. Reasoning keeps its own color.
     */
    public val textColor: Color = Color.Unspecified,
    /**
     * The style of the reply's body text: paragraphs, lists, quotes and links. Fields left unset
     * keep the defaults. Headings keep theirs. A size in `em` is relative to each part's default
     * size.
     */
    public val textStyle: TextStyle? = null,
    /**
     * The style of inline code. Fields left unset keep the defaults: the body text in monospace. A
     * color it names wins over [textColor]. In reasoning, inline code keeps the size of the text
     * around it; everything else applies.
     */
    public val inlineCodeStyle: TextStyle? = null,
    /** The fill behind inline code; [Color.Transparent] for none. */
    public val inlineCodeBackground: Color = Color.Unspecified,
)

/** Provides the active [StreamAIMarkdownStyle] down the composition tree. */
public val LocalStreamAIMarkdownStyle: ProvidableCompositionLocal<StreamAIMarkdownStyle> =
    staticCompositionLocalOf {
        StreamAIMarkdownStyle()
    }

/**
 * Curated Light and Dark Material 3 color schemes and [StreamAIShapes] for Stream AI components.
 *
 * Stream's AI UI components ([AgentSessionScreen], [MessageList], [MessageComposer], [Suggestions],
 * [ToolApprovalCard]) read shapes from [LocalStreamAIShapes] and colors from
 * `MaterialTheme.colorScheme` or from an internal set of design tokens. The tokens draw the user
 * bubble and the empty state, and follow the nearest `MaterialTheme.colorScheme`, including a
 * [MaterialTheme] nested inside [StreamAITheme]. The default schemes get Stream's own token set;
 * any other scheme gets tokens derived from its roles, so a custom brand carries through. There the
 * user bubble draws with `surfaceVariant` and `onSurface`.
 *
 * Wrapping in [StreamAITheme] is optional: if omitted, every component falls back cleanly to your
 * app's surrounding [MaterialTheme] and default [StreamAIShapes], with the tokens resolved from its
 * color scheme the same way.
 *
 * @param typography The Material typography. The user bubble and the empty state take its font
 *   family from the body and title roles, with size, line height and heading weight fixed by the
 *   design scale.
 * @param markdown How a reply's Markdown text and its inline code are drawn, read from
 *   [LocalStreamAIMarkdownStyle].
 */
@Composable
public fun StreamAITheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    colorScheme: ColorScheme =
        if (darkTheme) {
            StreamAIThemeDefaults.darkColorScheme()
        } else {
            StreamAIThemeDefaults.lightColorScheme()
        },
    typography: Typography = MaterialTheme.typography,
    shapes: StreamAIShapes = StreamAIThemeDefaults.shapes(),
    markdown: StreamAIMarkdownStyle = StreamAIMarkdownStyle(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(
        LocalStreamAIShapes provides shapes,
        LocalStreamAIMarkdownStyle provides markdown,
    ) {
        MaterialTheme(colorScheme = colorScheme, typography = typography, content = content)
    }
}

/** Kept for binary compatibility with the version that took no Markdown style. */
@Deprecated(message = "Kept for binary compatibility.", level = DeprecationLevel.HIDDEN)
@Composable
public fun StreamAITheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    colorScheme: ColorScheme =
        if (darkTheme) {
            StreamAIThemeDefaults.darkColorScheme()
        } else {
            StreamAIThemeDefaults.lightColorScheme()
        },
    typography: Typography = MaterialTheme.typography,
    shapes: StreamAIShapes = StreamAIThemeDefaults.shapes(),
    content: @Composable () -> Unit,
) {
    StreamAITheme(
        darkTheme = darkTheme,
        colorScheme = colorScheme,
        typography = typography,
        shapes = shapes,
        markdown = StreamAIMarkdownStyle(),
        content = content,
    )
}

/** Default color palettes and shapes used by [StreamAITheme]. */
public object StreamAIThemeDefaults {
    private val DefaultLightColorScheme: ColorScheme =
        lightColorScheme(
            primary = Color(0xFF005FFF),
            onPrimary = Color(0xFFFFFFFF),
            secondary = Color(0xFF687385),
            onSecondary = Color(0xFFFFFFFF),
            secondaryContainer = Color(0xFFE3EDFF),
            onSecondaryContainer = Color(0xFF091A3B),
            background = Color(0xFFFFFFFF),
            onBackground = Color(0xFF1A1B25),
            surface = Color(0xFFFFFFFF),
            onSurface = Color(0xFF1A1B25),
            surfaceVariant = Color(0xFFEBEEF1),
            onSurfaceVariant = Color(0xFF414552),
            surfaceContainerLowest = Color(0xFFFFFFFF),
            surfaceContainerLow = Color(0xFFFFFFFF),
            surfaceContainer = Color(0xFFEBEEF1),
            surfaceContainerHigh = Color(0xFFD5DBE1),
            surfaceContainerHighest = Color(0xFFC0C8D2),
            outline = Color(0xFFD5DBE1),
            outlineVariant = Color(0xFF1A1B25).copy(alpha = 0.1f),
            inverseSurface = Color(0xFF000000),
            inverseOnSurface = Color(0xFFFFFFFF),
            error = Color(0xFFD90D10),
            onError = Color(0xFFFFFFFF),
            errorContainer = Color(0xFFFDE7E8),
            onErrorContainer = Color(0xFF7A0608),
        )

    private val DefaultDarkColorScheme: ColorScheme =
        darkColorScheme(
            primary = Color(0xFF4586FF),
            onPrimary = Color(0xFFFFFFFF),
            secondary = Color(0xFFABABAB),
            onSecondary = Color(0xFF000000),
            secondaryContainer = Color(0xFF142F63),
            onSecondaryContainer = Color(0xFFF3F7FF),
            background = Color(0xFF000000),
            onBackground = Color(0xFFF8F8F8),
            surface = Color(0xFF000000),
            onSurface = Color(0xFFF8F8F8),
            surfaceVariant = Color(0xFF323232),
            onSurfaceVariant = Color(0xFFD8D8D8),
            surfaceContainerLowest = Color(0xFF000000),
            surfaceContainerLow = Color(0xFF1C1C1C),
            surfaceContainer = Color(0xFF323232),
            surfaceContainerHigh = Color(0xFF464646),
            surfaceContainerHighest = Color(0xFF565656),
            outline = Color(0xFF565656),
            outlineVariant = Color(0xFFFFFFFF).copy(alpha = 0.2f),
            inverseSurface = Color(0xFFFFFFFF),
            inverseOnSurface = Color(0xFF000000),
            error = Color(0xFFFC526A),
            onError = Color(0xFFFFFFFF),
            errorContainer = Color(0xFF4A0C14),
            onErrorContainer = Color(0xFFFFD9DD),
        )

    private val DefaultShapes: StreamAIShapes = StreamAIShapes()

    public fun lightColorScheme(): ColorScheme = DefaultLightColorScheme

    public fun darkColorScheme(): ColorScheme = DefaultDarkColorScheme

    public fun shapes(): StreamAIShapes = DefaultShapes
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
