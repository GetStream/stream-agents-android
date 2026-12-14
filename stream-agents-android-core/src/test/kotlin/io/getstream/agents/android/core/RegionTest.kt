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

package io.getstream.agents.android.core

import io.ktor.http.HttpMethod
import io.ktor.http.Url
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

private const val NEAREST = "accelerate.gcp.stream-io-api.com"
private const val US_EAST = "accelerate-us-east4.gcp.stream-io-api.com"
private const val EUROPE = "https://accelerate-europe-west4.gcp.stream-io-api.com"

/**
 * An app kept in one geography, reached through the hosted router's nearest region: a request
 * refused there with a 403 `wrong_region` is sent once more to the region it names, which every
 * request and socket goes to from then on.
 */
class RegionTest {
    private val router = TestRouter()
    /** The host each request was meant for, in order. */
    private val asked = CopyOnWriteArrayList<String>()

    @AfterTest
    fun stop() {
        router.close()
    }

    /**
     * A backend on [url] whose requests all reach [router], carrying the host they were meant for
     * in `X-Asked-Host`, so the router answers by host.
     */
    private fun backend(
        url: String = Backend.DEFAULT_URL,
        token: TokenProvider = TokenProvider { "token" },
    ): Backend {
        val local = router.url.toHttpUrl()
        val redirecting =
            OkHttpClient.Builder()
                .addInterceptor { chain ->
                    val request = chain.request()
                    asked += request.url.host
                    chain.proceed(
                        request
                            .newBuilder()
                            .url(
                                request.url
                                    .newBuilder()
                                    .scheme(local.scheme)
                                    .host(local.host)
                                    .port(local.port)
                                    .build()
                            )
                            .header("X-Asked-Host", request.url.host)
                            .build()
                    )
                }
                .build()
        return Backend(url, apiKey = "key", okHttpClient = redirecting).apply {
            setUser(User("jlahey"), token)
        }
    }

    private fun refusal(named: String, status: Int = 403, code: String = "wrong_region") =
        Reply(status, envelope("permission", code, "refused"), mapOf("Stream-Region-URL" to named))

    private suspend fun Backend.listConfigs() {
        send<Unit>(HttpMethod.Get, listOf("v1", "agents", "configs"), null)
    }

    private suspend fun Backend.refused(status: Int = 403, code: String = "wrong_region") {
        val refused = assertFailsWith<AgentsException.Http> { listConfigs() }
        assertEquals(status, refused.status)
        assertEquals(code, refused.code)
    }

    @Test
    fun `a request refused for the wrong region is sent there once and the region kept`() =
        runTest {
            router.answer = {
                if (it.header("X-Asked-Host") == NEAREST) refusal("https://$US_EAST")
                else Reply(200, "[]")
            }
            backend().use { backend ->
                backend.listConfigs()
                assertEquals(listOf(NEAREST, US_EAST), asked)
                assertEquals(router.requests[0].path, router.requests[1].path)
                assertEquals(router.requests[0].query, router.requests[1].query)
                assertEquals(
                    router.requests[0].header("Authorization"),
                    router.requests[1].header("Authorization"),
                )

                backend.listConfigs()
                assertEquals(listOf(NEAREST, US_EAST, US_EAST), asked)
                assertEquals("https://$US_EAST", backend.routerUrl)
                assertEquals(
                    US_EAST,
                    Url(
                            backend.socketUrl(
                                "v1",
                                "agents",
                                "sessions",
                                "s1",
                                "events",
                                query = emptyList(),
                            )
                        )
                        .host,
                )
            }
        }

    @Test
    fun `a request tried again with a fresh token follows a wrong_region too`() = runTest {
        val tokens = AtomicInteger()
        router.answer = {
            when {
                it.header("Authorization") == "Bearer token-1" ->
                    refusal("https://$US_EAST", 401, "unauthenticated")
                it.header("X-Asked-Host") == NEAREST -> refusal("https://$US_EAST")
                else -> Reply(200, "[]")
            }
        }
        backend(token = TokenProvider { "token-${tokens.incrementAndGet()}" }).use { backend ->
            backend.listConfigs()
            assertEquals(listOf(NEAREST, NEAREST, US_EAST), asked)
            assertEquals("https://$US_EAST", backend.routerUrl)
        }
    }

    @Test
    fun `a backend set to a region gets the refusal back`() = runTest {
        router.answer = { refusal("https://$US_EAST") }
        backend(Backend.regionUrl("europe-west4")).use { backend ->
            backend.refused()
            assertEquals(1, asked.size)
        }
    }

    @Test
    fun `only a region's URL is followed`() = runTest {
        for (named in
            listOf(
                "https://$US_EAST:8443",
                "https://$US_EAST/v1",
                "https://user@$US_EAST",
                "http://$US_EAST",
                "https://$US_EAST.example.com",
                "https://accelerate-us-east4.example.com",
                Backend.DEFAULT_URL,
                "",
            )) {
            asked.clear()
            router.answer = { refusal(named) }
            backend().use { backend ->
                backend.refused()
                assertEquals(listOf(NEAREST), asked, named)
            }
        }
    }

    @Test
    fun `no other refusal is followed`() = runTest {
        for ((status, code) in listOf(401 to "unauthenticated", 403 to "forbidden")) {
            asked.clear()
            router.answer = { refusal("https://$US_EAST", status, code) }
            backend().use { backend ->
                backend.refused(status, code)
                assertEquals(setOf(NEAREST), asked.toSet())
            }
        }
    }

    @Test
    fun `a second wrong_region is handed back and nothing kept`() = runTest {
        router.answer = {
            refusal(if (it.header("X-Asked-Host") == NEAREST) "https://$US_EAST" else EUROPE)
        }
        backend().use { backend ->
            backend.refused()
            assertEquals(listOf(NEAREST, US_EAST), asked)
            assertEquals(Backend.DEFAULT_URL, backend.routerUrl)
        }
    }

    @Test
    fun `a refusal from the kept region is handed back`() = runTest {
        backend().use { backend ->
            backend.region = "https://$US_EAST"
            router.answer = { refusal(EUROPE) }

            backend.refused()
            assertEquals(listOf(US_EAST), asked)
            assertEquals("https://$US_EAST", backend.routerUrl)
        }
    }
}
