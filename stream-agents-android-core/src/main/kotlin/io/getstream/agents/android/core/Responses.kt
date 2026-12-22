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

import io.getstream.agents.android.core.generated.AgentResponse as ResponseSchema
import io.getstream.agents.android.core.generated.AgentResponseItemPage
import io.getstream.agents.android.core.generated.AgentResponsePage
import io.getstream.agents.android.core.generated.CreateResponseRequest
import io.getstream.agents.android.core.generated.RewindSessionRequest
import io.ktor.http.HttpMethod
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.UnknownHostException
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** How many items are read per request while unwinding. */
private const val ITEM_PAGE = 200

/**
 * A session's turns, as the router wrote them down.
 *
 * Read rather than watched: this is the same whether the conversation is still going or ended last
 * week. Deltas are not here — a hundred fragments of one sentence are the sentence — so a caller
 * who wants to watch words arrive reads [AgentSession.socketState].
 */
public class Responses
internal constructor(
    private val backend: Backend,
    /** The session whose turns these are. */
    public val sessionId: String,
    /**
     * Shows what was asked in a live transcript, before the router has started on it, and names the
     * turn it is shown as.
     */
    private val asked: (String) -> String? = { null },
    /** Takes the turn [asked] showed back out, once it is certain it started nothing. */
    private val takeBack: (String) -> Unit = {},
    /**
     * Tells the [AgentSession] asking which question it is waiting on, by the request id it was
     * sent with, and how to ask it again under a request id of its own, should the router stop
     * answering it on its way down.
     */
    private val asking: (String, () -> CreateResponseRequest) -> Unit = { _, _ -> },
    /**
     * Subscribes a live [ResponseStream] before the request leaves so early socket frames are
     * buffered for [AgentResponse.events], [AgentResponse.await] and [AgentResponse.awaitResult].
     * Returns null when there is no live socket.
     */
    private val watching: () -> ResponseStream? = { null },
) {
    /**
     * Asks the agent something and names the turn it answers as.
     *
     * It returns as soon as the agent has started answering rather than when it has finished, so
     * the result is a handle on an answer in progress: collect [AgentResponse.events] to stream
     * frames as they arrive, call [AgentResponse.await] to wait for the final answer text, or call
     * [items] with its id to read what has been written down so far. Its id is empty where the
     * router names no turn, as for an incognito session, and then the answer is followed on
     * [AgentResponse.events] or [AgentSession.events] instead. The question carries a request id of
     * its own, so the request sent again after a refused token starts no second turn; calling this
     * again asks again. In a conversation kept in Stream Chat, [images] are data URIs, which the
     * router shows on the person's message.
     *
     * From [AgentSession.responses] the question shows in [AgentSession.socketState] at once. If
     * this throws because the router refused it (a 4xx), or before it left the device (the app's
     * token provider failing, no connection to be had, or the caller cancelled while its token was
     * fetched), it is taken back out; a gateway's 5xx, a connection lost midway or a cancellation
     * once it was sent may come after the turn started, so then it stays. It is sent once: OkHttp
     * does not send it again on a connection that drops before the answer.
     *
     * [maxOutputTokens] caps this answer, reasoning included, and [reasoningEffort] is how long the
     * model may think first, one of the efforts the session's model accepts. Both cover the replies
     * that finish it after its tools; left null, the session's own apply.
     *
     * [uiAction] is what the person did in the generated UI of an earlier reply (an object with
     * `message_id`, `format`, `name` and `payload`, at most 8 KB as JSON), sent as `ui_action`;
     * [text] then says it in their words, such as the action's label.
     */
    public suspend fun create(
        text: String,
        images: List<ImageSource> = emptyList(),
        audio: AudioSource? = null,
        maxOutputTokens: Int? = null,
        reasoningEffort: String? = null,
        uiAction: Map<String, Any?>? = null,
    ): AgentResponse {
        // Each one is the question under a request id of its own.
        val question = {
            CreateResponseRequest(
                text = text,
                audio = audio?.schema,
                images = images.ifEmpty { null }?.map { it.schema },
                maxOutputTokens = maxOutputTokens,
                reasoningEffort = reasoningEffort,
                requestId = UUID.randomUUID().toString(),
                uiAction = uiAction?.mapValues { (_, value) -> value.toJsonElement() },
            )
        }
        val request = question()
        val shown = asked(text)
        asking(request.requestId!!, question)
        val live = watching()
        // Whether the question may have reached the router: until it goes out, any failure,
        // the app's token provider throwing or the caller going away included, started nothing.
        var left = false
        val created =
            try {
                send(request) { left = it }
            } catch (e: Throwable) {
                live?.cancel()
                if (shown != null && (!left || startedNothing(e))) takeBack(shown)
                throw e
            }
        return AgentResponse.of(created).attach(this, live)
    }

    /**
     * Asks [request] as it is, shown nowhere, as a question the router stopped answering is asked
     * again.
     */
    internal suspend fun ask(request: CreateResponseRequest) {
        send(request) {}
    }

    private suspend fun send(
        request: CreateResponseRequest,
        leaving: (Boolean) -> Unit,
    ): Read<ResponseSchema> =
        backend.send(
            HttpMethod.Post,
            path(),
            ResponseSchema.serializer().kept,
            body = wire.encodeToString(CreateResponseRequest.serializer(), request),
            // Never sent again by OkHttp on a dropped connection, so a failure to connect is
            // one that never reached the router, rather than a resend's after it did.
            once = true,
            leaving = leaving,
        )!!

    /**
     * A page of the turns so far, oldest first. Pass its [Page.nextCursor] as [cursor] for the next
     * one.
     *
     * A session that records nothing has none, and one rewound has none after the response it went
     * back to.
     */
    public suspend fun list(limit: Int? = null, cursor: String? = null): Page<AgentResponse> {
        val page =
            backend.get(
                path(),
                AgentResponsePage.serializer().kept,
                queryOf("limit" to limit, "cursor" to cursor),
            )
        return Page(
            page.items(page.schema.items).map { AgentResponse.of(it).attach(this) },
            page.schema.hasMore,
            page.schema.nextCursor?.ifEmpty { null },
        )
    }

    /**
     * Waits for a recorded response to settle when there is no live socket (for example on a `watch
     * = false` session or a response returned by [list]) and returns how it ended, as its items say
     * it.
     */
    internal suspend fun awaitRecorded(response: AgentResponse): FinalResponse {
        if (response.id.isEmpty()) throw AgentsException.Configuration(UNNAMED_TURN)
        var current = response
        var waitMs = 200L
        while (current.status == AgentResponse.Status.Running) {
            delay(waitMs)
            waitMs = (waitMs * 2).coerceAtMost(1_000L)
            current =
                findResponse(response.id)
                    ?: throw AgentsException.SocketClosed(
                        1000,
                        "response ${response.id} is no longer on the session",
                    )
        }
        if (
            current.status == AgentResponse.Status.Failed ||
                current.status == AgentResponse.Status.Refused
        ) {
            throw AgentsException.Reported(
                code =
                    if (current.status == AgentResponse.Status.Refused) "prompt_injection" else "",
                context = "",
                message = current.error.ifEmpty { "the response ${current.status.wire}" },
            )
        }
        var answer = ""
        var blocked = false
        unwind(current.id).collect { item ->
            // A refused turn's reply is recorded as blocked rather than answer, after an empty
            // blocked item for the refusal itself.
            val replied =
                item.kind == ResponseItem.Kind.Answer || item.kind == ResponseItem.Kind.Blocked
            if (replied && item.text.isNotEmpty()) answer = item.text
            if (item.kind == ResponseItem.Kind.Blocked) blocked = true
        }
        return FinalResponse(
            text = answer,
            // The router records no reasoning: a thought item is a prompt sent to a skill.
            reasoning = "",
            isBlocked = blocked,
            isInterrupted = current.status == AgentResponse.Status.Cancelled,
        )
    }

    private suspend fun findResponse(id: String): AgentResponse? {
        var cursor: String? = null
        while (true) {
            val page = list(ITEM_PAGE, cursor)
            page.items
                .firstOrNull { it.id == id }
                ?.let {
                    return it
                }
            cursor = page.nextCursor
            if (!page.hasMore || cursor == null) return null
        }
    }

    /**
     * One page of what the agent did, turn by turn, in the order it happened.
     *
     * Every turn in the session, or only [responseId]'s. Nothing comes back for an incognito
     * session, which has none to return.
     *
     * @throws AgentsException.Configuration for an empty [responseId], the id of a turn the router
     *   named none for, rather than reading every turn as that one's.
     */
    public suspend fun items(
        responseId: String? = null,
        limit: Int? = null,
        cursor: String? = null,
    ): Page<ResponseItem> {
        // The router reads an empty id as none, which is every turn in the session.
        if (responseId?.isEmpty() == true) throw AgentsException.Configuration(UNNAMED_TURN)
        val page =
            backend.get(
                path("items"),
                AgentResponseItemPage.serializer().kept,
                queryOf("response_id" to responseId, "limit" to limit, "cursor" to cursor),
            )
        return Page(
            page.items(page.schema.items).map(ResponseItem::of),
            page.schema.hasMore,
            page.schema.nextCursor?.ifEmpty { null },
        )
    }

    /**
     * Every item, oldest first, a page at a time.
     *
     * Paging is inside rather than outside because a conversation's length is not something the
     * caller chose: a turn or a thousand are read the same way. An empty [responseId] fails as
     * [items] does.
     */
    public fun unwind(responseId: String? = null): Flow<ResponseItem> = flow {
        var cursor: String? = null
        while (true) {
            val page = items(responseId, ITEM_PAGE, cursor)
            page.items.forEach { emit(it) }
            cursor = page.nextCursor
            if (!page.hasMore || cursor == null) return@flow
        }
    }

    /**
     * Goes back to a response and carries on from there, as though nothing after it was said.
     *
     * The model forgets the later turns and they drop out of [list] and [items]. A transcript an
     * [AgentSession] is showing still has them, so read it back after this. A conversation kept in
     * Stream Chat is rewound there too: the later turns are hidden in the channel and kept as a
     * branch that can be brought back.
     */
    public suspend fun rewind(responseId: String) {
        if (responseId.isEmpty()) {
            throw AgentsException.Configuration(
                "a response that was never recorded cannot be rewound to"
            )
        }
        backend.send<Unit>(
            HttpMethod.Post,
            listOf("v1", "agents", "sessions", sessionId, "rewind"),
            answer = null,
            body =
                wire.encodeToString(
                    RewindSessionRequest.serializer(),
                    RewindSessionRequest(responseId),
                ),
        )
    }

    /** Goes back to this response. */
    public suspend fun rewind(to: AgentResponse): Unit = rewind(to.id)

    /** Goes back to the response this item belongs to, which is what a transcript renders. */
    public suspend fun rewind(to: ResponseItem): Unit = rewind(to.responseId)

    private fun path(vararg rest: String) =
        listOf("v1", "agents", "sessions", sessionId, "responses") + rest
}

