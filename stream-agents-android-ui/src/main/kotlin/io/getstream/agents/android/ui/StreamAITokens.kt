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
@file:OptIn(InternalAgentsApi::class)

package io.getstream.agents.android.ui

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import io.getstream.agents.android.core.InternalAgentsApi
import java.util.WeakHashMap

/**
 * Semantic colours the AI components draw with, resolved from the active colour scheme.
 *
 * Elevation 3 is two shadow layers: [shadowElevation3] (y 4, blur 12) under
 * [shadowElevation3Ambient] (y 2, blur 6). [shadowColor] tints the system elevation shadows.
 * [reasoningRule] is the same colour as [textDisabled].
 * [borderSubtle] is translucent; [borderSubtleSolid] is the opaque border of the same weight. Text
 * and icons on [buttonDestructive] use [textOnDestructive].
 *
 * Made by the SDK only, for Stream's companion modules; read the active set with
 * [currentStreamAITokens].
 */
@InternalAgentsApi
@Immutable
public data class StreamAITokens(
    public val textPrimary: Color,
    public val textSecondary: Color,
    public val textTertiary: Color,
    public val textDisabled: Color,
    public val accent: Color,
    public val textOnAccent: Color,
    public val backgroundApp: Color,
    public val backgroundElevation1: Color,
    public val buttonSecondaryBackground: Color,
    public val disabledBackground: Color,
    public val surfaceCard: Color,
    public val borderDefault: Color,
    public val borderSubtle: Color,
    public val inverseBackground: Color,
    public val inverseText: Color,
    public val inverseBorder: Color,
    public val userMessageBackground: Color,
    public val userMessageText: Color,
    public val suggestionIconTile: Color,
    public val reasoningRule: Color,
    public val spinnerArc: Color,
    public val error: Color,
    public val shadowElevation2: Color,
    public val shadowElevation3: Color,
    public val shadowElevation3Ambient: Color,
    public val shadowColor: Color,
    public val surfaceSubtle: Color,
    public val buttonDestructive: Color,
    public val textOnDestructive: Color,
    public val scrim: Color,
    public val borderSubtleSolid: Color,
)

/** Token sets for the default schemes, and a derivation for any other scheme. */
internal object StreamAITokenDefaults {
    val Light: StreamAITokens =
        StreamAITokens(
            textPrimary = Color(0xFF1A1B25),
            textSecondary = Color(0xFF414552),
            textTertiary = Color(0xFF687385),
            textDisabled = Color(0xFFA3ACBA),
            accent = Color(0xFF005FFF),
            textOnAccent = Color(0xFFFFFFFF),
            backgroundApp = Color(0xFFFFFFFF),
            backgroundElevation1 = Color(0xFFFFFFFF),
            buttonSecondaryBackground = Color(0xFFEBEEF1),
            disabledBackground = Color(0xFFEBEEF1),
            surfaceCard = Color(0xFFF6F8FA),
            borderDefault = Color(0xFFD5DBE1),
            borderSubtle = Color(0xFF1A1B25).copy(alpha = 0.1f),
            inverseBackground = Color(0xFF000000),
            inverseText = Color(0xFFFFFFFF),
            inverseBorder = Color(0xFFFFFFFF),
            userMessageBackground = Color(0xFFE3EDFF),
            userMessageText = Color(0xFF091A3B),
            suggestionIconTile = Color(0xFFF3F7FF),
            reasoningRule = Color(0xFFA3ACBA),
            spinnerArc = Color(0xFF005FFF),
            error = Color(0xFFD90D10),
            shadowElevation2 = Color.Black.copy(alpha = 0.06f),
            shadowElevation3 = Color.Black.copy(alpha = 0.11f),
            shadowElevation3Ambient = Color.Black.copy(alpha = 0.07f),
            shadowColor = Color.Black.copy(alpha = 0.45f),
            surfaceSubtle = Color(0xFFF6F8FA),
            buttonDestructive = Color(0xFFD90D10),
            textOnDestructive = Color(0xFFFFFFFF),
            scrim = Color(0x801A1B25),
            borderSubtleSolid = Color(0xFFEBEEF1),
        )

