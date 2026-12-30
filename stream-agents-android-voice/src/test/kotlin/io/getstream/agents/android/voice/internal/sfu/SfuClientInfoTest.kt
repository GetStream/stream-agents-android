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

package io.getstream.agents.android.voice.internal.sfu

import io.getstream.agents.android.core.AGENTS_SDK_VERSION
import io.getstream.agents.android.core.InternalAgentsApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SfuClientInfoTest {
    @Test
    fun `the short header names the product and release`() {
        assertEquals("stream-agents-android-v$AGENTS_SDK_VERSION", SfuClientInfo.twirpHeader())
        assertTrue(
            Regex("""stream-agents-android-v\d+\.\d+\.\d+.*""").matches(SfuClientInfo.twirpHeader())
        )
    }

    @Test
    fun `the long header adds the device in Stream's fields`() {
        assertEquals(
            "stream-agents-android-v$AGENTS_SDK_VERSION|os=Android 14|api_version=34|device_model=Google Pixel 7",
            SfuClientInfo.longHeader(
                os = "Android 14",
                apiLevel = 34,
                deviceModel = "Google Pixel 7",
            ),
        )
    }

    @Test
    fun `a field keeps printable ASCII and no separator`() {
        val header =
            SfuClientInfo.longHeader(os = "Android 14", apiLevel = 34, deviceModel = "Ünï|x\n")

        assertTrue(header.endsWith("|device_model=_n__x_"), header)
        assertTrue(header.all { it in ' '..'~' })
    }

    @Test
    fun `an empty field is unknown`() {
        assertTrue(
            SfuClientInfo.longHeader(os = " ", apiLevel = 0, deviceModel = "")
                .endsWith("|os=unknown|api_version=0|device_model=unknown")
        )
    }

    @Test
    fun `the device's own header is well formed on any device`() {
        val header = SfuClientInfo.longHeader()

        assertTrue(header.startsWith(SfuClientInfo.twirpHeader() + "|os="), header)
        assertTrue("|api_version=" in header && "|device_model=" in header, header)
        assertEquals(4, header.split('|').size)
    }
}
