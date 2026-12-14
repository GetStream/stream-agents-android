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

package io.getstream.agents.android.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ToolArgumentsTest {

    @Test
    fun `shows what a call sends as indented JSON, from a step's map or the JSON the model wrote`() {
        val indented = "{\n  \"city\": \"Amsterdam\",\n  \"days\": 3\n}"
        assertEquals(indented, toolArgumentsText("""{"city":"Amsterdam","days":3}"""))
        // Stream Chat reads every number as a Double; a whole one is shown whole, keys in order.
        val read = toolArgumentsJson(linkedMapOf("city" to "Amsterdam", "days" to 3.0))
        assertEquals("""{"city":"Amsterdam","days":3}""", read)
        assertEquals(indented, toolArgumentsText(read))
        assertEquals("[\n  1,\n  2\n]", toolArgumentsText(toolArgumentsJson(listOf(1, 2))))
    }

    @Test
    fun `shows nothing for a call with no arguments, and text that is not JSON as it is`() {
        for (none in listOf(null, "", "  ", "{}", "[]", "null")) {
            assertNull(toolArgumentsText(none), "$none")
        }
        assertNull(toolArgumentsJson(null))
        assertNull(toolArgumentsJson(""))
        assertNull(toolArgumentsJson(5.0))
        assertEquals("rm -rf /tmp/cache", toolArgumentsText("rm -rf /tmp/cache"))
    }

    @Test
    fun `folds away arguments over 280 characters or 6 lines`() {
        assertFalse(isLongToolArguments("x".repeat(280)))
        assertTrue(isLongToolArguments("x".repeat(281)))
        assertFalse(isLongToolArguments("a\nb\nc\nd\ne\nf"))
        assertTrue(isLongToolArguments("a\nb\nc\nd\ne\nf\ng"))
    }
}
