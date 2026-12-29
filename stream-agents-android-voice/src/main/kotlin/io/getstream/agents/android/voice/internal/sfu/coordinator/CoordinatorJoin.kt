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

package io.getstream.agents.android.voice.internal.sfu.coordinator

import java.io.IOException
import java.net.HttpURLConnection.HTTP_BAD_REQUEST
import java.net.HttpURLConnection.HTTP_INTERNAL_ERROR
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/** Asks Stream Video's coordinator for an SFU to join a call on. */
internal interface CoordinatorJoin {
    /**
     * Joins [callType]:[callId], creating it first when [create], as the coordinator socket's
     * [connectionId] when there is one. Avoid [migratingFrom] when changing edges.
     *
     * @throws SfuJoinException when the coordinator refused or could not be reached.
     */
    suspend fun join(
        callType: String,
        callId: String,
        create: Boolean,
        connectionId: String?,
        migratingFrom: String? = null,
    ): JoinCredentials
}

/**
 * A join the coordinator refused ([httpStatus], and Stream's error [code] when the answer carried
 * one), an answer that could not be read, or no answer at all ([cause]). The message names no host,
 * URL or token.
 */
internal class SfuJoinException(
    val httpStatus: Int?,
    val code: Int?,
    message: String,
    cause: Throwable? = null,
    val isRetryable: Boolean = httpStatus !in HTTP_BAD_REQUEST until HTTP_INTERNAL_ERROR,
) : IOException(message, cause)

/**
 * [CoordinatorJoin] over REST: `POST {baseUrl}/video/call/{type}/{id}/join` with `{create,
 * location}`.
 *
 * The user's token goes in `Authorization` as it is, beside `stream-auth-type: jwt`; the key and
 * the coordinator socket's connection id go in the query, the latter left out when there is none.
 * - A 401, or Stream's code 40 (token expired), asks [token] once more with the refused token and
 *   tries once more; a second refusal stands.
 * - A 5xx, or no answer at all, is tried again, up to [attempts] in all, waiting 250 ms, then twice
 *   as long each time, at most 2 s.
 * - Any other status stands at once.
 *
 * @param token the user's token: asked with null first, then with the token that was refused.
 * @param clientHeader the long `X-Stream-Client`, from
 *   [io.getstream.agents.android.voice.internal.sfu.SfuClientInfo.longHeader].
 */
internal class RestCoordinatorJoin(
    private val http: OkHttpClient,
    private val apiKey: String,
    private val token: suspend (refused: String?) -> String,
    private val clientHeader: String,
    private val location: LocationHint,
    private val baseUrl: String = "https://video.stream-io-api.com",
    private val attempts: Int = 3,
) : CoordinatorJoin {

    override suspend fun join(
        callType: String,
        callId: String,
        create: Boolean,
        connectionId: String?,
        migratingFrom: String?,
    ): JoinCredentials {
        val url = url(callType, callId, connectionId)
        val payload = buildJsonObject {
            put("create", create)
            put("location", location.get())
            if (migratingFrom != null) {
                put("migrating_from", migratingFrom)
            }
        }
        val body = payload.toString()
        var sent = token(null)
        var refreshed = false
        var failures = 0
        while (true) {
            val answer =
                try {
                    post(url, body, sent)
                } catch (e: IOException) {
                    failures++
                    if (failures >= attempts) {
                        throw SfuJoinException(null, null, "the join had no answer", e)
                    }
                    delay(waitAfter(failures))
                    continue
                }
            when {
                answer.status in 200..299 ->
                    return JoinCredentials.parse(answer.body)
                        ?: throw SfuJoinException(
                            answer.status,
                            null,
                            "the join's answer could not be read",
                        )
                (answer.status == 401 || answer.code == TOKEN_EXPIRED) && !refreshed -> {
                    refreshed = true
                    sent = token(sent)
                }
                answer.status >= 500 -> {
                    failures++
                    if (failures >= attempts) throw answer.refusal()
                    delay(waitAfter(failures))
                }
                else -> throw answer.refusal()
            }
        }
    }

    private fun url(callType: String, callId: String, connectionId: String?): HttpUrl {
        val base =
            baseUrl.toHttpUrlOrNull()
                ?: throw SfuJoinException(null, null, "the coordinator's address is not a URL")
        return base
            .newBuilder()
            .addPathSegment("video")
            .addPathSegment("call")
            .addPathSegment(callType)
            .addPathSegment(callId)
            .addPathSegment("join")
            .addQueryParameter("api_key", apiKey)
            .apply { if (connectionId != null) addQueryParameter("connection_id", connectionId) }
            .build()
    }

    private suspend fun post(url: HttpUrl, body: String, token: String): Answer {
        val request =
            Request.Builder()
                .url(url)
                .header("stream-auth-type", "jwt")
                .header("Authorization", token)
                .header("X-Stream-Client", clientHeader)
                .post(body.toRequestBody(JSON))
                .build()
        // The body is read off the caller's thread, which can be the main one.
        return withContext(Dispatchers.IO) {
            http.newCall(request).await().use { response ->
                val text = response.body.string()
                val envelope =
                    runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
                Answer(
                    status = response.code,
                    code = (envelope?.get("code") as? JsonPrimitive)?.intOrNull,
                    message =
                        (envelope?.get("message") as? JsonPrimitive)
                            ?.takeIf { it.isString }
                            ?.content,
                    body = text,
                )
            }
        }
    }

    /**
     * One answer from the coordinator, with Stream's error `code` and `message` when it has them.
     */
    private class Answer(val status: Int, val code: Int?, val message: String?, val body: String) {
        fun refusal(): SfuJoinException =
            SfuJoinException(
                status,
                code,
                "the join was refused with $status" +
                    (code?.let { " (code $it)" } ?: "") +
                    (message?.let { ": $it" } ?: ""),
            )
    }

    private companion object {
        /** Stream's code for an expired token. */
        const val TOKEN_EXPIRED = 40
        const val FIRST_WAIT_MS = 250L
        const val LONGEST_WAIT_MS = 2_000L
        val JSON = "application/json; charset=utf-8".toMediaType()
        val json = Json { ignoreUnknownKeys = true }

        /** 250 ms after the first failure, then twice as long each time, at most 2 s. */
        fun waitAfter(failures: Int): Long =
            (FIRST_WAIT_MS shl (failures - 1).coerceIn(0, 4)).coerceAtMost(LONGEST_WAIT_MS)
    }
}

/** Sends this call and waits for its response, cancelling the call if the caller goes away. */
internal suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(
        object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (continuation.isActive) continuation.resumeWith(Result.failure(e))
            }

            override fun onResponse(call: Call, response: Response) {
                continuation.resume(response) { _, value, _ -> value.close() }
            }
        }
    )
}
