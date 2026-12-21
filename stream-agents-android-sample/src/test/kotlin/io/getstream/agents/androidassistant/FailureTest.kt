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

class FailureTest {
    @Test
    fun `a session that stopped can be tried again`() {
        assertEquals(
            Failure("The socket closed.", Failure.Remedy.TryAgain),
            failureOf(setting = null, stopped = "The socket closed.", isIncognito = false),
        )
    }

    @Test
    fun `a setting the backend refused is only put away`() {
        assertEquals(
            Failure("The backend would not change the reply format.", Failure.Remedy.Dismiss),
            failureOf(
                setting = "The backend would not change the reply format.",
                stopped = null,
                isIncognito = false,
            ),
        )
    }

    @Test
    fun `a refused setting shows before a stopped session`() {
        assertEquals(
            Failure("The backend would not change the reply format.", Failure.Remedy.Dismiss),
            failureOf(
                setting = "The backend would not change the reply format.",
                stopped = "The socket closed.",
                isIncognito = false,
            ),
        )
    }

    @Test
    fun `an incognito session that stopped offers a new chat`() {
        assertEquals(
            Failure("The socket closed.", Failure.Remedy.NewChat),
            failureOf(setting = null, stopped = "The socket closed.", isIncognito = true),
        )
    }

    @Test
    fun `nothing wrong shows nothing`() {
        assertNull(failureOf(setting = null, stopped = null, isIncognito = false))
    }
}
