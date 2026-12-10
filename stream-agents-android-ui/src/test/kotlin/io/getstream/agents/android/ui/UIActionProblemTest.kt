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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UIActionProblemTest {

    private val action =
        AIUIAction("m1", AIUIFormat.OpenUI, "submit", "Send", mapOf("form" to "trip")).json

    @Test
    fun anActionTheRouterTakesHasNoProblem() {
        assertNull(uiActionProblem(action))
    }

    @Test
    fun anActionNamesItsReplyItsFormatAndWhatHappened() {
        assertEquals(
            "an action names the reply it came from",
            uiActionProblem(action + ("message_id" to "")),
        )
        assertEquals("an action names the format of its UI", uiActionProblem(action - "format"))
        assertEquals("an action names what happened", uiActionProblem(action + ("name" to null)))
    }

    @Test
    fun anActionTakesAtMost8KbAsJson() {
        val large = action + ("payload" to mapOf("notes" to "x".repeat(UI_ACTION_MAX_BYTES)))
        assertTrue(
            uiActionProblem(large)!!.startsWith("an action takes at most 8192 bytes as JSON")
        )
    }
}
