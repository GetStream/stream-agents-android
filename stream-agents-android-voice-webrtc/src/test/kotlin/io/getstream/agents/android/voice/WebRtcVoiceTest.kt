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

package io.getstream.agents.android.voice

import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.StreamAgents
import io.getstream.agents.android.core.User
import io.getstream.agents.android.voice.internal.VoiceTransports
import io.getstream.agents.android.voice.internal.sfu.FakeSfu
import io.getstream.agents.android.voice.internal.sfu.NoNetworkSignal
import io.getstream.agents.android.voice.internal.sfu.SfuCall
import io.getstream.agents.android.voice.internal.sfu.SfuDependencies
import io.getstream.agents.android.voice.internal.sfu.WebRtcTransport
import io.getstream.agents.android.voice.internal.sfu.coordinator.CoreCoordinatorLink
import io.getstream.agents.android.voice.internal.sfu.rtc.ScriptedPeerFactory
import io.getstream.agents.android.voice.transport.VoiceCall
import io.getstream.agents.android.voice.transport.VoiceCallRequest
import io.getstream.agents.android.voice.transport.VoiceTransport
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking

private const val VOICE_SESSION =
    """{"id":"s1","call_id":"s1","call_type":"agent","user_id":"john","agent_id":"a1","state":"live","modality":"voice","created_at":"2026-09-24T04:03:19Z","text":false}"""

/** Whole voice sessions over WebRTC, on a faked device, SFU and peer connections. */
class WebRtcVoiceTest {
    private val router = TestRouter().apply { answer = { Reply(200, VOICE_SESSION) } }
    private val agents = StreamAgents(url = router.url, customerId = "acme", apiKey = "key")

    @AfterTest
    fun stop() {
        agents.close()
        router.close()
    }

    @Test
    fun `WebRTC is the transport this artifact brings`() {
        assertIs<WebRtcTransport>(VoiceTransports.installed())
    }

    @Test
    fun `two WebRTC calls may share the microphone`() = runBlocking {
        agents.setUser(User("john"), "token")
        val chat = agents.sessions.resume("s1")
        val one = WebRtcDevice()
        val two = WebRtcDevice()
        val first = one.voice(chat)
        val second = two.voice(chat)
        try {
            first.join()
            second.join()
            assertNull(first.failure.value)
            assertNull(second.failure.value)
            assertTrue(one.running && two.running)
        } finally {
            first.leave()
            second.leave()
        }
        assertFalse(one.running || two.running)
        chat.close()
    }
}

/** A device whose WebRTC calls join an SFU of its own. */
private class WebRtcDevice : TestVoiceDevice(WebRtcTransport()) {
    private val sfu = FakeSfu()

    override val transport =
        object : VoiceTransport by WebRtcTransport() {
            override fun call(request: VoiceCallRequest): VoiceCall =
                SfuCall(
                    request.scope,
                    SfuDependencies(
                        http = request.http,
                        join = sfu.coordinator,
                        link = CoreCoordinatorLink(request.connectionId),
                        peers = ScriptedPeerFactory(),
                        clientHeaderLong = request.clientHeader,
                        clientHeaderShort = request.shortClientHeader,
                        network = NoNetworkSignal,
                    ),
                )
        }

    override fun stopService() {
        sfu.close()
        super.stopService()
    }
}
