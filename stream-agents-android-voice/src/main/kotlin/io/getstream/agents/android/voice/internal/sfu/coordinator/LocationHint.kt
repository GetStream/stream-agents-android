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
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request

/**
 * The edge nearest this device, as the `location` of a join: the first three letters of the CDN
 * point of presence that answers `HEAD https://hint.stream-io-video.com/` (`X-Amz-Cf-Pop`, such as
 * `AMS` from `AMS58-P4`).
 *
 * The first answer is kept for the life of this object; one with no such header is
 * `missing-location`, which the coordinator accepts and places by itself. No answer after three
 * tries is `missing-location` too, so a join never fails over a hint, but that is not kept: the
 * next join asks again.
 */
internal class LocationHint(private val http: OkHttpClient) {
    private val lock = Mutex()

    @Volatile private var cached: String? = null

    suspend fun get(): String {
        cached?.let {
            return it
        }
        return lock.withLock {
            cached
                ?: run {
                    repeat(ATTEMPTS) { attempt ->
                        if (attempt > 0) delay(RETRY_WAIT_MS)
                        val found = ask()
                        if (found != null) {
                            cached = found
                            return@withLock found
                        }
                    }
                    MISSING
                }
        }
    }

    /** The hint, [MISSING] when the answer has no header, or null when there was no answer. */
    private suspend fun ask(): String? =
        try {
            val call = http.newCall(Request.Builder().url(URL).head().build())
            call.timeout().timeout(TIMEOUT_MS, TimeUnit.MILLISECONDS)
            call.await().use { response ->
                if (!response.isSuccessful) null
                else response.header(POP_HEADER)?.take(3)?.takeIf { it.isNotBlank() } ?: MISSING
            }
        } catch (_: IOException) {
            null
        }

    companion object {
        const val URL: String = "https://hint.stream-io-video.com/"
        const val POP_HEADER: String = "X-Amz-Cf-Pop"
        const val MISSING: String = "missing-location"
        private const val ATTEMPTS = 3
        private const val RETRY_WAIT_MS = 100L
        private const val TIMEOUT_MS = 3_000L
    }
}
