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

package io.getstream.agents.android.voice.internal.sfu.twirp

import io.getstream.agents.android.voice.internal.sfu.proto.models.Error as SfuError
import io.getstream.agents.android.voice.internal.sfu.proto.models.ErrorCode
import io.getstream.agents.android.voice.internal.sfu.proto.models.ICETrickle
import io.getstream.agents.android.voice.internal.sfu.proto.models.PeerType
import io.getstream.agents.android.voice.internal.sfu.proto.models.TrackInfo
import io.getstream.agents.android.voice.internal.sfu.proto.models.TrackType
import io.getstream.agents.android.voice.internal.sfu.proto.signal.ICERestartRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.ICERestartResponse
import io.getstream.agents.android.voice.internal.sfu.proto.signal.ICETrickleResponse
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SendAnswerRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SendAnswerResponse
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SetPublisherRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SetPublisherResponse
import io.getstream.agents.android.voice.internal.sfu.proto.signal.TrackMuteState
import io.getstream.agents.android.voice.internal.sfu.proto.signal.UpdateMuteStatesRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.UpdateMuteStatesResponse
import io.getstream.agents.android.voice.until
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient

class TwirpSignalClientTest {
    private val sfu = FakeSignalServer()

    // Short enough that a stalled answer fails fast; OkHttp never repeats a read that timed out.
    private val http =
        OkHttpClient.Builder()
            .readTimeout(300, TimeUnit.MILLISECONDS)
            .retryOnConnectionFailure(false)
            .build()

    // The waits between attempts are the client's own setting, kept short so the tests are quick.
    private val retry = TwirpRetry(maxAttempts = 3, stepMs = 10, capMs = 20)

    private fun client(baseUrl: String = sfu.url, token: () -> String = { TOKEN }) =
        TwirpSignalClient(http, baseUrl, token, CLIENT, retry)

    private val publish =
        SetPublisherRequest(
            sdp = "v=0 offer",
            session_id = "session-1",
            tracks =
                listOf(
                    TrackInfo(
                        track_id = "track-a",
                        track_type = TrackType.TRACK_TYPE_AUDIO,
                        mid = "0",
                    )
                ),
        )

    @AfterTest
    fun close() {
        sfu.close()
    }

    @Test
    fun `each call posts its protobuf to its Twirp route with the raw token and the short client header`() =
        runBlocking {
            sfu.answer(
                Answer.Proto(SetPublisherResponse(sdp = "v=0 answer", session_id = "session-1")),
                Answer.Proto(SendAnswerResponse()),
                Answer.Proto(ICETrickleResponse()),
                Answer.Proto(UpdateMuteStatesResponse()),
                Answer.Proto(ICERestartResponse()),
            )
            val client = client()
            val answer =
                SendAnswerRequest(
                    peer_type = PeerType.PEER_TYPE_SUBSCRIBER,
                    sdp = "v=0 sub",
                    session_id = "session-1",
                    negotiation_id = 4,
                )
            val trickle =
                ICETrickle(
                    peer_type = PeerType.PEER_TYPE_SUBSCRIBER,
                    ice_candidate = """{"candidate":"c"}""",
                    session_id = "session-1",
                )
            val mute =
                UpdateMuteStatesRequest(
                    session_id = "session-1",
                    mute_states = listOf(TrackMuteState(TrackType.TRACK_TYPE_AUDIO, muted = true)),
                )
            val restart =
                ICERestartRequest(
                    session_id = "session-1",
                    peer_type = PeerType.PEER_TYPE_SUBSCRIBER,
                )

            assertEquals("v=0 answer", client.setPublisher(publish).sdp)
            client.sendAnswer(answer)
            client.iceTrickle(trickle)
            client.updateMuteStates(mute)
            client.iceRestart(restart)

            assertEquals(
                listOf("SetPublisher", "SendAnswer", "IceTrickle", "UpdateMuteStates", "IceRestart")
                    .map { "/twirp/stream.video.sfu.signal.SignalServer/$it" },
                sfu.received.map { it.path },
            )
            for (call in sfu.received) {
                assertEquals(TOKEN, call.header("Authorization"), call.rpc)
                assertEquals(CLIENT, call.header("X-Stream-Client"), call.rpc)
                assertEquals("application/protobuf", call.header("Content-Type"), call.rpc)
            }
            assertEquals(publish, SetPublisherRequest.ADAPTER.decode(sfu.received[0].body))
            assertEquals(answer, SendAnswerRequest.ADAPTER.decode(sfu.received[1].body))
            assertEquals(trickle, ICETrickle.ADAPTER.decode(sfu.received[2].body))
            assertEquals(mute, UpdateMuteStatesRequest.ADAPTER.decode(sfu.received[3].body))
            assertEquals(restart, ICERestartRequest.ADAPTER.decode(sfu.received[4].body))
        }

