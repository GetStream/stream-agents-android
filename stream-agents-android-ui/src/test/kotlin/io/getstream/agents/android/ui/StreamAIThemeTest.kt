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

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import io.getstream.agents.android.core.InternalAgentsApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class StreamAIThemeTest {

    @Test
    fun theDefaultSchemesUseStreamColours() {
        assertEquals(Color(0xFF005FFF), StreamAIThemeDefaults.lightColorScheme().primary)
        assertEquals(Color.Black, StreamAIThemeDefaults.darkColorScheme().background)
    }

    @Test
    fun theComposerHasA24dpCorner() {
        assertEquals(RoundedCornerShape(24.dp), StreamAIShapes().composer)
    }

    @Test
    fun theDefaultSchemesGetTheStreamTokens() {
        assertSame(StreamAITokenDefaults.Light, tokensFor(StreamAIThemeDefaults.lightColorScheme()))
        assertSame(StreamAITokenDefaults.Dark, tokensFor(StreamAIThemeDefaults.darkColorScheme()))
    }

    @Test
    fun aCustomSchemeGetsTokensFromItsOwnColours() {
        val bubble = Color(0xFF123456)
        val bubbleText = Color(0xFF0F0F0F)
        val border = Color(0xFF654321)
        val primary = Color(0xFF0A66C2)
        val tokens =
            tokensFor(
                lightColorScheme(
                    primary = primary,
                    surfaceVariant = bubble,
                    onSurface = bubbleText,
                    secondaryContainer = Color(0xFFABCDEF),
                    outline = border,
                )
            )

        assertEquals(bubble, tokens.userMessageBackground)
        assertEquals(bubbleText, tokens.userMessageText)
        assertEquals(border, tokens.borderDefault)
        assertEquals(primary, tokens.accent)
        assertEquals(primary, tokens.spinnerArc)
        assertEquals(tokens.textDisabled, tokens.reasoningRule)
        assertEquals(Color.Black.copy(alpha = 0.06f), tokens.shadowElevation2)
        assertEquals(Color.Black.copy(alpha = 0.11f), tokens.shadowElevation3)
        assertEquals(Color.Black.copy(alpha = 0.07f), tokens.shadowElevation3Ambient)
        assertEquals(Color.Black.copy(alpha = 0.45f), tokens.shadowColor)
    }

    @Test
    fun theDefaultSchemesKeepTheDesignUserBubble() {
        val light = tokensFor(StreamAIThemeDefaults.lightColorScheme())
        val dark = tokensFor(StreamAIThemeDefaults.darkColorScheme())

        assertEquals(Color(0xFFE3EDFF), light.userMessageBackground)
        assertEquals(Color(0xFF091A3B), light.userMessageText)
        assertEquals(Color(0xFF142F63), dark.userMessageBackground)
        assertEquals(Color(0xFFF3F7FF), dark.userMessageText)
    }

    @Test
    fun aCustomDarkSchemeGetsDarkShadows() {
        val tokens = tokensFor(darkColorScheme(background = Color(0xFF101010)))

        assertEquals(Color.Black.copy(alpha = 0.22f), tokens.shadowElevation2)
        assertEquals(Color.Black.copy(alpha = 0.32f), tokens.shadowElevation3)
        assertEquals(Color.Black.copy(alpha = 0.22f), tokens.shadowElevation3Ambient)
        assertEquals(Color.Black, tokens.shadowColor)
    }

    @Test
    fun theDefaultTokensUseTheDisabledAndSpinnerColours() {
        val light = StreamAITokenDefaults.Light
        val dark = StreamAITokenDefaults.Dark

        assertEquals(Color(0xFFA3ACBA), light.textDisabled)
        assertEquals(light.textDisabled, light.reasoningRule)
        assertEquals(Color(0xFFEBEEF1), light.disabledBackground)
        assertEquals(Color(0xFF005FFF), light.spinnerArc)
        assertEquals(Color(0xFF6A6A6A), dark.textDisabled)
        assertEquals(dark.textDisabled, dark.reasoningRule)
        assertEquals(Color(0xFF323232), dark.disabledBackground)
        assertEquals(Color.White, dark.spinnerArc)
    }
}
