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
import android.os.Bundle
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSpeechRecognizer

/** How [AgentSessionScreen] shows its suggestions: a stack, the list, a pick, and closing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SuggestionStackTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private var topBar: TopBarParams? = null

    private val factory =
        object : AgentSessionComponentFactory {
            @Composable
            override fun TopBar(params: TopBarParams) {
                topBar = params
            }
        }

    private fun showScreen(
        suggestions: List<Suggestion> = Cards,
        state: AgentSessionState = AgentSessionState.preview(messages = emptyList(), reply = null),
        factory: AgentSessionComponentFactory = this.factory,
    ) {
        compose.setContent {
            StreamAITheme {
                AgentSessionScreen(
                    state = state,
                    suggestions = suggestions,
                    componentFactory = factory,
                )
            }
        }
        compose.waitForIdle()
    }

    private fun composerHolds(text: String) {
        compose
            .onNode(hasSetTextAction())
            .assert(
                SemanticsMatcher.expectValue(
                    SemanticsProperties.EditableText,
                    AnnotatedString(text),
                )
            )
    }

    @Test
    fun theStackShowsTheFrontCardWithoutButtons() {
        showScreen()

        compose.onNodeWithText(Cards[0].title).assertIsDisplayed()
        compose.onNodeWithText(Cards[1].actionLabel!!).assertDoesNotExist()
        assertNull(topBar?.onCloseSuggestions)
    }

    @Test
    fun aTapOnTheStackOpensTheList() {
        showScreen()

        compose.onNodeWithText(Cards[0].title).performClick()
        compose.waitForIdle()

        Cards.forEach { compose.onNodeWithText(it.actionLabel!!).assertExists() }
        assertNotNull(topBar?.onCloseSuggestions)
    }

    @Test
    fun pickingACardFillsTheComposerAndFocusesIt() {
        showScreen()
        compose.onNodeWithText(Cards[0].title).performClick()
        compose.waitForIdle()

        compose.onNodeWithText(Cards[1].actionLabel!!).performClick()
        compose.waitForIdle()

        composerHolds(Cards[1].prompt)
        compose.onNode(hasSetTextAction()).assertIsFocused()
        compose.onNodeWithText(Cards[1].actionLabel!!).assertDoesNotExist()
        assertNotNull(topBar?.onCloseSuggestions)
    }

    @Test
    fun closingTakesAnUntouchedPromptBackOut() {
        showScreen()
        compose.onNodeWithText(Cards[0].title).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(Cards[2].actionLabel!!).performClick()
        compose.waitForIdle()

        compose.runOnIdle { topBar?.onCloseSuggestions!!.invoke() }
        compose.waitForIdle()

        composerHolds("")
        compose.onNode(hasSetTextAction()).assertIsNotFocused()
        compose.onNodeWithText(Cards[2].actionLabel!!).assertDoesNotExist()
        assertNull(topBar?.onCloseSuggestions)
    }

    @Test
    fun closingKeepsAChangedPrompt() {
        showScreen()
        compose.onNodeWithText(Cards[0].title).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(Cards[1].actionLabel!!).performClick()
        compose.waitForIdle()
        compose.onNode(hasSetTextAction()).performTextInput("!")

        compose.runOnIdle { topBar?.onCloseSuggestions!!.invoke() }
        compose.waitForIdle()

        composerHolds(Cards[1].prompt + "!")
    }

    @Test
    fun backClosesTheList() {
        showScreen()
        compose.onNodeWithText(Cards[0].title).performClick()
        compose.waitForIdle()

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        compose.onNodeWithText(Cards[0].actionLabel!!).assertDoesNotExist()
        assertNull(topBar?.onCloseSuggestions)
    }

    @Test
    fun aFadedCardsButtonIgnoresTapsAfterAPick() {
        showScreen()
        compose.onNodeWithText(Cards[0].title).performClick()
        compose.waitForIdle()
        val faded = centerOf(Cards[0].actionLabel!!)

        compose.onNodeWithText(Cards[1].actionLabel!!).performClick()
        compose.waitForIdle()
        tapAt(faded)

        composerHolds(Cards[1].prompt)
    }

    @Test
    fun aFadedCardsButtonIgnoresTapsWhileTheComposerIsFocused() {
        showScreen()
        compose.onNodeWithText(Cards[0].title).performClick()
        compose.waitForIdle()
        val faded = centerOf(Cards[0].actionLabel!!)

        compose.onNode(hasSetTextAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()
        tapAt(faded)

        composerHolds("")
    }

    @Test
    fun theCardsKeepAwayFromATypedDraftOnceTheKeyboardHides() {
        // The test window isn't in touch mode, so focus let go of moves on to the first focusable
        // node, which would be the field again; the bar takes it instead.
        showScreen(
            factory =
                object : AgentSessionComponentFactory {
                    @Composable
                    override fun TopBar(params: TopBarParams) {
                        topBar = params
                        Box(Modifier.size(1.dp).focusable())
                    }
                }
        )
        val front = centerOf(Cards[0].title)

        compose.onNode(hasSetTextAction()).performTextInput("Book a table for")
        compose.waitForIdle()
        // Hiding the keyboard takes the focus off the field, and the draft stays.
        imeShows(true)
        imeShows(false)
        compose.onNode(hasSetTextAction()).assertIsNotFocused()

        compose.onNodeWithText(Cards[0].title).assertDoesNotExist()
        tapAt(front)
        assertNull(topBar?.onCloseSuggestions)
        composerHolds("Book a table for")
    }

    @Test
    fun theCardsKeepAwayWhileDictating() {
        allowDictation()
        showScreen()
        compose.onNodeWithText(Cards[0].title).performClick()
        compose.waitForIdle()
        val card = centerOf(Cards[1].actionLabel!!)
        // The waveform ticks while listening, so the clock is driven by hand from here.
        compose.mainClock.autoAdvance = false

        compose.onNodeWithContentDescription(VoiceDictation).performClick()
        settle()
        compose.onNodeWithText(Cards[1].actionLabel!!).assertDoesNotExist()
        compose.onRoot().performTouchInput { click(card) }
        settle()

        // Stopped, the dictation still waits for its final result.
        compose.onNodeWithContentDescription(StopDictation).performClick()
        settle()
        compose.onNodeWithText(Cards[1].actionLabel!!).assertDoesNotExist()
        compose.onRoot().performTouchInput { click(card) }
        settle()

        compose.runOnUiThread {
            val heard =
                Bundle().apply {
                    putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("hello"))
                }
            Shadow.extract<ShadowSpeechRecognizer>(
                    ShadowSpeechRecognizer.getLatestSpeechRecognizer()
                )
                .triggerOnResults(heard)
        }
        settle()
        composerHolds("hello")
    }

    private fun imeShows(visible: Boolean) {
        compose.runOnUiThread {
            val insets =
                WindowInsetsCompat.Builder()
                    .setInsets(
                        WindowInsetsCompat.Type.ime(),
                        Insets.of(0, 0, 0, if (visible) 600 else 0),
                    )
                    .setVisible(WindowInsetsCompat.Type.ime(), visible)
                    .build()
            val content = compose.activity.findViewById<ViewGroup>(android.R.id.content)
            ViewCompat.dispatchApplyWindowInsets(content.getChildAt(0), insets)
        }
        compose.waitForIdle()
    }

    /** A recognizer service and the microphone permission, so the composer offers dictation. */
    private fun allowDictation() {
        val app = compose.activity.application
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val packageManager = shadowOf(app.packageManager)
        val service = ComponentName("com.example.recognizer", "com.example.recognizer.Service")
        packageManager.addServiceIfNotPresent(service)
        packageManager.addIntentFilterForService(
            service,
            IntentFilter(RecognitionService.SERVICE_INTERFACE),
        )
    }

    private fun settle() {
        repeat(3) {
            compose.mainClock.advanceTimeBy(16)
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private fun centerOf(text: String): Offset =
        compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.center

    private fun tapAt(position: Offset) {
        compose.onRoot().performTouchInput { click(position) }
        compose.waitForIdle()
    }

    @Test
    fun thePickIsDroppedWhenTheCardsGoAwayButTheDraftStays() {
        val shown = mutableStateOf(Cards)
        val state = AgentSessionState.preview(messages = emptyList(), reply = null)
        compose.setContent {
            StreamAITheme {
                AgentSessionScreen(
                    state = state,
                    suggestions = shown.value,
                    componentFactory = factory,
                )
            }
        }
        compose.onNodeWithText(Cards[0].title).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(Cards[1].actionLabel!!).performClick()
        compose.waitForIdle()

        shown.value = emptyList()
        compose.waitForIdle()
        shown.value = Cards
        compose.waitForIdle()

        assertNull(topBar?.onCloseSuggestions)
        compose.onNodeWithText(Cards[1].actionLabel!!).assertDoesNotExist()
        composerHolds(Cards[1].prompt)
    }

    @Test
    fun aLoneCardIsPickedFromTheStack() {
        val lone = Suggestion(title = "Plan my week", prompt = "Plan my week, please")
        showScreen(suggestions = listOf(lone))

        compose.onNodeWithText(lone.title).performClick()
        compose.waitForIdle()

        composerHolds(lone.prompt)
    }

    @Test
    fun plainPromptsShowAsTitleCards() {
        val state = AgentSessionState.preview(messages = emptyList(), reply = null)
        compose.setContent {
            StreamAITheme { AgentSessionScreen(state = state, suggestions = listOf("Say hello")) }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Say hello").assertIsDisplayed()
        compose.onNodeWithText("Say hello").performClick()
        compose.waitForIdle()
        composerHolds("Say hello")
    }

    @Test
    fun focusingTheComposerFadesTheStackButNotTheGreeting() {
        showScreen()

        compose.onNode(hasSetTextAction()).performSemanticsAction(SemanticsActions.RequestFocus)
        compose.waitForIdle()

        compose.onNodeWithText(Cards[0].title).assertDoesNotExist()
        compose.onNodeWithText(EmptyTitle).assertIsDisplayed()
    }

    @Test
    fun theListAndThePickSurviveARestore() {
        val state = AgentSessionState.preview(messages = emptyList(), reply = null)
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            StreamAITheme {
                AgentSessionScreen(state = state, suggestions = Cards, componentFactory = factory)
            }
        }
        compose.onNodeWithText(Cards[0].title).performClick()
        compose.waitForIdle()
        compose.onNodeWithText(Cards[1].actionLabel!!).performClick()
        compose.waitForIdle()

        restoration.emulateSavedInstanceStateRestore()
        compose.waitForIdle()

        assertNotNull(topBar?.onCloseSuggestions)
        compose.onNodeWithText(Cards[1].actionLabel!!).assertDoesNotExist()
        composerHolds(Cards[1].prompt)
        compose.runOnIdle { topBar?.onCloseSuggestions!!.invoke() }
        compose.waitForIdle()
        composerHolds("")
        assertNull(topBar?.onCloseSuggestions)
    }

    @Test
    fun withoutTheLibraryComposerAPickSendsThePrompt() {
        val sent = mutableListOf<String>()
        val state =
            AgentSessionState.preview(messages = emptyList(), reply = null, onSend = { sent += it })
        val ownComposer =
            object : AgentSessionComponentFactory {
                @Composable override fun MessageComposer(params: MessageComposerParams) {}
            }
        val lone = Suggestion(title = "Plan my week", prompt = "Plan my week, please")
        compose.setContent {
            StreamAITheme {
                AgentSessionScreen(
                    state = state,
                    suggestions = listOf(lone),
                    componentFactory = ownComposer,
                )
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText(lone.title).performClick()
        compose.waitForIdle()

        assertEquals(listOf(lone.prompt), sent)
    }

    @Test
    fun noSuggestionsShowOnceTheConversationHasMessages() {
        showScreen(
            state =
                AgentSessionState.preview(
                    messages = listOf(AIMessage(id = "m", role = MessageRole.User, text = "Hi")),
                    reply = null,
                )
        )

        compose.onNodeWithText(Cards[0].title).assertDoesNotExist()
    }

    private companion object {
        const val EmptyTitle = "How can I help?"
        const val VoiceDictation = "Voice dictation"
        const val StopDictation = "Stop dictation"
        val Cards =
            listOf(
                Suggestion(
                    title = "What's on my calendar today?",
                    description = "List today's meetings with their times.",
                    prompt = "What's on my calendar today?",
                    actionLabel = "Check my calendar",
                ),
                Suggestion(
                    title = "Write my daily summary",
                    description = "Pull together what I finished today.",
                    prompt = "Write a summary of my day",
                    actionLabel = "Write summary",
                ),
                Suggestion(
                    title = "Catch me up on my inbox",
                    description = "Sum up the unread emails that need a reply.",
                    actionLabel = "Summarize inbox",
                ),
            )
    }
}
