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

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertWidthIsEqualTo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the default factory draws for the call screen's frame. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceComponentFactoryDefaultsTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun noAnimations() {
        // The glow's frame loop runs only while animations are on.
        Settings.Global.putFloat(
            compose.activity.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            0f,
        )
    }

    @Test
    fun `the default indicator shows no status label and is 201 dp wide`() {
        val params =
            VoiceIndicatorParams(
                phase = CallConnectionState.Listening,
                audioLevel = { 0.5f },
                visual = VoiceVisual.Glow,
                colors = emptyList(),
                listeningColors = emptyList(),
                modifier = Modifier.testTag("indicator"),
            )

        compose.setContent {
            Box(Modifier.width(400.dp)) { VoiceComponentFactory.Default.Indicator(params) }
        }

        compose.onNode(hasText("Listening")).assertDoesNotExist()
        compose.onNodeWithTag("indicator").assertWidthIsEqualTo(201.dp)
    }

    @Test
    fun `VoiceIndicator called directly still shows its status label`() {
        compose.setContent {
            VoiceIndicator(phase = CallConnectionState.Listening, audioLevel = { 0.5f })
        }

        compose.onNode(hasText("Listening")).assertExists()
    }

    @Test
    fun `the default top bar is the header`() {
        val state = VoiceState.preview(phase = CallConnectionState.Connecting, connectedAt = null)

        compose.setContent { VoiceComponentFactory.Default.TopBar(VoiceTopBarParams(state)) }

        compose.onNode(hasText("Assistant")).assertExists()
        compose.onNode(hasText("Connecting…")).assertExists()
    }
}
