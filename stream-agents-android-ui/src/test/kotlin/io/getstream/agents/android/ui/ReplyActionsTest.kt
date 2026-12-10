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

class ReplyActionsTest {

    @Test
    fun tappingTheSelectedThumbClearsTheRatingAndTheOtherSwitchesIt() {
        assertEquals(MessageRating.Positive, toggledRating(null, MessageRating.Positive))
        assertNull(toggledRating(MessageRating.Positive, MessageRating.Positive))
        assertEquals(
            MessageRating.Negative,
            toggledRating(MessageRating.Positive, MessageRating.Negative),
        )
        assertNull(toggledRating(MessageRating.Negative, MessageRating.Negative))
    }

    @Test
    fun copiedTextIsTheMessageTextOrItsTextPartsJoined() {
        val withText =
            AIMessage(
                id = "1",
                role = MessageRole.Assistant,
                text = "Answer",
                parts = listOf(MessagePart.Text("ignored")),
            )
        assertEquals("Answer", replyText(withText))

        val partsOnly =
            AIMessage(
                id = "2",
                role = MessageRole.Assistant,
                parts = listOf(MessagePart.Text("First"), MessagePart.Text("Second")),
            )
        assertEquals("First\nSecond", replyText(partsOnly))
    }
}
