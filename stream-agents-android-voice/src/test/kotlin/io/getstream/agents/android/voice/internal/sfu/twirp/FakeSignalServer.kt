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
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.path
import io.ktor.server.request.receive
import io.ktor.server.response.respondBytes
import io.ktor.server.response.respondText
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.runBlocking

/** A signalling call as it reached the SFU. */
class Received(
    val rpc: String,
    val path: String,
    val headers: Map<String, String>,
    val body: ByteArray,
) {
    fun header(name: String): String? =
        headers.entries.firstOrNull { it.key.equals(name, ignoreCase = true) }?.value
}

/** How the SFU answers the next call. */
sealed interface Answer {
    /** A 200 with [message] as the protobuf body. */
    data class Proto(val message: Message<*, *>) : Answer

    /** A status with Twirp's JSON error body. */
    data class Status(val code: Int, val twirpCode: String = "internal") : Answer

    /** A 200 whose body is not the message it should be. */
    data class Raw(val bytes: ByteArray) : Answer

    /** Never answers, so the client's read times out. */
    data object Stall : Answer
}

/**
 * A real HTTP server on 127.0.0.1 standing in for the SFU's Twirp API: it records every call and
 * answers with what the test queued, in order. A call with nothing queued is answered 404, as
 * Twirp answers a route it does not serve.
 */
class FakeSignalServer : AutoCloseable {
    val received = CopyOnWriteArrayList<Received>()
    private val answers = ConcurrentLinkedQueue<Answer>()

    fun answer(vararg next: Answer) {
        answers += next
    }

    private val server: EmbeddedServer<*, *> =
        embeddedServer(CIO, port = 0, host = "127.0.0.1") {
                routing {
                    post("/twirp/stream.video.sfu.signal.SignalServer/{rpc}") {
                        received +=
                            Received(
                                call.parameters["rpc"].orEmpty(),
                                call.request.path(),
                                call.request.headers.entries().associate {
                                    it.key to it.value.joinToString(",")
                                },
                                call.receive<ByteArray>(),
                            )
                        when (val next = answers.poll() ?: Answer.Status(404, "bad_route")) {
                            is Answer.Proto ->
                                call.respondBytes(next.message.encode(), PROTOBUF)
                            is Answer.Raw -> call.respondBytes(next.bytes, PROTOBUF)
                            is Answer.Status ->
                                call.respondText(
                                    """{"code":"${next.twirpCode}","msg":"scripted"}""",
                                    ContentType.Application.Json,
                                    HttpStatusCode.fromValue(next.code),
                                )
                            Answer.Stall -> awaitCancellation()
                        }
                    }
                }
            }
            .start(wait = false)

    /** Where the SFU is, as the join hands it out. */
    val url: String = runBlocking {
        "http://127.0.0.1:${server.engine.resolvedConnectors().first().port}"
    }

    override fun close() {
        server.stop(0, 0)
    }

    private companion object {
        val PROTOBUF = ContentType("application", "protobuf")
    }
}
