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

import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import java.time.Duration
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock

/** The call screen's header: a title over the call's state or its time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceTopBarTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `the header shows Assistant and Connecting… while connecting`() {
        val state = VoiceState.preview(phase = CallConnectionState.Connecting, connectedAt = null)

        compose.setContent { VoiceTopBar(state = state) }

        compose.onNode(hasText("Assistant")).assertExists()
        compose.onNode(hasText("Connecting…")).assertExists()
    }

    @Test
    fun `once connected it reads Voice chat and the time since the call connected, each second`() {
        val state =
            VoiceState.preview(
                phase = CallConnectionState.Listening,
                connectedAt = SystemClock.elapsedRealtime() - 42_000L,
            )

        compose.setContent { VoiceTopBar(state = state) }

        // Robolectric's clock stands still until the test moves it.
        compose.onNode(hasText("Voice chat · 00:42")).assertExists()
        compose.onNode(hasText("Connecting…")).assertDoesNotExist()

        ShadowSystemClock.advanceBy(Duration.ofSeconds(1))
        compose.mainClock.advanceTimeBy(1_000L)
        compose.waitUntil(TIMEOUT_MS) {
            compose.onAllNodes(hasText("Voice chat · 00:43")).fetchSemanticsNodes().isNotEmpty()
        }
    }

    @Test
    fun `the header pads for the insets it is given`() {
        val state = VoiceState.preview(phase = CallConnectionState.Connecting, connectedAt = null)

        compose.setContent {
            Column {
                VoiceTopBar(
                    state = state,
                    windowInsets = WindowInsets(0),
                    modifier = Modifier.testTag("none"),
                )
                val screenInsets = WindowInsets(top = 40.dp)
                CompositionLocalProvider(LocalVoiceScreenInsets provides screenInsets) {
                    VoiceComponentFactory.Default.TopBar(VoiceTopBarParams(state))
                }
            }
        }

        val none = compose.onNodeWithTag("none").getUnclippedBoundsInRoot()
        val screen = compose.onAllNodes(hasText("Assistant"))[1].getUnclippedBoundsInRoot()
        // The default top bar takes the screen's top inset above its title.
        assertEquals(
            (none.bottom + 40.dp + 12.dp).value,
            screen.top.value,
            absoluteTolerance = 1f,
        )
    }

    @Test
    fun `no call and a failed call show the title alone`() {
        val idle = VoiceState.preview(phase = CallConnectionState.Idle)
        val failed = VoiceState.preview(phase = CallConnectionState.Failed, connectedAt = 1L)

        compose.setContent {
            VoiceTopBar(state = idle)
            VoiceTopBar(state = failed)
        }

        compose.onAllNodes(hasText("Assistant")).fetchSemanticsNodes().let {
            assertTrue(it.size == 2, "two titles, found ${it.size}")
        }
        compose.onNode(hasText("Voice chat", substring = true)).assertDoesNotExist()
        compose.onNode(hasText("Connecting…")).assertDoesNotExist()
    }

    @Test
    fun `a title replaces Assistant`() {
        val state = VoiceState.preview(phase = CallConnectionState.Connecting, connectedAt = null)

        compose.setContent { VoiceTopBar(state = state, title = "Juno") }

        compose.onNode(hasText("Juno")).assertExists()
        compose.onNode(hasText("Assistant")).assertDoesNotExist()
    }

    private companion object {
        const val TIMEOUT_MS = 5_000L
    }
}
