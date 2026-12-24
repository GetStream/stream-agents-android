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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The captions show the words being said, else a line for the call's state, else nothing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceCaptionsTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun noAnimations() {
        Settings.Global.putFloat(
            compose.activity.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            0f,
        )
    }

    @Test
    fun `spoken words show over any state line`() {
        val words = VoiceCaption("Two tables are free at eight.", isUser = false)

        compose.setContent {
            VoiceCaptions(caption = words, phase = CallConnectionState.Thinking, isMuted = true)
        }

        compose.onNode(hasText("Two tables are free at eight.")).assertExists()
        compose.onNode(hasText("You're muted")).assertDoesNotExist()
        compose.onNode(hasText("Thinking…")).assertDoesNotExist()
    }

    @Test
    fun `connecting shows Connecting…`() {
        compose.setContent { VoiceCaptions(caption = null, phase = CallConnectionState.Connecting) }

        compose.onNode(hasText("Connecting…")).assertExists()
    }

    @Test
    fun `muted while connecting shows You're muted`() {
        compose.setContent {
            VoiceCaptions(caption = null, phase = CallConnectionState.Connecting, isMuted = true)
        }

        compose.onNode(hasText("You're muted")).assertExists()
        compose.onNode(hasText("Connecting…")).assertDoesNotExist()
    }

    @Test
    fun `thinking and working show Thinking…`() {
        compose.setContent {
            VoiceCaptions(caption = null, phase = CallConnectionState.Thinking)
            VoiceCaptions(caption = null, phase = CallConnectionState.Working(listOf("search")))
        }

        assertEquals(2, compose.onAllNodes(hasText("Thinking…")).fetchSemanticsNodes().size)
    }

    @Test
    fun `muted shows You're muted`() {
        val faded = VoiceCaption("Hello", isUser = true, isVisible = false)

        compose.setContent {
            VoiceCaptions(caption = faded, phase = CallConnectionState.Listening, isMuted = true)
        }

        compose.onNode(hasText("You're muted")).assertExists()
        compose.onNode(hasText("Hello")).assertDoesNotExist()
    }

    @Test
    fun `unmuting does not bring back words that were already hidden`() {
        val faded = VoiceCaption("Hello", isUser = true, isVisible = false)
        var muted by mutableStateOf(true)

        compose.setContent {
            VoiceCaptions(caption = faded, phase = CallConnectionState.Listening, isMuted = muted)
        }
        compose.onNode(hasText("You're muted")).assertExists()

        muted = false
        compose.waitForIdle()

        // The muted line fades out; the hidden words are not drawn again.
        compose.onNode(hasText("Hello")).assertDoesNotExist()
    }

    @Test
    fun `a two-line caption is not cut off at a larger font size`() {
        val words = VoiceCaption("Two tables\nat eight", isUser = false)

        compose.setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(
                LocalDensity provides Density(density.density, fontScale = 1.3f)
            ) {
                VoiceCaptions(caption = words, phase = CallConnectionState.Speaking)
            }
        }

        val results = mutableListOf<TextLayoutResult>()
        compose.onNode(hasText("Two tables\nat eight")).performSemanticsAction(
            SemanticsActions.GetTextLayoutResult
        ) {
            it(results)
        }
        val layout = results.single()
        assertEquals(2, layout.lineCount)
        assertFalse(layout.didOverflowHeight)
    }

    @Test
    fun `listening, speaking and no call show no state line`() {
        compose.setContent {
            VoiceCaptions(caption = null, phase = CallConnectionState.Listening)
            VoiceCaptions(caption = null, phase = CallConnectionState.Speaking)
            VoiceCaptions(caption = null, phase = CallConnectionState.Idle, isMuted = true)
        }

        val stateLines = compose.onAllNodes(hasText("…", substring = true)).fetchSemanticsNodes()
        assertEquals(0, stateLines.size)
        compose.onNode(hasText("You're muted")).assertDoesNotExist()
    }

    @Test
    fun `captions made the old way carry no state`() {
        val params = VoiceCaptionsParams(caption = null)
        assertEquals(CallConnectionState.Idle, params.phase)
        assertFalse(params.isMuted)
        // A copy keeps the state it was made with.
        val connecting = VoiceCaptionsParams(caption = null, phase = CallConnectionState.Connecting)
        assertEquals(CallConnectionState.Connecting, connecting.copy(caption = null).phase)

        compose.setContent { VoiceComponentFactory.Default.Captions(params) }

        compose.onNode(hasText("Connecting…")).assertDoesNotExist()
        compose.onNode(hasText("Thinking…")).assertDoesNotExist()
        compose.onNode(hasText("You're muted")).assertDoesNotExist()
    }
}
