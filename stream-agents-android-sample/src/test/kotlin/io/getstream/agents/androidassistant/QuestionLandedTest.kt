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

package io.getstream.agents.androidassistant

import io.getstream.agents.android.ui.AIMessage
import io.getstream.agents.android.ui.MessageRole
import io.getstream.agents.android.ui.SessionConnectionState
import io.getstream.agents.android.ui.ThinkingStatus
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The question as the conversation shows it while it is on its way, under the SDK's own id. */
private val onItsWay =
    AIMessage(id = "__pending_user_message__", role = MessageRole.User, text = "Plan a weekend")

/** The same question once its channel has it. */
private val landed = AIMessage(id = "m1", role = MessageRole.User, text = "Plan a weekend")

private val reply = AIMessage(id = "m2", role = MessageRole.Assistant, text = "Lisbon it is.")

private val ready = SessionConnectionState.Ready

class QuestionLandedTest {
    @Test
    fun aQuestionOnItsWayIsWaitedFor() {
        assertTrue(onItsWay.isPending)
        assertNull(questionLanded(listOf(onItsWay), ThinkingStatus.Idle, ready))
        assertNull(questionLanded(listOf(onItsWay), ThinkingStatus.Thinking(), ready))
    }

    @Test
    fun aQuestionTheChannelHasUsesTheConversation() {
        assertEquals(true, questionLanded(listOf(landed), ThinkingStatus.Thinking(), ready))
        assertEquals(true, questionLanded(listOf(landed, reply), ThinkingStatus.Idle, ready))
    }

    @Test
    fun aQuestionThatCouldNotBeSentLeavesItUnused() {
        val error = ThinkingStatus.Error(message = "The backend is down.")
        assertEquals(false, questionLanded(listOf(onItsWay), error, ready))
        val failed = SessionConnectionState.Failed(message = "The backend is down.")
        assertEquals(false, questionLanded(listOf(onItsWay), ThinkingStatus.Idle, failed))
    }

    @Test
    fun nothingAskedLeavesItUnused() {
        assertEquals(false, questionLanded(emptyList(), ThinkingStatus.Idle, ready))
    }
}