/** Why a turn with no id has no items to read, in the words every SDK uses. */
private const val UNNAMED_TURN =
    "the turn has no id, so it has no items of its own to read: the router names no turn for an incognito " +
        "session, a speech-to-speech session or the retry of a request_id already taken; follow the answer on " +
        "AgentSession.events(), or read responses.items() for a session that records its turns"

/**
 * Whether a question that failed certainly started no turn: the router refused it, or it never left
 * the device. A 5xx can come from a gateway after the router started the turn, and a connection
 * lost midway may have carried the request there.
 *
 * Never leaving covers a connection refused, timed out ([ConnectException], which Ktor's connect
 * timeout is too) or never found, and a TLS handshake that failed or a certificate that did not
 * match, since a request goes out only over a connection that is through both.
 */
internal fun startedNothing(error: Throwable): Boolean =
    when (error) {
        is AgentsException.Http -> error.status in 400..499
        is AgentsException.Configuration -> true
        is AgentsException.Transport ->
            error.cause.let {
                it is ConnectException ||
                    it is UnknownHostException ||
                    it is NoRouteToHostException ||
                    it is SSLHandshakeException ||
                    it is SSLPeerUnverifiedException
            }
        else -> false
    }

/**
 * Plain values (maps, lists, strings, numbers, booleans) as JSON, for a [Responses.create] ui
 * action.
 */