    val Dark: StreamAITokens =
        StreamAITokens(
            textPrimary = Color(0xFFF8F8F8),
            textSecondary = Color(0xFFD8D8D8),
            textTertiary = Color(0xFFABABAB),
            textDisabled = Color(0xFF6A6A6A),
            accent = Color(0xFF4586FF),
            textOnAccent = Color(0xFFFFFFFF),
            backgroundApp = Color(0xFF000000),
            backgroundElevation1 = Color(0xFF1C1C1C),
            buttonSecondaryBackground = Color(0xFF323232),
            disabledBackground = Color(0xFF323232),
            surfaceCard = Color(0xFF323232),
            borderDefault = Color(0xFF565656),
            borderSubtle = Color(0xFFFFFFFF).copy(alpha = 0.2f),
            inverseBackground = Color(0xFFFFFFFF),
            inverseText = Color(0xFF000000),
            inverseBorder = Color(0xFF000000),
            userMessageBackground = Color(0xFF142F63),
            userMessageText = Color(0xFFF3F7FF),
            suggestionIconTile = Color(0xFF142F63),
            reasoningRule = Color(0xFF6A6A6A),
            spinnerArc = Color(0xFFFFFFFF),
            error = Color(0xFFFC526A),
            shadowElevation2 = Color.Black.copy(alpha = 0.22f),
            shadowElevation3 = Color.Black.copy(alpha = 0.32f),
            shadowElevation3Ambient = Color.Black.copy(alpha = 0.22f),
            shadowColor = Color.Black,
            surfaceSubtle = Color(0xFF1C1C1C),
            buttonDestructive = Color(0xFFFC526A),
            textOnDestructive = Color(0xFFFFFFFF),
            scrim = Color(0xBF000000),
            borderSubtleSolid = Color(0xFF323232),
        )

    /** Derives tokens from [scheme] so a custom brand keeps its own colours. */
    fun from(scheme: ColorScheme): StreamAITokens {
        val dark = scheme.background.luminance() < 0.5f
        val textDisabled = scheme.onSurface.copy(alpha = 0.38f)
        return StreamAITokens(
            textPrimary = scheme.onSurface,
            textSecondary = scheme.onSurfaceVariant,
            textTertiary = scheme.onSurfaceVariant.copy(alpha = 0.7f),
            textDisabled = textDisabled,
            accent = scheme.primary,
            textOnAccent = scheme.onPrimary,
            backgroundApp = scheme.background,
            backgroundElevation1 = scheme.surfaceContainerLow,
            buttonSecondaryBackground = scheme.surfaceContainer,
            disabledBackground = scheme.surfaceContainer,
            surfaceCard = scheme.surfaceContainerLow,
            borderDefault = scheme.outline,
            borderSubtle = scheme.outlineVariant,
            inverseBackground = scheme.inverseSurface,
            inverseText = scheme.inverseOnSurface,
            inverseBorder = scheme.inverseOnSurface,
            // The roles the user bubble used before the design tokens, so a custom scheme keeps it.
            userMessageBackground = scheme.surfaceVariant,
            userMessageText = scheme.onSurface,
            suggestionIconTile = scheme.primary.copy(alpha = 0.08f),
            reasoningRule = textDisabled,
            spinnerArc = if (dark) scheme.onSurface else scheme.primary,
            error = scheme.error,
            shadowElevation2 = Color.Black.copy(alpha = if (dark) 0.22f else 0.06f),
            shadowElevation3 = Color.Black.copy(alpha = if (dark) 0.32f else 0.11f),
            shadowElevation3Ambient = Color.Black.copy(alpha = if (dark) 0.22f else 0.07f),
            shadowColor = if (dark) Color.Black else Color.Black.copy(alpha = 0.45f),
            surfaceSubtle = scheme.surfaceContainerLow,
            buttonDestructive = scheme.error,
            textOnDestructive = scheme.onError,
            scrim = scheme.scrim.copy(alpha = if (dark) 0.75f else 0.5f),
            borderSubtleSolid = scheme.outlineVariant,
        )
    }
}

/** Uses the default token sets for the default schemes and derives tokens for any other. */
internal fun tokensFor(scheme: ColorScheme): StreamAITokens =
    when (scheme) {
        StreamAIThemeDefaults.lightColorScheme() -> StreamAITokenDefaults.Light
        StreamAIThemeDefaults.darkColorScheme() -> StreamAITokenDefaults.Dark
        else -> StreamAITokenDefaults.from(scheme)
    }

/**
 * Tokens already derived per colour scheme. [ColorScheme] has identity equality, so an app that
 * builds a new scheme on every recomposition only adds entries the garbage collector drops with the
 * scheme.
 */
private val tokenCache = WeakHashMap<ColorScheme, StreamAITokens>()

/** [tokensFor], derived once per [scheme]. */
internal fun cachedTokensFor(scheme: ColorScheme): StreamAITokens =
    synchronized(tokenCache) { tokenCache.getOrPut(scheme) { tokensFor(scheme) } }

/**
 * The active tokens, resolved from [MaterialTheme.colorScheme], so a [MaterialTheme] nested inside
 * [StreamAITheme] reaches the token-based parts too.
 */
@Composable
@ReadOnlyComposable
internal fun streamAITokens(): StreamAITokens = cachedTokensFor(MaterialTheme.colorScheme)

/**
 * The active tokens, resolved from [MaterialTheme.colorScheme] as the AI components resolve them,
 * for Stream's companion modules.
 */
@InternalAgentsApi
@Composable
@ReadOnlyComposable
public fun currentStreamAITokens(): StreamAITokens = streamAITokens()
