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

import com.squareup.wire.Message
import com.squareup.wire.ProtoAdapter
import io.getstream.agents.android.voice.internal.sfu.proto.models.Error as SfuError
import io.getstream.agents.android.voice.internal.sfu.proto.models.ICETrickle
import io.getstream.agents.android.voice.internal.sfu.proto.signal.ICERestartRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.ICERestartResponse
import io.getstream.agents.android.voice.internal.sfu.proto.signal.ICETrickleResponse
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SendAnswerRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SendAnswerResponse
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SetPublisherRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.SetPublisherResponse
import io.getstream.agents.android.voice.internal.sfu.proto.signal.UpdateMuteStatesRequest
import io.getstream.agents.android.voice.internal.sfu.proto.signal.UpdateMuteStatesResponse
import java.io.IOException
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * How often a signalling call is tried, and how long it waits in between: [stepMs] times the
 * attempts so far, never more than [capMs].
 */
internal data class TwirpRetry(
    val maxAttempts: Int = 3,
    val stepMs: Long = 250,
    val capMs: Long = 2_000,
) {
    /** The wait after the [attempt]th attempt failed (1 for the first). */
    fun waitMs(attempt: Int): Long = (stepMs * attempt).coerceAtMost(capMs)
}

/**
 * [SignalClient] over the SFU's Twirp API: protobuf bodies POSTed to
 * `/twirp/stream.video.sfu.signal.SignalServer/<Rpc>` on the SFU's host.
 *
 * [baseUrl] is the SFU URL the join returned. Only its scheme, host and port are used: the SFU
 * serves Twirp at the root, and the URL it hands out may already end in `/twirp`. The SFU token
 * goes as the raw `Authorization` header (no scheme), read from [token] for every attempt, so one
 * refreshed in between is used. [clientHeader] is the short `X-Stream-Client`.
 *
 * A call is tried again, up to [TwirpRetry.maxAttempts] in all, when the connection failed before
 * an answer, when the SFU answered with a 5xx, or when its answer's error says `should_retry` and
 * is not one that ends the session ([isSessionFatal]). Anything else is thrown at once. The last
 * failure is thrown as [SfuSignalException]; a cancellation is never caught.
 *
 * Nothing is logged here: the caller decides what a failure means.
 */
internal class TwirpSignalClient(
    private val http: OkHttpClient,
    baseUrl: String,
    private val token: () -> String,
    private val clientHeader: String,
    private val retry: TwirpRetry = TwirpRetry(),
) : SignalClient {

    private val host: HttpUrl = baseUrl.toHttpUrl()

    override suspend fun setPublisher(request: SetPublisherRequest): SetPublisherResponse =
        call("SetPublisher", request, SetPublisherResponse.ADAPTER) { it.error }

    override suspend fun sendAnswer(request: SendAnswerRequest): SendAnswerResponse =
        call("SendAnswer", request, SendAnswerResponse.ADAPTER) { it.error }

    override suspend fun iceTrickle(request: ICETrickle): ICETrickleResponse =
        call("IceTrickle", request, ICETrickleResponse.ADAPTER) { it.error }

    override suspend fun updateMuteStates(
        request: UpdateMuteStatesRequest
    ): UpdateMuteStatesResponse =
        call("UpdateMuteStates", request, UpdateMuteStatesResponse.ADAPTER) { it.error }

    override suspend fun iceRestart(request: ICERestartRequest): ICERestartResponse =
        call("IceRestart", request, ICERestartResponse.ADAPTER) { it.error }

    private suspend fun <R : Any> call(
        rpc: String,
        request: Message<*, *>,
        answer: ProtoAdapter<R>,
        errorOf: (R) -> SfuError?,
    ): R {
        val url =
            host.newBuilder().encodedPath("/twirp/$SERVICE/$rpc").query(null).fragment(null).build()
        val body = request.encode()
        var attempt = 0
        while (true) {
            attempt++
            val (failure, again) =
                try {
                    val answered = exchange(rpc, url, body, answer)
                    val error = errorOf(answered) ?: return answered
                    SfuSignalException(rpc, HTTP_OK, error) to
                        (error.should_retry && !error.isSessionFatal)
                } catch (e: SfuSignalException) {
                    e to (e.error == null && e.cause == null && e.httpStatus in 500..599)
                } catch (e: IOException) {
                    SfuSignalException(rpc, null, null, e) to true
                }
            if (!again || attempt >= retry.maxAttempts) throw failure
            delay(retry.waitMs(attempt))
        }
    }

    /**
     * One attempt: the answer, decoded, or [SfuSignalException] for a status or an unreadable body.
     */
    private suspend fun <R : Any> exchange(
        rpc: String,
        url: HttpUrl,
        body: ByteArray,
        answer: ProtoAdapter<R>,
    ): R {
        val request =
            Request.Builder()
                .url(url)
                .header("Authorization", token())
                .header("X-Stream-Client", clientHeader)
                .header("Accept", PROTOBUF)
                .post(body.toRequestBody(PROTOBUF.toMediaType()))
                .build()
        // The body is read off the caller's thread, which can be the main one.
        return withContext(Dispatchers.IO) {
            http.newCall(request).await().use { response ->
                if (!response.isSuccessful) throw SfuSignalException(rpc, response.code, null)
                // A read that fails here is the connection's, and is tried again as one.
                val bytes = response.body.bytes()
                try {
                    answer.decode(bytes)
                } catch (e: IOException) {
                    throw SfuSignalException(rpc, response.code, null, e)
                }
            }
        }
    }

    private companion object {
        const val SERVICE = "stream.video.sfu.signal.SignalServer"
        const val PROTOBUF = "application/protobuf"
        const val HTTP_OK = 200
    }
}

/** Runs the call, cancelling it with the coroutine that waits on it. */
private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(
        object : Callback {
            override fun onResponse(call: Call, response: Response) {
                continuation.resume(response) { _, value, _ -> value.close() }
            }

            override fun onFailure(call: Call, e: IOException) {
                continuation.resumeWithException(e)
            }
        }
    )
}