    @Test
    fun `an SFU URL that already ends in twirp is not given a second one`() = runBlocking {
        sfu.answer(Answer.Proto(SetPublisherResponse()))

        client(baseUrl = "${sfu.url}/twirp").setPublisher(publish)

        assertEquals(
            "/twirp/stream.video.sfu.signal.SignalServer/SetPublisher",
            sfu.received.single().path,
        )
    }

    @Test
    fun `an error the SFU says to retry is tried again, with the token read anew`() = runBlocking {
        sfu.answer(
            Answer.Proto(
                SetPublisherResponse(error = retryable(ErrorCode.ERROR_CODE_INTERNAL_SERVER_ERROR))
            ),
            Answer.Proto(
                SetPublisherResponse(error = retryable(ErrorCode.ERROR_CODE_INTERNAL_SERVER_ERROR))
            ),
            Answer.Proto(SetPublisherResponse(sdp = "v=0 answer")),
        )
        val reads = AtomicInteger()

        val answered = client(token = { "token-${reads.incrementAndGet()}" }).setPublisher(publish)

        assertEquals("v=0 answer", answered.sdp)
        assertEquals(
            listOf("token-1", "token-2", "token-3"),
            sfu.received.map { it.header("Authorization") },
        )
    }

    @Test
    fun `an error the SFU says to retry is thrown after three attempts`() = runBlocking {
        repeat(4) {
            sfu.answer(
                Answer.Proto(
                    SetPublisherResponse(
                        error = retryable(ErrorCode.ERROR_CODE_INTERNAL_SERVER_ERROR)
                    )
                )
            )
        }

        val failure = assertFailsWith<SfuSignalException> { client().setPublisher(publish) }

        assertEquals(3, sfu.received.size)
        assertEquals("SetPublisher", failure.rpc)
        assertEquals(200, failure.httpStatus)
        assertEquals(ErrorCode.ERROR_CODE_INTERNAL_SERVER_ERROR, failure.error?.code)
        assertFalse(failure.isSessionFatal)
    }

    @Test
    fun `an error that ends the session is thrown at once, even when the SFU says to retry`() =
        runBlocking {
            for (code in FATAL) {
                sfu.answer(Answer.Proto(SetPublisherResponse(error = retryable(code))))
            }
            val client = client()

            for (code in FATAL) {
                val failure = assertFailsWith<SfuSignalException> { client.setPublisher(publish) }
                assertEquals(code, failure.error?.code)
                assertTrue(failure.isSessionFatal, code.name)
            }
            assertEquals(FATAL.size, sfu.received.size)
        }

    @Test
    fun `an error the SFU does not say to retry is thrown at once`() = runBlocking {
        sfu.answer(
            Answer.Proto(
                SendAnswerResponse(
                    error =
                        SfuError(
                            ErrorCode.ERROR_CODE_REQUEST_VALIDATION_FAILED,
                            "bad",
                            should_retry = false,
                        )
                )
            ),
            Answer.Proto(SendAnswerResponse()),
        )

        val failure =
            assertFailsWith<SfuSignalException> {
                client().sendAnswer(SendAnswerRequest(sdp = "x"))
            }

        assertEquals(1, sfu.received.size)
        assertEquals(ErrorCode.ERROR_CODE_REQUEST_VALIDATION_FAILED, failure.error?.code)
    }

    @Test
    fun `a connection that fails before an answer is tried again`() = runBlocking {
        sfu.answer(Answer.Stall, Answer.Proto(ICETrickleResponse()))

        client().iceTrickle(ICETrickle(ice_candidate = "{}"))

        assertEquals(2, sfu.received.size)
    }

