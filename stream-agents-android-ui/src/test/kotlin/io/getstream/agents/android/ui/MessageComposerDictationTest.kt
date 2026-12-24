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

import android.Manifest
import android.content.ComponentName
import android.content.IntentFilter
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.getstream.agents.android.core.ActiveVoiceCall
import io.getstream.agents.android.core.AgentSession
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.StreamAgents
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSpeechRecognizer

/**
 * What reaches the composer's field from the speech recognizer around Cancel and Send, and what a
 * call on this device does to dictation.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class MessageComposerDictationTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val sent = mutableListOf<String>()
    private val sessionFlow = MutableStateFlow<AgentSession?>(null)

    private var server: LocalAgentServer? = null
    private var agents: StreamAgents? = null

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

        val state = composerState()
        // The waveform ticks while listening, so the clock is driven by hand.
        compose.mainClock.autoAdvance = false
        compose.setContent { StreamAITheme { MessageComposer(state = state) } }
        settle()
    }

    @Test
    fun cancelRestoresTheTextAndIgnoresALatePartialResult() {
        compose.onNode(hasSetTextAction()).performTextInput("Before")
        settle()
        startListening()
        partialResults("hello world")

        compose.onNodeWithContentDescription(CancelDictation).performClick()
        settle()
        assertEquals("Before", fieldText())

        partialResults("late words")
        assertEquals("Before", fieldText())
    }

    @Test
    fun sendWhileListeningSendsWhatWasHeardAndIgnoresALateFinalResult() {
        startListening()
        partialResults("send this")

        compose.onNodeWithContentDescription(SendMessage).performClick()
        settle()
        assertEquals(listOf("send this"), sent)
        assertEquals("", fieldText())

        results("send this please")
        assertEquals("", fieldText())
        assertEquals(1, sent.size)
    }

    @Test
    fun sendWithTypedTextAndNothingHeardOnlyStopsListening() {
        compose.onNode(hasSetTextAction()).performTextInput("Before")
        settle()
        startListening()

        compose.onNodeWithContentDescription(SendMessage).performClick()
        settle()
        assertEquals(emptyList(), sent)
        assertEquals("Before", fieldText())

        results("hello")
        assertEquals("Before hello", fieldText())
        assertEquals(emptyList(), sent)
    }

    @Test
    fun sendWithTypedTextAndSomethingHeardSendsBoth() {
        compose.onNode(hasSetTextAction()).performTextInput("Before")
        settle()
        startListening()
        partialResults("hello")

        compose.onNodeWithContentDescription(SendMessage).performClick()
        settle()
        assertEquals(listOf("Before hello"), sent)
        assertEquals("", fieldText())
    }

    @Test
    fun dictationShowsDisabledWhileThisDeviceIsOnACall() {
        val session = openSession()
        val call = call()
        session.attachCall(call)
        settle()

        compose.onNodeWithContentDescription(VoiceDictation).assertIsNotEnabled()

        session.detachCall(call)
        settle()
        compose.onNodeWithContentDescription(VoiceDictation).assertIsEnabled()
    }

    @Test
    fun aDictationUnderWayStopsWhenACallStarts() {
        val session = openSession()
        startListening()
        partialResults("book a table")

        session.attachCall(call())
        settle()

        compose.onNodeWithContentDescription(StopDictation).assertDoesNotExist()
        compose.onNodeWithText(Transcribing).assertExists()
        results("book a table for two")
        assertEquals("book a table for two", fieldText())
        assertEquals(emptyList(), sent)
    }

    @After
    fun tearDown() {
        sessionFlow.value?.let { runBlocking { it.close() } }
        agents?.close()
        server?.close()
    }

    /** Opens a session on a loopback router and hands it to the composer's state. */
    private fun openSession(): AgentSession {
        val server = LocalAgentServer().also { server = it }
        val agents = StreamAgents(url = server.url, customerId = "acme").also { agents = it }
        val session = runBlocking { agents.agent("concierge").chat() }
        sessionFlow.value = session
        settle()
        return session
    }

    private fun call(): ActiveVoiceCall =
        ActiveVoiceCall(
            connectedAt = 0L,
            isMuted = MutableStateFlow(false),
            onSetMuted = {},
            onHangUp = {},
        )

    /** A ready conversation with no messages whose session is [sessionFlow]. */
    private fun composerState(): AgentSessionState =
        AgentSessionState(
            connection = MutableStateFlow<SessionConnectionState>(SessionConnectionState.Ready),
            messages = MutableStateFlow(emptyList()),
            status = MutableStateFlow<ThinkingStatus>(ThinkingStatus.Idle),
            hasMessages = MutableStateFlow(false),
            hasOlderMessages = MutableStateFlow(false),
            isOffline = MutableStateFlow(false),
            activeToolCalls = MutableStateFlow(emptyList()),
            session = sessionFlow,
            sendAction = { text, _, _ -> sent += text },
            interruptAction = {},
            retryAction = {},
            clearErrorAction = {},
            loadOlderAction = {},
            decideToolAction = { _, _ -> },
            connectToolAction = { _, _ -> },
            declineToolAuthAction = {},
            closeAction = {},
        )

    private fun startListening() {
        compose.onNodeWithContentDescription(VoiceDictation).performClick()
        settle()
    }

    private fun partialResults(text: String) {
        compose.runOnUiThread { recognizer().triggerOnPartialResults(heard(text)) }
        settle()
    }

    private fun results(text: String) {
        compose.runOnUiThread { recognizer().triggerOnResults(heard(text)) }
        settle()
    }

    private fun heard(text: String) =
        Bundle().apply {
            putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(text))
        }

    private fun recognizer(): ShadowSpeechRecognizer =
        Shadow.extract(ShadowSpeechRecognizer.getLatestSpeechRecognizer())

    private fun fieldText(): String =
        compose
            .onNode(hasSetTextAction())
            .fetchSemanticsNode()
            .config
            .getOrNull(SemanticsProperties.EditableText)
            ?.text
            .orEmpty()

    private fun settle() {
        repeat(3) {
            compose.mainClock.advanceTimeBy(16)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private companion object {
        const val VoiceDictation = "Voice dictation"
        const val CancelDictation = "Cancel dictation"
        const val SendMessage = "Send message"
        const val StopDictation = "Stop dictation"
        const val Transcribing = "Transcribing…"
    }
}