internal fun Any?.toJsonElement(): JsonElement =
    when (this) {
        null -> JsonNull
        is JsonElement -> this
        is String -> JsonPrimitive(this)
        is Number -> JsonPrimitive(this)
        is Boolean -> JsonPrimitive(this)
        is Map<*, *> ->
            JsonObject(
                entries.associate { (key, value) -> key.toString() to value.toJsonElement() }
            )
        is Iterable<*> -> JsonArray(map { it.toJsonElement() })
        is Array<*> -> JsonArray(map { it.toJsonElement() })
        else -> JsonPrimitive(toString())
    }

/**
 * Live event buffer and completion handle for a single [Responses.create] call on a watched
 * [AgentSession].
 *
 * Registered before the HTTP request leaves so early WebSocket frames are buffered rather than
 * missed. Unregisters itself as soon as the turn finishes, is interrupted, fails, or the session
 * stops. Channel overflow closes the event flow with [AgentsException.FellBehind] without
 * interrupting [await], so callers who only call [await] (or ignore the return value) never fail on
 * long replies or leak memory.
 */
internal class ResponseStream(private val detach: (ResponseStream) -> Unit) {
    private val lock = Any()
    private val channel = Channel<AgentEvent>(EVENT_BUFFER)
    private val result = CompletableDeferred<FinalResponse>()
    private val consumed = AtomicBoolean(false)

