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

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import io.getstream.agents.android.core.VoiceCallRecord
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The "Voice chat" line, on its own and in [MessageList]. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class VoiceCallStatusTest {

    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `an ended call reads Voice chat 04 32`() {
        showStatus(record("c-1", duration = 4.minutes + 32.seconds))

        compose.onNodeWithText("Voice chat · 04:32").assertExists()
    }

    @Test
    fun `from an hour it reads hh mm ss`() {
        showStatus(record("c-1", duration = 1.hours + 2.minutes + 3.seconds))

        compose.onNodeWithText("Voice chat · 01:02:03").assertExists()
    }

    @Test
    fun `cancelled and failed calls read their words with no length`() {
        val cancelled = record("c-1", duration = null, outcome = VoiceCallRecord.Outcome.Cancelled)
        // A call that connected and then failed still has a length; the line doesn't show it.
        val failed = record("c-2", duration = 30.seconds, outcome = VoiceCallRecord.Outcome.Failed)
        compose.setContent {
            StreamAITheme {
                Column {
                    VoiceCallStatus(cancelled)
                    VoiceCallStatus(failed)
                }
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Voice chat cancelled").assertExists()
        compose.onNodeWithText("Voice chat failed").assertExists()
        compose.onNodeWithText("00:30", substring = true).assertDoesNotExist()
    }

    @Test
    fun `the row has no click action`() {
        showStatus(record("c-1", duration = 4.minutes + 32.seconds))

        compose
            .onNodeWithText("Voice chat · 04:32")
            .assert(SemanticsMatcher.keyNotDefined(SemanticsActions.OnClick))
    }

    @Test
    fun `the row sits after its message and later messages go below`() {
        val messages = MutableStateFlow(listOf(user("u-1"), user("u-2")))
        val rows = MutableStateFlow(listOf(VoiceCallRow(record("c-1"), anchorId = "u-1")))
        showList(messages, rows)

        val first = compose.onNodeWithTag("u-1").getUnclippedBoundsInRoot()
        val row = compose.onNodeWithText(Ended).getUnclippedBoundsInRoot()
        val second = compose.onNodeWithTag("u-2").getUnclippedBoundsInRoot()
        assertTrue(row.top >= first.bottom, "row $row, its message $first")
        assertTrue(second.top >= row.bottom, "next message $second, row $row")

        messages.value = messages.value + user("u-3")
        compose.waitForIdle()

        val third = compose.onNodeWithTag("u-3").getUnclippedBoundsInRoot()
        val rowAfter = compose.onNodeWithText(Ended).getUnclippedBoundsInRoot()
        assertTrue(third.top >= rowAfter.bottom, "later message $third, row $rowAfter")
    }

    @Test
    fun `a row whose message isn't loaded is hidden`() {
        val messages = MutableStateFlow(listOf(user("u-1"), user("u-2")))
        val rows = MutableStateFlow(listOf(VoiceCallRow(record("c-1"), anchorId = "older")))
        showList(messages, rows)

        compose.onNodeWithTag("u-2").assertExists()
        compose.onNodeWithText(Ended).assertDoesNotExist()
    }

    @Test
    fun `a row made before any message shows above the messages`() {
        val messages = MutableStateFlow(listOf(user("u-1"), user("u-2")))
        val rows =
            MutableStateFlow(
                listOf(VoiceCallRow(record("c-1"), anchorId = VOICE_CALL_ANCHOR_START))
            )
        showList(messages, rows)

        val row = compose.onNodeWithText(Ended).getUnclippedBoundsInRoot()
        val first = compose.onNodeWithTag("u-1").getUnclippedBoundsInRoot()
        assertTrue(first.top >= row.bottom, "first message $first, row $row")
    }

    @Test
    fun `the thinking indicator keeps its gap under a lone row`() {
        // No pulse, so the list settles.
        Settings.Global.putFloat(
            RuntimeEnvironment.getApplication().contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            0f,
        )
        val messages = MutableStateFlow(emptyList<AIMessage>())
        val rows =
            MutableStateFlow(
                listOf(VoiceCallRow(record("c-1"), anchorId = VOICE_CALL_ANCHOR_START))
            )
        showList(messages, rows, ThinkingStatus.Thinking(label = Checking))

        val row = compose.onNodeWithText(Ended).getUnclippedBoundsInRoot()
        val thinking = compose.onNodeWithContentDescription(Checking).getUnclippedBoundsInRoot()
        assertTrue(thinking.top - row.bottom >= 16.dp, "thinking $thinking, row $row")
    }

    @Test
    fun `with no messages the row shows in place of the empty conversation`() {
        val messages = MutableStateFlow(emptyList<AIMessage>())
        val rows = MutableStateFlow(listOf(VoiceCallRow(record("c-1"), anchorId = null)))
        showList(messages, rows)

        compose.onNodeWithText(Ended).assertExists()
        compose.onNodeWithTag(EmptyTag).assertDoesNotExist()
    }

    @Test
    fun `in an empty conversation with suggestions the row shows in place of the cards`() {
        val rows = MutableStateFlow(listOf(VoiceCallRow(record("c-1"), anchorId = null)))
        showScreen(rows)

        compose.onNodeWithText(Ended).assertExists()
        compose.onNodeWithText(Prompt).assertDoesNotExist()
    }

    @Test
    fun `in an empty conversation with suggestions and no row the cards show`() {
        showScreen(MutableStateFlow(emptyList()))

        compose.onNodeWithText(Prompt).assertExists()
    }

    private fun showScreen(rows: MutableStateFlow<List<VoiceCallRow>>) {
        val state = listState(MutableStateFlow(emptyList()), rows, ThinkingStatus.Idle)
        compose.setContent {
            StreamAITheme {
                AgentSessionScreen(
                    state = state,
                    suggestions = listOf(Suggestion(title = Prompt)),
                    componentFactory = Parts,
                )
            }
        }
        compose.waitForIdle()
    }

    private fun showStatus(record: VoiceCallRecord) {
        compose.setContent { StreamAITheme { VoiceCallStatus(record) } }
        compose.waitForIdle()
    }

    private fun showList(
        messages: MutableStateFlow<List<AIMessage>>,
        rows: MutableStateFlow<List<VoiceCallRow>>,
        status: ThinkingStatus = ThinkingStatus.Idle,
    ) {
        val state = listState(messages, rows, status)
        compose.setContent {
            StreamAITheme {
                Box(Modifier.fillMaxWidth().height(600.dp)) {
                    MessageList(state = state, componentFactory = Parts)
                }
            }
        }
        compose.waitForIdle()
    }

    private fun listState(
        messages: MutableStateFlow<List<AIMessage>>,
        rows: MutableStateFlow<List<VoiceCallRow>>,
        status: ThinkingStatus,
    ): AgentSessionState =
        AgentSessionState(
            connection = MutableStateFlow<SessionConnectionState>(SessionConnectionState.Ready),
            messages = messages,
            status = MutableStateFlow(status),
            hasMessages = MutableStateFlow(messages.value.isNotEmpty()),
            hasOlderMessages = MutableStateFlow(false),
            isOffline = MutableStateFlow(false),
            activeToolCalls = MutableStateFlow(emptyList()),
            session = MutableStateFlow(null),
            sendAction = { _, _, _ -> },
            interruptAction = {},
            retryAction = {},
            clearErrorAction = {},
            loadOlderAction = {},
            decideToolAction = { _, _ -> },
            connectToolAction = { _, _ -> },
            declineToolAuthAction = {},
            closeAction = {},
            voiceCallRows = rows,
        )

    /** Messages of a known height, easy to find, and nothing under the conversation. */
    private object Parts : AgentSessionComponentFactory {
        @Composable
        override fun UserMessage(params: UserMessageParams) {
            Box(Modifier.fillMaxWidth().height(48.dp).testTag(params.message.id))
        }

        @Composable
        override fun EmptyContent(params: EmptyContentParams) {
            Box(Modifier.fillMaxWidth().height(48.dp).testTag(EmptyTag))
        }

        @Composable override fun Footer(params: FooterParams) = Unit
    }

    private fun record(
        id: String,
        duration: Duration? = 4.minutes + 32.seconds,
        outcome: VoiceCallRecord.Outcome = VoiceCallRecord.Outcome.Ended,
    ): VoiceCallRecord =
        VoiceCallRecord(
            id = id,
            endedAt = Instant.fromEpochSeconds(1_800_000_000L),
            duration = duration,
            outcome = outcome,
        )

    private fun user(id: String) = AIMessage(id = id, role = MessageRole.User, text = id)

    private companion object {
        const val Ended = "Voice chat · 04:32"
        const val EmptyTag = "empty"
        const val Checking = "Checking the calendar"
        const val Prompt = "Plan a weekend in Ohrid"
    }
}