    @Test
    fun `a connection that fails every time is thrown as a transport failure after three attempts`() =
        runBlocking {
            sfu.answer(Answer.Stall, Answer.Stall, Answer.Stall, Answer.Proto(ICETrickleResponse()))

            val failure =
                assertFailsWith<SfuSignalException> {
                    client().iceTrickle(ICETrickle(ice_candidate = "{}"))
                }

            assertEquals(3, sfu.received.size)
            assertNull(failure.httpStatus)
            assertNull(failure.error)
            assertIs<IOException>(failure.cause)
        }

    @Test
    fun `a 5xx is tried again and a 4xx is not`() = runBlocking {
        sfu.answer(Answer.Status(503, "unavailable"), Answer.Proto(UpdateMuteStatesResponse()))
        client().updateMuteStates(UpdateMuteStatesRequest(session_id = "s"))
        assertEquals(2, sfu.received.size)

        sfu.answer(Answer.Status(401, "unauthenticated"), Answer.Proto(UpdateMuteStatesResponse()))
        val failure =
            assertFailsWith<SfuSignalException> {
                client().updateMuteStates(UpdateMuteStatesRequest(session_id = "s"))
            }
        assertEquals(3, sfu.received.size)
        assertEquals(401, failure.httpStatus)
        assertNull(failure.error)
    }

    @Test
    fun `an answer that is not the message is thrown at once`() = runBlocking {
        // A field 1 that says it is 100 bytes long, with none of them there.
        sfu.answer(Answer.Raw(byteArrayOf(0x0A, 0x64)), Answer.Proto(ICERestartResponse()))

        val failure =
            assertFailsWith<SfuSignalException> {
                client().iceRestart(ICERestartRequest(session_id = "s"))
            }

        assertEquals(1, sfu.received.size)
        assertEquals(200, failure.httpStatus)
        assertNull(failure.error)
        assertIs<IOException>(failure.cause)
    }

    @Test
    fun `a failure never names the token or the host`() = runBlocking {
        sfu.answer(Answer.Status(400, "malformed"))
        val status = assertFailsWith<SfuSignalException> { client().setPublisher(publish) }
        sfu.answer(Answer.Stall, Answer.Stall, Answer.Stall)
        val lost = assertFailsWith<SfuSignalException> { client().setPublisher(publish) }

        for (failure in listOf(status, lost)) {
            val message = failure.message.orEmpty()
            assertFalse(TOKEN in message, message)
            assertFalse("127.0.0.1" in message, message)
            assertTrue(message.startsWith("SetPublisher:"), message)
        }
    }

    @Test
    fun `cancelling the caller cancels the call and tries nothing more`() = runBlocking {
        sfu.answer(Answer.Stall, Answer.Proto(SetPublisherResponse()))
        val slow =
            TwirpSignalClient(
                OkHttpClient.Builder().retryOnConnectionFailure(false).build(),
                sfu.url,
                { TOKEN },
                CLIENT,
                retry,
            )

        val call = async(start = CoroutineStart.UNDISPATCHED) { slow.setPublisher(publish) }
        until { sfu.received.size == 1 }
        call.cancel()
        call.join()

        assertTrue(call.isCancelled)
        assertEquals(1, sfu.received.size)
    }

    @Test
    fun `the wait between attempts grows by a step and stops at the cap`() {
        val default = TwirpRetry()

        assertEquals(listOf(250L, 500L, 750L, 2_000L), listOf(1, 2, 3, 8).map(default::waitMs))
        assertEquals(3, default.maxAttempts)
    }

    private fun retryable(code: ErrorCode) = SfuError(code, "scripted", should_retry = true)

    private companion object {
        const val TOKEN = "sfu-token-secret"
        const val CLIENT = "stream-agents-android-v0.0.0"
        val FATAL =
            listOf(
                ErrorCode.ERROR_CODE_PARTICIPANT_NOT_FOUND,
                ErrorCode.ERROR_CODE_PARTICIPANT_SIGNAL_LOST,
                ErrorCode.ERROR_CODE_PARTICIPANT_MEDIA_TRANSPORT_FAILURE,
                ErrorCode.ERROR_CODE_PARTICIPANT_RECONNECT_FAILED,
                ErrorCode.ERROR_CODE_CALL_NOT_FOUND,
            )
    }
}
