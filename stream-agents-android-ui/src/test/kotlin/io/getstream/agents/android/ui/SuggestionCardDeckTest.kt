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
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** [SuggestionCardDeck] on its own: the caller's expanded state, picks, Back and composing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SuggestionCardDeckTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    private val expandRequests = mutableListOf<Boolean>()
    private val clicked = mutableListOf<Suggestion>()

    private var shown by mutableStateOf(Cards)
    private var expanded by mutableStateOf(false)
    private var composing by mutableStateOf(false)

    /** Shows the deck; with [follow], the caller applies what the deck asks for. */
    private fun showDeck(follow: Boolean = false) {
        compose.setContent {
            StreamAITheme {
                SuggestionCardDeck(
                    suggestions = shown,
                    expanded = expanded,
                    onExpandedChange = {
                        expandRequests += it
                        if (follow) expanded = it
                    },
                    onSuggestionClick = { clicked += it },
                    composing = composing,
                    header = { Text(Header) },
                )
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun aTapOnTheStackAsksToExpand() {
        showDeck()

        compose.onNodeWithText(Cards[0].title).performClick()
        compose.waitForIdle()

        assertEquals(listOf(true), expandRequests)
        assertEquals(emptyList(), clicked)
        compose.onNodeWithText(Cards[0].actionLabel!!).assertDoesNotExist()
    }

    @Test
    fun aLoneCardIsPickedOnTapRatherThanExpanded() {
        val lone = Suggestion(title = "Plan my week", prompt = "Plan my week, please")
        shown = listOf(lone)
        showDeck()

        compose.onNodeWithText(lone.title).performClick()
        compose.waitForIdle()

        assertEquals(listOf(lone), clicked)
        assertEquals(emptyList(), expandRequests)
    }

    @Test
    fun expandedShowsEveryCardWithItsButton() {
        expanded = true
        showDeck()

        Cards.forEach { compose.onNodeWithText(it.actionLabel!!).assertExists() }
    }

    @Test
    fun aTapOnACardReportsThatSuggestion() {
        expanded = true
        showDeck()

        compose.onNodeWithText(Cards[1].actionLabel!!).performClick()
        compose.onNodeWithText(Cards[0].title).performClick()
        compose.waitForIdle()

        assertEquals(listOf(Cards[1], Cards[0]), clicked)
        assertEquals(emptyList(), expandRequests)
        compose.onNodeWithText(Cards[0].actionLabel!!).assertExists()
    }

    @Test
    fun backAsksToCollapse() {
        expanded = true
        showDeck()

        compose.runOnIdle {
            assertTrue(compose.activity.onBackPressedDispatcher.hasEnabledCallbacks())
            compose.activity.onBackPressedDispatcher.onBackPressed()
        }
        compose.waitForIdle()

        assertEquals(listOf(false), expandRequests)
    }

    @Test
    fun withTheStateKeptByTheCallerATapOpensAndBackCloses() {
        showDeck(follow = true)

        compose.onNodeWithText(Cards[0].title).performClick()
        compose.waitForIdle()
        Cards.forEach { compose.onNodeWithText(it.actionLabel!!).assertExists() }

        compose.runOnIdle { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()

        compose.onNodeWithText(Cards[0].actionLabel!!).assertDoesNotExist()
        compose.onNodeWithText(Cards[0].title).assertIsDisplayed()
        assertEquals(listOf(true, false), expandRequests)
    }

    @Test
    fun cardsIgnoreTapsWhileComposing() {
        showDeck()
        val front = centerOf(Cards[0].title)

        composing = true
        compose.waitForIdle()
        compose.onRoot().performTouchInput { click(front) }
        compose.waitForIdle()

        compose.onNodeWithText(Cards[0].title).assertDoesNotExist()
        compose.onNodeWithText(Header).assertIsDisplayed()
        assertEquals(emptyList(), expandRequests)
        assertEquals(emptyList(), clicked)
    }

    @Test
    fun anEmptyListDrawsNothing() {
        shown = emptyList()
        expanded = true
        showDeck()

        compose.onNodeWithText(Header).assertDoesNotExist()
        compose.runOnIdle {
            assertFalse(compose.activity.onBackPressedDispatcher.hasEnabledCallbacks())
        }
    }

    @Test
    fun cardsThatComeBackWhileExpandedShowAsTheList() {
        expanded = true
        showDeck()

        shown = emptyList()
        compose.waitForIdle()
        shown = Cards
        compose.waitForIdle()

        Cards.forEach { compose.onNodeWithText(it.actionLabel!!).assertExists() }
        assertEquals(emptyList(), expandRequests)
    }

    @Test
    fun theHeaderIsShownAboveTheStack() {
        showDeck()

        val header = compose.onNodeWithText(Header).assertIsDisplayed().fetchSemanticsNode()
        val front = compose.onNodeWithText(Cards[0].title).fetchSemanticsNode()
        assertTrue(header.boundsInRoot.bottom <= front.boundsInRoot.top)
    }

    @Test
    fun theHeaderStepsAsideWhileExpanded() {
        expanded = true
        showDeck()

        compose.onNodeWithText(Header).assertDoesNotExist()
    }

    /** On a tall screen the two open cards end above where the header stood. */
    @Test
    @Config(sdk = [34], qualifiers = "w360dp-h900dp")
    fun theHeaderTakesNoTapsWhileExpandedAndKeepsItsState() {
        shown =
            listOf(
                Suggestion(title = "Plan my week", prompt = "Plan my week"),
                Suggestion(title = "Draft an email", prompt = "Draft an email"),
            )
        var signIns = 0
        compose.setContent {
            StreamAITheme {
                SuggestionCardDeck(
                    suggestions = shown,
                    expanded = expanded,
                    onExpandedChange = { expanded = it },
                    onSuggestionClick = { clicked += it },
                    header = {
                        var taps by remember { mutableIntStateOf(0) }
                        Button(
                            onClick = {
                                taps++
                                signIns++
                            }
                        ) {
                            Text("Sign in $taps")
                        }
                    },
                )
            }
        }
        compose.onNodeWithText("Sign in 0").performClick()
        compose.waitForIdle()
        val button = centerOf("Sign in 1")

        // Mid-fade, the header is still placed but takes no taps.
        compose.mainClock.autoAdvance = false
        expanded = true
        Snapshot.sendApplyNotifications()
        repeat(3) { compose.mainClock.advanceTimeByFrame() }
        val midway = topOf(shown[1].title)
        compose.onRoot().performTouchInput { click(button) }
        compose.mainClock.autoAdvance = true
        compose.waitForIdle()
        assertTrue(midway > topOf(shown[1].title) + 1f, "the click landed mid-fade")
        assertEquals(1, signIns)

        compose.onRoot().performTouchInput { click(button) }
        compose.waitForIdle()

        assertEquals(1, signIns)
        assertEquals(emptyList(), clicked)
        expanded = false
        compose.waitForIdle()
        compose.onNodeWithText("Sign in 1").assertIsDisplayed()
    }

    private fun topOf(text: String): Float =
        compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.top

    private fun centerOf(text: String): Offset =
        compose.onNodeWithText(text).fetchSemanticsNode().boundsInRoot.center

    private companion object {
        const val Header = "How can I help?"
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
