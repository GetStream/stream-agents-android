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

package io.getstream.agents.android.ui

import androidx.activity.ComponentActivity
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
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
}
