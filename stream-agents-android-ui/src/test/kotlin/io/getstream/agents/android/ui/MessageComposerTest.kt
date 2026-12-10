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

class MessageComposerTest {

    @Test
    fun pickedPhotosAreDedupedAndCappedAtTheLimit() {
        assertEquals(
            listOf("a", "b", "c"),
            mergeAttachments(listOf("a"), listOf("a", "b", "c", "d"), max = 3),
        )
        assertEquals(listOf("a", "b"), mergeAttachments(listOf("a", "b"), listOf("b"), max = 3))
        assertEquals(
            listOf("a", "b", "c"),
            mergeAttachments(listOf("a", "b", "c"), listOf("d"), max = 3),
        )
        assertEquals(listOf("a"), mergeAttachments(emptyList(), listOf("a", "a"), max = 3))
    }
}
