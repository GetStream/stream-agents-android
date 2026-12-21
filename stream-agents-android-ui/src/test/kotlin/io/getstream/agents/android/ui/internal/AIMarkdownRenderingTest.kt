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

package io.getstream.agents.android.ui.internal

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performFirstLinkClick
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.elements.MarkdownParagraph
import io.getstream.agents.android.core.InternalAgentsApi
import kotlin.test.assertEquals
import org.intellij.markdown.ast.getTextInNode
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A growing reply is parsed on a background thread and redraws only the blocks that changed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AIMarkdownRenderingTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    // How many times each paragraph was drawn, by its text.
    private val draws = mutableMapOf<String, Int>()

    private val countingComponents =
        markdownComponents(
            paragraph = {
                val paragraph = it.node.getTextInNode(it.content).toString()
                draws[paragraph] = (draws[paragraph] ?: 0) + 1
                MarkdownParagraph(it.content, it.node, style = it.typography.paragraph)
            }
        )

    private fun shows(text: String) =
        compose
            .onAllNodesWithText(text, substring = true, useUnmergedTree = true)
            .fetchSemanticsNodes()
            .isNotEmpty()

    // A text that grows the reply shows once its parse, on a background thread, lands.
    private fun waitForText(text: String) = compose.waitUntil { shows(text) }

    @Test
    fun aGrowingReplyKeepsItsTextOnScreenUntilEachNewTextShows() {
        val words = List(20) { "word$it" }
        var text by mutableStateOf(words.first())
        compose.setContent { AIMarkdown(text = text) }
        compose.waitForIdle()

        words.indices.drop(1).forEach { last ->
            text = words.take(last + 1).joinToString(" ")
            compose
                .onNodeWithText(words[last - 1], substring = true, useUnmergedTree = true)
                .assertExists()
            waitForText(words[last])
        }
    }

    @Test
    fun theFirstTextOfAReplyThatStartsBlankShowsOnItsFirstFrame() {
        var text by mutableStateOf("")
        compose.setContent { AIMarkdown(text = text) }
        compose.waitForIdle()
        text = "\n\n"
        compose.waitForIdle()
        compose.mainClock.autoAdvance = false

        text = "\n\nHello"
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeByFrame()

        compose.onNodeWithText("Hello", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun aReplyThatGrowsFasterThanItParsesEndsOnItsLatestText() {
        var text by mutableStateOf("Start")
        compose.setContent { AIMarkdown(text = text) }
        compose.waitForIdle()

        repeat(50) {
            text += " word$it"
            compose.mainClock.advanceTimeByFrame()
        }
        waitForText("word49")
        compose.waitForIdle()

        compose.onNodeWithText("word49", substring = true, useUnmergedTree = true).assertExists()
    }

    @Test
    fun whileAReplyGrowsABlockThatIsAlreadyCompleteIsNotDrawnAgain() {
        // Links with the same label in both blocks, as the parser stores each in turn.
        val first = "The first paragraph, with a [link](https://example.com/1)."
        var text by mutableStateOf("$first\n\nThe second, with a [link](https://example.com/2)")
        compose.setContent { AIMarkdown(text = text, components = countingComponents) }
        compose.waitForIdle()

        listOf(" that", " keeps", " growing.").forEach {
            text += it
            waitForText(it.trim())
        }

        assertEquals(1, draws[first])
        compose
            .onNodeWithText("keeps growing.", substring = true, useUnmergedTree = true)
            .assertExists()
    }

    @Test
    fun aReferenceLinkResolvesWhenItsDefinitionArrivesLaterInTheReply() {
        val opened = mutableListOf<String>()
        val uriHandler =
            object : UriHandler {
                override fun openUri(uri: String) {
                    opened += uri
                }
            }
        var text by mutableStateOf("Read the [docs][d].\n\nMore text")
        compose.setContent {
            CompositionLocalProvider(LocalUriHandler provides uriHandler) {
                AIMarkdown(text = text)
            }
        }
        compose.waitForIdle()

        text += "\n\n[d]: https://example.com/docs\n\nDone"
        waitForText("Done")

        compose
            .onNodeWithText("docs", substring = true, useUnmergedTree = true)
            .performFirstLinkClick()
        assertEquals(listOf("https://example.com/docs"), opened)
    }
}
