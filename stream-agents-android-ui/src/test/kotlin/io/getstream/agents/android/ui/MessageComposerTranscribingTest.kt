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

import android.Manifest
import android.content.ComponentName
import android.content.IntentFilter
import android.os.Looper
import android.speech.RecognitionService
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import kotlin.test.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The composer's actions while dictation waits for the final result of a reply in progress. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageComposerTranscribingTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var stops = 0

    @Before
    fun setUp() {
        // A recognizer service and the microphone permission, so the composer offers dictation.
        val app = compose.activity.application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val packageManager = shadowOf(app.packageManager)
        val service = ComponentName("com.example.recognizer", "com.example.recognizer.Service")
        packageManager.addServiceIfNotPresent(service)
        packageManager.addIntentFilterForService(
            service,
            IntentFilter(RecognitionService.SERVICE_INTERFACE),
        )

        val state =
            AgentSessionState.preview(
                messages = emptyList(),
                status = ThinkingStatus.Streaming,
                reply = null,
                onStop = { stops++ },
            )
        // The waveform ticks while listening, so the clock is driven by hand.
        compose.mainClock.autoAdvance = false
        compose.setContent { StreamAITheme { MessageComposer(state = state) } }
        settle()
    }

    @Test
    fun stopGeneratingStaysAvailableWhileTranscribing() {
        compose.onNodeWithContentDescription(VoiceDictation).performClick()
        settle()
        compose.onNodeWithContentDescription(StopDictation).performClick()
        settle()

        compose.onNodeWithContentDescription(StopGenerating).assertIsEnabled().performClick()
        settle()
        assertEquals(1, stops)
    }

    private fun settle() {
        repeat(3) {
            compose.mainClock.advanceTimeBy(16)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private companion object {
        const val VoiceDictation = "Voice dictation"
        const val StopDictation = "Stop dictation"
        const val StopGenerating = "Stop generating"
    }
}
