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

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import io.getstream.agents.android.ui.StreamAITheme
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The glow's default colour is the theme's accent, alone, in every state. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceVisualizationDefaultsTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `the default glow is the theme's accent alone`() {
        val seen = mutableMapOf<String, List<Color>>()

        compose.setContent {
            StreamAITheme(darkTheme = false) { seen["light"] = VoiceVisualizationDefaults.colors() }
            StreamAITheme(darkTheme = true) { seen["dark"] = VoiceVisualizationDefaults.colors() }
            MaterialTheme(colorScheme = lightColorScheme(primary = Color(0xFF00897B))) {
                seen["custom"] = VoiceVisualizationDefaults.colors()
            }
        }
        compose.waitForIdle()

        assertEquals(listOf(Color(0xFF005FFF)), seen["light"])
        assertEquals(listOf(Color(0xFF4586FF)), seen["dark"])
        assertEquals(listOf(Color(0xFF00897B)), seen["custom"])
    }
}
