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

package io.getstream.agents.android.voice.internal

import io.getstream.agents.android.core.AgentsException
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.FakeTransport
import io.getstream.agents.android.voice.OtherTransport
import io.getstream.agents.android.voice.transport.VoiceTransport
import java.net.URL
import java.nio.file.Files
import java.util.Collections
import java.util.Enumeration
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertSame
import kotlin.test.assertTrue

class VoiceTransportsTest {
    @Test
    fun `no transport names both artifacts`() {
        val error =
            assertFailsWith<AgentsException.Configuration> { VoiceTransports.load(shipping()) }

        assertTrue(error.message.orEmpty().contains("needs a transport"), error.message)
        assertNamesArtifacts(error)
    }

    @Test
    fun `two transports are refused by both artifacts' names`() {
        val both = shipping(FakeTransport::class.java, OtherTransport::class.java)

        val error = assertFailsWith<AgentsException.Configuration> { VoiceTransports.load(both) }

        assertTrue(error.message.orEmpty().contains("the app has 2"), error.message)
        assertNamesArtifacts(error)
    }

    @Test
    fun `the one transport is used`() {
        assertIs<OtherTransport>(VoiceTransports.load(shipping(OtherTransport::class.java)))
    }

    @Test
    fun `the app's transport is found once and kept`() {
        val found = VoiceTransports.installed()

        assertIs<FakeTransport>(found)
        assertSame(found, VoiceTransports.installed())
    }

    private fun assertNamesArtifacts(error: AgentsException.Configuration) {
        for (artifact in listOf("webrtc", "piccolo")) {
            assertTrue(
                "io.getstream:stream-agents-android-voice-$artifact" in error.message.orEmpty(),
                error.message,
            )
        }
    }

    /** A class path with one artifact for each of [transports], each with its own services file. */
    private fun shipping(vararg transports: Class<out VoiceTransport>): ClassLoader {
        val name = "META-INF/services/${VoiceTransport::class.java.name}"
        val files =
            transports.map { transport ->
                val file = Files.createTempFile("services", null).toFile()
                file.deleteOnExit()
                file.writeText(transport.name)
                file.toURI().toURL()
            }
        return object : ClassLoader(VoiceTransport::class.java.classLoader) {
            override fun getResources(resource: String): Enumeration<URL> =
                if (resource == name) Collections.enumeration(files)
                else super.getResources(resource)
        }
    }
}