    private var done = false
    private val turnDeltas = StringBuilder()
    private var lastAnswer = ""
    private val reasoning = StringBuilder()
    private var blocked = false
    private var pendingWork = false
    private var pendingTurnId = ""
    private val activeCalls = mutableSetOf<String>()
    private var stoppedCall = false

    fun events(): Flow<AgentEvent> = flow {
        if (!consumed.compareAndSet(false, true)) {
            throw AgentsException.Configuration("response events can only be collected once")
        }
        try {
            for (event in channel) emit(event)
        } finally {
            channel.cancel()
        }
    }

    suspend fun await(): String = result.await().text

    suspend fun awaitResult(): FinalResponse = result.await()

    /** Drops this stream before it was handed to a caller (e.g. when the HTTP request failed). */
    fun cancel() {
        val finish =
            synchronized(lock) {
                if (done) return
                done = true
                true
            }
        if (finish) {
            detach(this)
            channel.close()
            result.cancel()
        }
    }

    /** Ends this stream when the session stops, closes, or detaches. */
    fun stop(error: AgentsException?) {
        val finish =
            synchronized(lock) {
                if (done) return
                done = true
                true
            }
        if (finish) {
            detach(this)
            if (error != null) {
                channel.close(error)
                result.completeExceptionally(error)
            } else {
                channel.close()
                result.completeExceptionally(
                    AgentsException.SocketClosed(
                        1000,
                        "the session ended before the response finished",
                    )
                )
            }
        }
    }

    /**
     * Feeds one session event into this response. Returns true if this event finished the response
     * (so the session may advance to the next queued response, if any).
     */
    fun onEvent(event: AgentEvent): Boolean {
        if (event.kind in nonResponseEvents) return false
        val purpose = event.string("purpose")
        if (purpose == "greeting") return false

        var finished = false
        var finalAnswer: String? = null
        var interrupted = false
        var settled: FinalResponse? = null
        var failure: AgentsException? = null
        var endedWithoutAnswer = false
        var emit = true

        synchronized(lock) {
            if (done) return true
            when (event.kind) {
                AgentEvent.Kind.Responding -> {
                    turnDeltas.clear()
                    pendingWork = false
                    pendingTurnId = ""
                    activeCalls.clear()
                    stoppedCall = false
                }

                AgentEvent.Kind.ResponseDelta -> {
                    if (event["replace"].isTrue) turnDeltas.clear()
                    turnDeltas.append(event.text)
                }

                AgentEvent.Kind.ReasoningDelta -> {
                    reasoning.append(event.text)
                }

                AgentEvent.Kind.Blocked -> {
                    // Noted only: a refusal does not settle the response.
                    blocked = true
                }

                AgentEvent.Kind.ToolCallStarted,
                AgentEvent.Kind.ToolCallProgress -> {
                    event.toolCallState?.let { call ->
                        if (
                            call.turnId.isEmpty() ||
                                pendingTurnId.isEmpty() ||
                                call.turnId == pendingTurnId
                        ) {
                            activeCalls += call.id
                        }
                    }
                }

                AgentEvent.Kind.ToolCallFinished -> {
                    event.toolCallState?.let { call ->
                        activeCalls -= call.id
                        if (
                            call.status == AgentEvent.ToolCallState.Status.Cancelled &&
                                call.rejectedAt == null
                        ) {
                            stoppedCall = true
                            if (pendingWork && activeCalls.isEmpty()) {
                                done = true
                                finished = true
                                finalAnswer = lastAnswer
                                interrupted = true
                            }
                        }
                    }
                }

                AgentEvent.Kind.Responded -> {
                    // Lines with a purpose (such as tool status updates or hold lines) are said
                    // unasked and do not settle the response.
                    if (purpose.isEmpty()) {
                        val text = event.text.ifEmpty { turnDeltas.toString() }
                        if (text.isNotEmpty()) lastAnswer = text
                        val hasPending = event["pending_work"].isTrue
                        if (!hasPending || (stoppedCall && activeCalls.isEmpty())) {
                            done = true
                            finished = true
                            finalAnswer = lastAnswer
                            // More was owed and a stopped call is why it will not come.
                            interrupted = hasPending
                        } else {
                            pendingWork = true
                            pendingTurnId = event.turnId
                        }
                    }
                }

                AgentEvent.Kind.Interrupted -> {
                    done = true
                    finished = true
                    finalAnswer = turnDeltas.toString().ifEmpty { lastAnswer }
                    interrupted = true
                }

                AgentEvent.Kind.Error -> {
                    val err = event.error
                    if (
                        err != null &&
                            (err.context in replyFailures || err.code in unscreenedErrors)
                    ) {
                        done = true
                        finished = true
                        failure =
                            AgentsException.Reported(
                                err.code,
                                err.context.wire,
                                err.message,
                                err.type,
                                err.docUrl,
                            )
                    }
                }

                AgentEvent.Kind.Left -> {
                    emit = false
                    done = true
                    finished = true
                    endedWithoutAnswer = true
                }

                else -> Unit
            }
            if (finished && failure == null && !endedWithoutAnswer) {
                settled =
                    FinalResponse(
                        text = finalAnswer.orEmpty(),
                        reasoning = reasoning.toString(),
                        isBlocked = blocked,
                        isInterrupted = interrupted,
                    )
            }
        }

        if (emit) {
            val sent = channel.trySend(event)
            if (!sent.isSuccess && !sent.isClosed) {
                channel.close(AgentsException.FellBehind(EVENT_BUFFER))
            }
        }

        if (finished) {
            detach(this)
            when {
                failure != null -> {
                    channel.close(failure)
                    result.completeExceptionally(failure!!)
                }
                endedWithoutAnswer -> {
                    channel.close()
                    result.completeExceptionally(
                        AgentsException.SocketClosed(
                            1000,
                            "the session ended before the response finished",
                        )
                    )
                }
                else -> {
                    channel.close()
                    result.complete(settled!!)
                }
            }
        }
        return finished
    }

