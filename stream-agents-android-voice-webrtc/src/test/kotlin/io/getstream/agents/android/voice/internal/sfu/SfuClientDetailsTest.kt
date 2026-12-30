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
import io.getstream.agents.android.voice.internal.sfu.proto.models.ClientDetails
import io.getstream.agents.android.voice.internal.sfu.proto.models.SdkType
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals

class SfuClientDetailsTest {
    @Test
    fun `client details name no SDK type and carry the release`() {
        val details = SfuClientDetails.clientDetails()
        val (major, minor, patch) = SfuClientDetails.versionParts(AGENTS_SDK_VERSION)

        assertEquals(SdkType.SDK_TYPE_UNSPECIFIED, details.sdk?.type)
        assertEquals(major, details.sdk?.major)
        assertEquals(minor, details.sdk?.minor)
        assertEquals(patch, details.sdk?.patch)
        assertEquals("Android", details.os?.name)
        assertEquals(pinnedWebRtc(), details.webrtc_version)
        assertEquals(
            "157.1.0",
            SfuClientDetails.clientDetails(webrtcVersion = "157.1.0").webrtc_version,
        )
        // What goes on the wire reads back the same.
        assertEquals(details, ClientDetails.ADAPTER.decode(ClientDetails.ADAPTER.encode(details)))
    }

    @Test
    fun `a release splits into its three numbers`() {
        assertEquals(Triple("0", "9", "3"), SfuClientDetails.versionParts("0.9.3"))
        assertEquals(Triple("1", "2", "4"), SfuClientDetails.versionParts("1.2.4-SNAPSHOT"))
        assertEquals(Triple("2", "0", "0"), SfuClientDetails.versionParts("2"))
        assertEquals(Triple("0", "0", "0"), SfuClientDetails.versionParts("unspecified"))
    }

    /** The WebRTC release the version catalogue pins, which is the library the module ships. */
    private fun pinnedWebRtc(): String {
        val catalogue =
            generateSequence(File("").absoluteFile) { it.parentFile }
                .map { File(it, "gradle/libs.versions.toml") }
                .first { it.isFile }
        return Regex("""^stream-webrtc-audioonly = "([^"]+)"$""", RegexOption.MULTILINE)
            .find(catalogue.readText())!!
            .groupValues[1]
    }
}
