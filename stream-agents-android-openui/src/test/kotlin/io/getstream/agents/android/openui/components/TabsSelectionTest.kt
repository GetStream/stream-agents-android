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

package io.getstream.agents.android.openui.components

import kotlin.test.Test
import kotlin.test.assertEquals

internal class TabsSelectionTest {
    @Test
    fun `the first tab shows while tabs stream in and once they are done`() {
        assertEquals("sat", activeTab(listOf("sat"), selection = null))
        assertEquals("sat", activeTab(listOf("sat", "sun"), selection = null))
        assertEquals("sat", activeTab(listOf("sat", "sun", "mon"), selection = null))
    }

    @Test
    fun `a picked tab stays as more tabs stream in`() {
        assertEquals("sun", activeTab(listOf("sat", "sun"), selection = "sun"))
        assertEquals("sun", activeTab(listOf("sat", "sun", "mon"), selection = "sun"))
    }

    @Test
    fun `a picked tab that is gone falls back to the first`() {
        assertEquals("sat", activeTab(listOf("sat", "sun"), selection = "mon"))
    }
}