    private companion object {
        val nonResponseEvents =
            setOf(
                AgentEvent.Kind.Joined,
                AgentEvent.Kind.ParticipantJoined,
                AgentEvent.Kind.ParticipantLeft,
                AgentEvent.Kind.SpeechStarted,
                AgentEvent.Kind.SpeechStopped,
                AgentEvent.Kind.Hearing,
                AgentEvent.Kind.Heard,
                AgentEvent.Kind.Decision,
                AgentEvent.Kind.Resumed,
                AgentEvent.Kind.Healthcheck,
                AgentEvent.Kind.ConversationCompacted,
                AgentEvent.Kind.ConversationUpdated,
                AgentEvent.Kind.ModelsChanged,
            )

        val replyFailures = setOf(AgentEvent.ErrorContext.Llm, AgentEvent.ErrorContext.Unnamed)
        val unscreenedErrors = setOf("prompt_injection", "prompt_injection_unchecked")
    }
}

/**
 * The text of one response's events as values to append, for [AgentResponse.textDeltas].
 *
 * A step is one reply of the response: it ends at a `responded` said without a purpose, and a
 * response that calls tools has several. Each event gives the step's text so far, and what that
 * adds to the end of what was emitted of the step is emitted. Text that no longer starts with what
 * was emitted has rewritten it, which appending cannot say, so nothing is emitted for it and what
 * is added after it is measured from the rewritten text.
 */
internal fun Flow<AgentEvent>.textDeltas(): Flow<String> = flow {
    // The step's text so far, and how much of it this flow has emitted.
    var current = ""
    var emitted = ""
    // Whether an earlier step emitted text, so the next value starts on a new line.
    var breakPending = false

    suspend fun advance(text: String) {
        val before =
            when {
                text.startsWith(emitted) -> emitted
                // Only whitespace went out, so there is nothing to rewrite: all of it is new.
                emitted.isBlank() -> ""
                else -> {
                    // A rewrite: what comes after it is added to the rewritten text.
                    emitted = text
                    return
                }
            }
        val added = text.substring(before.length)
        if (added.isEmpty()) return
        emit(if (breakPending) "\n" + added else added)
        breakPending = false
        emitted = text
    }

    collect { event ->
        // A line said with a purpose, such as a tool's status update, is not the reply.
        if (event.string("purpose").isNotEmpty()) return@collect
        when (event.kind) {
            AgentEvent.Kind.Responding -> {
                // A step that began starts from nothing, as the response's own text does.
                if (emitted.isNotEmpty()) breakPending = true
                current = ""
                emitted = ""
            }

            AgentEvent.Kind.ResponseDelta -> {
                current = if (event["replace"].isTrue) event.text else current + event.text
                advance(current)
            }

            AgentEvent.Kind.Responded -> {
                advance(event.text.ifEmpty { current })
                if (emitted.isNotEmpty()) breakPending = true
                current = ""
                emitted = ""
            }

            else -> Unit
        }
    }
}
