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

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

internal class A2UIThemeTest {

    private val base = lightColorScheme()

    @Test
    fun `an empty theme leaves the scheme as it is`() {
        // A color scheme has no equality of its own; its text names every role.
        assertEquals(base.toString(), A2UITheme().colorScheme(base).toString())
    }

    @Test
    fun `each color replaces its roles`() {
        val scheme =
            A2UITheme(
                    accent = Color(0xFF000001),
                    onAccent = Color(0xFF000002),
                    text = Color(0xFF000003),
                    secondaryText = Color(0xFF000004),
                    surface = Color(0xFF000005),
                    subtleSurface = Color(0xFF000006),
                    border = Color(0xFF000007),
                    error = Color(0xFF000008),
                )
                .colorScheme(base)

        assertEquals(Color(0xFF000001), scheme.primary)
        assertEquals(Color(0xFF000002), scheme.onPrimary)
        assertEquals(Color(0xFF000003), scheme.onSurface)
        assertEquals(Color(0xFF000003), scheme.onBackground)
        assertEquals(Color(0xFF000004), scheme.onSurfaceVariant)
        assertEquals(Color(0xFF000005), scheme.surface)
        assertEquals(Color(0xFF000005), scheme.surfaceContainerHigh)
        assertEquals(Color(0xFF000006), scheme.surfaceVariant)
        assertEquals(Color(0xFF000007), scheme.outline)
        assertEquals(Color(0xFF000007), scheme.outlineVariant)
        assertEquals(Color(0xFF000008), scheme.error)
    }

    @Test
    fun `one color leaves the roles of the others as they are`() {
        val scheme = A2UITheme(accent = Color.Red).colorScheme(base)

        assertEquals(Color.Red, scheme.primary)
        assertEquals(base.onPrimary, scheme.onPrimary)
        assertEquals(base.onSurface, scheme.onSurface)
        assertEquals(base.onSurfaceVariant, scheme.onSurfaceVariant)
        assertEquals(base.surface, scheme.surface)
        assertEquals(base.outline, scheme.outline)
        assertEquals(base.error, scheme.error)
    }

    @Test
    fun `roles the theme does not name keep the base`() {
        val scheme =
            A2UITheme(
                    accent = Color.Red,
                    onAccent = Color.Red,
                    text = Color.Red,
                    secondaryText = Color.Red,
                    surface = Color.Red,
                    subtleSurface = Color.Red,
                    border = Color.Red,
                    error = Color.Red,
                )
                .colorScheme(base)

        assertEquals(base.secondaryContainer, scheme.secondaryContainer)
        assertEquals(base.primaryContainer, scheme.primaryContainer)
        assertEquals(base.tertiaryContainer, scheme.tertiaryContainer)
        assertEquals(base.surfaceContainer, scheme.surfaceContainer)
        assertEquals(base.surfaceContainerLow, scheme.surfaceContainerLow)
    }

    @Test
    fun `the clock face takes the subtle surface, or else the surface`() {
        val both = A2UITheme(surface = Color.Red, subtleSurface = Color.Green).colorScheme(base)
        val surfaceOnly = A2UITheme(surface = Color.Red).colorScheme(base)
        val neither = A2UITheme(accent = Color.Red).colorScheme(base)

        assertEquals(Color.Green, both.surfaceContainerHighest)
        assertEquals(Color.Red, surfaceOnly.surfaceContainerHighest)
        assertEquals(base.surfaceContainerHighest, neither.surfaceContainerHighest)
    }

    @Test
    fun `selected controls take the accent and the color on it`() {
        val theme = A2UITheme(accent = Color.Red, onAccent = Color.Green)

        val selected = theme.selectedColors(theme.colorScheme(base))

        assertEquals(Color.Red, selected?.container)
        assertEquals(Color.Green, selected?.content)
    }

    @Test
    fun `without an accent selected controls keep their own colors`() {
        val theme = A2UITheme(onAccent = Color.Green, text = Color.Red)

        assertNull(theme.selectedColors(theme.colorScheme(base)))
        assertNull(null.selectedColors(base))
    }
}
