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

import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.voice.internal.sfu.coordinator.LocationHint
import io.getstream.agents.android.voice.internal.sfu.coordinator.RestCoordinatorJoin
import io.getstream.agents.android.voice.internal.sfu.proto.event.JoinRequest
import io.getstream.agents.android.voice.internal.sfu.proto.event.SfuEvent
import io.getstream.agents.android.voice.internal.sfu.socket.SfuSocketSession
import java.util.UUID
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable

/**
 * Hello, SFU: joins a live call through Stream Video's coordinator and its SFU as this SDK, and
 * proves the SFU takes our identity, `SDK_TYPE_UNSPECIFIED` and audio-only offers.
 *
 * Run only with `AGENTS_SFU_LIVE=1`, and with `STREAM_API_KEY`, `STREAM_USER_TOKEN` and
 * `SFU_LIVE_CALL=type:id` naming a call that already exists with somebody publishing audio on it,
 * such as an agent's voice session. It never creates a call, publishes nothing and plays nothing.
 * Nothing it prints holds a token.
 */
@EnabledIfEnvironmentVariable(named = "AGENTS_SFU_LIVE", matches = "1")
class HelloSfuLiveTest {
    @Test
    fun `the SFU accepts an audio-only join as stream-agents-android`() {
        val apiKey = env("STREAM_API_KEY")
        val userToken = env("STREAM_USER_TOKEN")
        val (callType, callId) =
            env("SFU_LIVE_CALL").split(':', limit = 2).also {
                require(it.size == 2 && it.all(String::isNotEmpty)) { "SFU_LIVE_CALL is type:id" }
            }
        val http = OkHttpClient()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            runBlocking {
                val credentials =
                    withTimeout(15.seconds) {
                        RestCoordinatorJoin(
                                http = http,
                                apiKey = apiKey,
                                token = { userToken },
                                clientHeader = SfuClientInfo.longHeader(),
                                location = LocationHint(http),
                            )
                            .join(callType, callId, create = false, connectionId = null)
                    }
                val socket =
                    SfuSocketSession(
                        wsEndpoint = credentials.wsEndpoint,
                        clientHeader = SfuClientInfo.longHeader(),
                        http = http,
                        scope = scope,
                    )
                val sessionId = UUID.randomUUID().toString()
                try {
                    val joined =
                        withTimeout(5.seconds) {
                            socket.connect(
                                JoinRequest(
                                    token = credentials.token,
                                    session_id = sessionId,
                                    unified_session_id = UUID.randomUUID().toString(),
                                    subscriber_sdp = SUBSCRIBER_OFFER,
                                    publisher_sdp = PUBLISHER_OFFER,
                                    client_details = SfuClientDetails.clientDetails(),
                                )
                            )
                        }
                    assertTrue(
                        joined.isSuccess,
                        "no JoinResponse: ${joined.exceptionOrNull()?.javaClass?.simpleName}",
                    )
                    assertNotNull(
                        joined.getOrNull()?.call_state,
                        "the JoinResponse has no call state",
                    )

                    val next: SfuEvent? =
                        withTimeoutOrNull(10.seconds) {
                            socket.events.first {
                                it.participant_joined != null || it.subscriber_offer != null
                            }
                        }
                    assertNotNull(next, "neither ParticipantJoined nor SubscriberOffer within 10 s")
                } finally {
                    withTimeoutOrNull(5.seconds) { socket.leave(sessionId, "hello-sfu done") }
                    socket.close()
                }
            }
        } finally {
            scope.cancel()
            http.dispatcher.executorService.shutdown()
            http.connectionPool.evictAll()
        }
    }

    private fun env(name: String): String =
        System.getenv(name)?.takeIf { it.isNotEmpty() } ?: error("$name is not set")

    private companion object {
        /** One audio m-line, Opus only, receive only: what a subscriber decodes. */
        val SUBSCRIBER_OFFER = offer(direction = "recvonly")

        /** One audio m-line, Opus only, send only: what a publisher sends. */
        val PUBLISHER_OFFER = offer(direction = "sendonly")

        fun offer(direction: String): String =
            listOf(
                    "v=0",
                    "o=- 4611731400430051336 2 IN IP4 127.0.0.1",
                    "s=-",
                    "t=0 0",
                    "a=group:BUNDLE 0",
                    "a=extmap-allow-mixed",
                    "a=msid-semantic: WMS",
                    "m=audio 9 UDP/TLS/RTP/SAVPF 111",
                    "c=IN IP4 0.0.0.0",
                    "a=rtcp:9 IN IP4 0.0.0.0",
                    "a=ice-ufrag:hElo",
                    "a=ice-pwd:helloSfuAudioOnlyPwd0123",
                    "a=ice-options:trickle renomination",
                    "a=fingerprint:sha-256 " +
                        "6B:8B:5D:EA:59:04:20:23:29:C8:87:1C:CC:87:32:BE:" +
                        "DD:8C:66:A5:8E:50:55:EA:8C:D3:B6:5C:09:5E:D6:BC",
                    "a=setup:actpass",
                    "a=mid:0",
                    "a=extmap:1 urn:ietf:params:rtp-hdrext:ssrc-audio-level",
                    "a=extmap:3 http://www.ietf.org/id/draft-holmer-rmcat-transport-wide-cc-extensions-01",
                    "a=$direction",
                    "a=rtcp-mux",
                    "a=rtpmap:111 opus/48000/2",
                    "a=rtcp-fb:111 transport-cc",
                    "a=fmtp:111 minptime=10;useinbandfec=1",
                )
                .joinToString(separator = "\r\n", postfix = "\r\n")
    }
}
