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

@file:OptIn(InternalAgentsApi::class)

package io.getstream.agents.android.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import io.getstream.agents.android.core.InternalAgentsApi
import kotlin.test.assertEquals
import kotlin.test.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The tokens follow the nearest [MaterialTheme], also one nested inside [StreamAITheme]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class StreamAITokensTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun aMaterialThemeNestedInStreamAIThemeReachesTheTokens() {
        val nested = darkColorScheme()
        var outer: StreamAITokens? = null
        var inner: StreamAITokens? = null
        compose.setContent {
            StreamAITheme(darkTheme = false) {
                outer = streamAITokens()
                MaterialTheme(colorScheme = nested) { inner = streamAITokens() }
            }
        }
        compose.waitForIdle()

        assertSame(StreamAITokenDefaults.Light, outer)
        assertEquals(StreamAITokenDefaults.from(nested), inner)
    }

    @Test
    fun theTokensAreDerivedOncePerScheme() {
        val scheme = darkColorScheme()

        assertSame(cachedTokensFor(scheme), cachedTokensFor(scheme))
    }

    @Test
    fun theCurrentTokensAreTheOnesTheComponentsDrawWith() {
        val custom = lightColorScheme(primary = Color(0xFF6200EE))
        var stream: StreamAITokens? = null
        var nested: StreamAITokens? = null
        compose.setContent {
            StreamAITheme(darkTheme = true) {
                stream = currentStreamAITokens()
                MaterialTheme(colorScheme = custom) { nested = currentStreamAITokens() }
            }
        }
        compose.waitForIdle()

        assertSame(StreamAITokenDefaults.Dark, stream)
        assertEquals(StreamAITokenDefaults.from(custom), nested)
    }

    @Test
    fun theDefaultSchemesGiveTheDesignSubtleSurfaceDestructiveButtonScrimAndSolidBorder() {
        val light = tokensFor(StreamAIThemeDefaults.lightColorScheme())
        val dark = tokensFor(StreamAIThemeDefaults.darkColorScheme())

        assertEquals(Color(0xFFF6F8FA), light.surfaceSubtle)
        assertEquals(Color(0xFFD90D10), light.buttonDestructive)
        assertEquals(Color.White, light.textOnDestructive)
        assertEquals(Color(0x801A1B25), light.scrim)
        assertEquals(Color(0xFFEBEEF1), light.borderSubtleSolid)
        assertEquals(Color(0xFF1C1C1C), dark.surfaceSubtle)
        assertEquals(Color(0xFFFC526A), dark.buttonDestructive)
        assertEquals(Color.White, dark.textOnDestructive)
        assertEquals(Color(0xBF000000), dark.scrim)
        assertEquals(Color(0xFF323232), dark.borderSubtleSolid)
    }

    @Test
    fun aCustomSchemeDerivesTheNewTokensFromItsRoles() {
        val scheme =
            lightColorScheme(
                surfaceContainerLow = Color(0xFF101112),
                error = Color(0xFF202122),
                onError = Color(0xFF252627),
                scrim = Color(0xFF303132),
                outlineVariant = Color(0xFF404142),
            )

        val tokens = tokensFor(scheme)

        assertEquals(Color(0xFF101112), tokens.surfaceSubtle)
        assertEquals(Color(0xFF202122), tokens.buttonDestructive)
        assertEquals(Color(0xFF252627), tokens.textOnDestructive)
        assertEquals(Color(0xFF303132).copy(alpha = 0.5f), tokens.scrim)
        assertEquals(Color(0xFF404142), tokens.borderSubtleSolid)
    }

    @Test
    fun aCustomDarkSchemeGetsADarkerScrim() {
        val tokens =
            tokensFor(darkColorScheme(background = Color(0xFF101010), scrim = Color(0xFF303132)))

        assertEquals(Color(0xFF303132).copy(alpha = 0.75f), tokens.scrim)
    }
}
