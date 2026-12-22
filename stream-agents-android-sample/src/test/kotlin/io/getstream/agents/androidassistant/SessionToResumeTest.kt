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

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SessionToResumeTest {
    @Test
    fun `a listed conversation is resumed by its id`() {
        assertEquals("listed", sessionToResume("listed", created = null, isIncognito = false))
    }

    @Test
    fun `a new conversation started again resumes the session it created`() {
        assertEquals("made", sessionToResume(listed = null, created = "made", isIncognito = false))
    }

    @Test
    fun `a new conversation not yet created and an incognito one are created`() {
        assertNull(sessionToResume(listed = null, created = null, isIncognito = false))
        assertNull(sessionToResume(listed = null, created = "made", isIncognito = true))
    }
}
