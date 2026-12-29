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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What TalkBack hears of the call's status on the default call screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceScreenAnnouncementsTest {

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
    fun `each phase is announced by exactly one polite live region`() {
        var state by mutableStateOf(stateIn(CallConnectionState.Connecting))
        compose.setContent { VoiceScreen(state = state) }

        listOf(
                CallConnectionState.Connecting to "Connecting",
                CallConnectionState.Ready to "Ready",
                CallConnectionState.Listening to "Listening",
                CallConnectionState.Thinking to "Thinking",
                // The captions say what the call is doing while the agent works: thinking.
                CallConnectionState.Working(listOf("search")) to "Thinking",
                CallConnectionState.Speaking to "Speaking",
            )
            .forEach { (phase, status) ->
                compose.runOnIdle { state = stateIn(phase) }

                val announced = politeLiveRegions()
                assertEquals(1, announced.size, "$phase is announced by $announced")
                assertTrue(
                    announced.single().contains(status),
                    "$phase is announced as ${announced.single()}",
                )
            }
    }

    /** What each polite live region on the screen says. */
    private fun politeLiveRegions(): List<String> =
        compose
            .onAllNodes(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite),
                useUnmergedTree = true,
            )
            .fetchSemanticsNodes()
            .map { node ->
                val text = node.config.getOrNull(SemanticsProperties.Text).orEmpty()
                val description =
                    node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
                (text.map { it.text } + description).joinToString(" ")
            }

    // No spoken words, so only the call's status is left to announce.
    private fun stateIn(phase: CallConnectionState): VoiceState =
        VoiceState.preview(phase = phase, caption = null, connectedAt = null)
}
