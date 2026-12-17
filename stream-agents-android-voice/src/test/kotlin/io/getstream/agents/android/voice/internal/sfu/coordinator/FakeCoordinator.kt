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

import io.getstream.agents.android.voice.Arrived
import io.getstream.agents.android.voice.Reply
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCallPipeline
import io.ktor.server.application.call
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.httpMethod
import io.ktor.server.request.path
import io.ktor.server.request.receiveText
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient

/**
 * A real HTTP server on 127.0.0.1 standing in for Stream Video's coordinator and its location hint.
 *
 * It records what arrived and answers with what the test scripted: [replies] in order, then
 * [answer] once they run out. [client] is an `OkHttpClient` whose requests to any host reach this
 * server over plain HTTP, the way an app's client with an interceptor would route them; the host
 * each one was for is kept in [hosts].
 */
class FakeCoordinator : AutoCloseable {
    val requests = CopyOnWriteArrayList<Arrived>()

    /** The host each request through [client] was addressed to, in order. */
    val hosts = CopyOnWriteArrayList<String>()

    /** Answers for the next requests, in order, each used once. */
    val replies = ConcurrentLinkedQueue<Reply>()

    @Volatile var answer: (Arrived) -> Reply = { Reply(404, """{"code":16,"message":"nothing scripted"}""") }

    private val server: EmbeddedServer<*, *> =
        embeddedServer(CIO, port = 0, host = "127.0.0.1") {
            intercept(ApplicationCallPipeline.Call) {
                val method = call.request.httpMethod
                val arrived =
                    Arrived(
                        method.value,
                        call.request.path(),
                        call.request.queryParameters.entries().associate { it.key to it.value },
                        call.request.headers.entries().associate {
                            it.key to it.value.joinToString(",")
                        },
                        if (method == HttpMethod.Head) "" else call.receiveText(),
                    )
                requests += arrived
                val reply = replies.poll() ?: answer(arrived)
                reply.headers.forEach { (name, value) -> call.response.header(name, value) }
                call.respondText(
                    if (method == HttpMethod.Head) "" else reply.body,
                    ContentType.Application.Json,
                    HttpStatusCode.fromValue(reply.status),
                )
                finish()
            }
        }

    private val port: Int

    init {
        server.start(wait = false)
        port = runBlocking { server.engine.resolvedConnectors().first().port }
    }

    /** Where the coordinator's REST is, as a join's `baseUrl`. */
    val url: String
        get() = "http://127.0.0.1:$port"

    /** A client that sends every request here, whatever host it names. */
    val client: OkHttpClient =
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                val request = chain.request()
                hosts += request.url.host
                val here =
                    request.url
                        .newBuilder()
                        .scheme("http")
                        .host("127.0.0.1")
                        .port(port)
                        .build()
                chain.proceed(request.newBuilder().url(here).build())
            }
            .build()

    /** The requests that were joins, in order. */
    fun joins(): List<Arrived> = requests.filter { it.path.endsWith("/join") }

    override fun close() {
        server.stop(0, 0)
    }

    companion object {
        /** A join's answer as the coordinator gives it, with keys this SDK does not read. */
        fun joined(token: String = "sfu-token-1") =
            """
            {
              "call": {"cid": "default:abc", "settings": {"audio": {"default_device": "speaker"}}},
              "members": [],
              "duration": "12.3ms",
              "credentials": {
                "token": "$token",
                "server": {
                  "url": "https://sfu-a1.stream-io-video.com/twirp",
                  "ws_endpoint": "wss://sfu-a1.stream-io-video.com/ws",
                  "edge_name": "sfu-a1.stream-io-video.com",
                  "something_new": true
                },
                "ice_servers": [
                  {"urls": ["turn:turn.stream-io-api.com:3478"], "username": "u1", "password": "p1"},
                  {"urls": [], "username": "", "password": ""}
                ]
              }
            }
            """
                .trimIndent()

        /** A refusal as the coordinator writes one. */
        fun refused(status: Int, code: Int, message: String) =
            """{"code":$code,"message":"$message","StatusCode":$status,"duration":"1ms"}"""
    }
}
