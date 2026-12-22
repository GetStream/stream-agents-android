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
import io.getstream.agents.android.core.generated.AgentResponseItem as ItemSchema
import io.getstream.agents.android.core.generated.AudioSource as AudioSchema
import io.getstream.agents.android.core.generated.GuestUser as GuestSchema
import io.getstream.agents.android.core.generated.ImageSource as ImageSchema
import io.getstream.agents.android.core.generated.Session as SessionSchema
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.KSerializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** A running or finished conversation. */
public data class Session(
    /**
     * What the router holds this session by. This addresses the session and its socket, and it is
     * not the call id.
     */
    val id: String,
    /**
     * The Stream call the agent joined, which is what a video SDK joins. Empty for a text session.
     */
    val callId: String,
    val callType: String,
    /** Keys the transcript, and names the chat channel it is written to. */
    val agentId: String,
    /** The name the agent was addressed as, when it was addressed by one. */
    val agent: String,
    val configId: String,
    val isText: Boolean,
    val state: State,
    /** How the user took part. It only moves up, from text or voice to video. */
    val modality: Modality,
    val title: String,
    val description: String,
    val projectId: String,
    /** The team the session's usage is counted under, or empty. */
    val team: String,
    val custom: JsonObject,
    val instructions: String,
    val llm: String,
    /** The Stream Chat channel a text conversation is kept in, or empty when it is incognito. */
    val conversationId: String,
    /** The session this one was forked from, or empty. */
    val forkedFrom: String,
    val isIncognito: Boolean,
    val createdAt: Instant,
    val closedAt: Instant?,
    val lastResponseAt: Instant?,
    /** When this was pinned, or null for one that is not. */
    val pinnedAt: Instant? = null,
) {
    /**
     * Whether the session is still running. A state the router added after this SDK shipped keeps
     * its name in [wire] and is none of the constants here, so a `when` over it needs an `else`.
     */
    @JvmInline
    public value class State(public val wire: String) {
        public companion object {
            /** Running: it can be watched and asked things. */
            public val Live: State = State("live")

            /** Stopped. It can still be read, renamed and deleted. */
            public val Ended: State = State("ended")
        }
    }

    /**
     * How the user took part. A modality the router added after this SDK shipped keeps its name in
     * [wire] and is none of the constants here.
     */
    @JvmInline
    public value class Modality(public val wire: String) {
        public companion object {
            /** Held in writing. */
            public val Text: Modality = Modality("text")

            /** A call. */
            public val Voice: Modality = Modality("voice")

            /** A call in which the agent has seen the user's video. */
            public val Video: Modality = Modality("video")
        }
    }

    internal companion object {
        fun of(read: Read<SessionSchema>): Session = of(read.schema, read)

        private fun of(schema: SessionSchema, read: Read<SessionSchema>): Session =
            Session(
                id = schema.id,
                callId = schema.callId,
                callType = schema.callType,
                agentId = schema.agentId,
                agent = schema.agent.orEmpty(),
                configId = schema.configId.orEmpty(),
                isText = schema.text ?: false,
                state = State(read.wire("state")),
                modality = Modality(read.wire("modality")),
                title = schema.title.orEmpty(),
                description = schema.description.orEmpty(),
                projectId = schema.projectId.orEmpty(),
                team = schema.team.orEmpty(),
                custom = JsonObject(schema.custom.orEmpty()),
                instructions = schema.instructions.orEmpty(),
                llm = schema.llm.orEmpty(),
                conversationId = schema.conversationId.orEmpty(),
                forkedFrom = schema.forkedFrom.orEmpty(),
                isIncognito = schema.incognito ?: false,
                createdAt = instant(schema.createdAt),
                closedAt = instantOrNull(schema.closedAt),
                lastResponseAt = instantOrNull(schema.lastResponseAt),
                pinnedAt = instantOrNull(schema.pinnedAt),
            )
    }
}

/** One page of a list, and where the next one starts. */
public data class Page<T>(
    val items: List<T>,
    val hasMore: Boolean,
    /** Pass as `cursor`, with the same filters, for the next page. Null on the last one. */
    val nextCursor: String?,
)

/**
 * One turn of a session as the router wrote it down: what was asked, and how answering it ended.
 * This is what a rewind or a fork names.
 *
 * Its [id] is not the `turn_id` socket events carry.
 */
public data class AgentResponse(
    val id: String,
    val sessionId: String,
    /** What the person asked. Empty for a turn the agent started on its own, like a greeting. */
    val said: String,
    val status: Status,
    /** What went wrong, for a failed turn. */
    val error: String,
    val createdAt: Instant,
    val finishedAt: Instant?,
) {
    @Volatile private var stream: ResponseStream? = null
    @Volatile private var owner: Responses? = null

    /**
     * Events belonging to this response, from when [Responses.create] was called until the agent
     * finishes answering (including across tool-call turns), is interrupted, or stops.
     *
     * Throws [AgentsException.Reported] when the model fails while answering or the prompt is
     * refused, [AgentsException.FellBehind] if the collector falls 256 events behind, and
     * [AgentsException.Configuration] for a response with no live stream (for example, one from
     * [Responses.list] or an unwatched session opened with `watch = false`).
     *
     * Can be collected once. Frames arriving before collection begins are buffered (up to 256), so
     * calling `responses.create(...)` and then `response.events().collect { ... }` misses nothing.
     */
    public fun events(): Flow<AgentEvent> {
        val live =
            stream
                ?: throw AgentsException.Configuration(
                    "this response has no live event stream: open the session with watch = true " +
                        "(the default) and call events() on the AgentResponse returned by responses.create()"
                )
        return live.events()
    }

    /**
     * Waits for this response to finish and returns the agent's final answer text.
     *
     * On a watched session, follows the live socket until the reply completes (including across
     * tool-call turns) and throws [AgentsException.Reported] if the model fails while answering. On
     * an unwatched session (`watch = false`) or a response from [Responses.list], waits until the
     * turn settles and reads the answer from [Responses.items]. On either, a reply a guardrail
     * refused returns the refusal.
     */
    public suspend fun await(): String {
        stream?.let {
            return it.await()
        }
        val responses =
            owner
                ?: throw AgentsException.Configuration("this response is not attached to a session")
        return responses.awaitRecorded(this).text
    }

    /**
     * Waits for this response to finish, as [await] does, and returns how it ended: the final
     * answer text, the reasoning before it, and whether it was refused or interrupted.
     *
     * Throws what [await] throws: a failure is never returned as a result. On an unwatched session
     * (`watch = false`) or a response from [Responses.list], the result is built from
     * [Responses.items] once the turn settles. Those are this response's items only, and
     * interrupted means its status is cancelled, so both flags can differ from what a watched
     * session gives for the same response. The reasoning is empty there: it is not recorded.
     */
    public suspend fun awaitResult(): FinalResponse {
        stream?.let {
            return it.awaitResult()
        }
        val responses =
            owner
                ?: throw AgentsException.Configuration("this response is not attached to a session")
        return responses.awaitRecorded(this)
    }

    /**
     * The reply's text as it is written. Each value is text to append: joined, the values are every
     * step of the reply with a line break between steps, and the last step is what [await] returns,
     * save for whitespace around it. A revision that changes text already emitted, as a
     * speech-to-speech model makes to its transcript, is not emitted; only what it adds to the end
     * is.
     *
     * Built on [events], so it is collected once, instead of [events], and throws what it throws.
     */
    public fun textDeltas(): Flow<String> = events().textDeltas()

    internal fun attach(responses: Responses, stream: ResponseStream? = null): AgentResponse {
        this.owner = responses
        this.stream = stream
        return this
    }

    /**
     * How answering the turn went. A status the router added after this SDK shipped keeps its name
     * in [wire] and is none of the constants here.
     */
    @JvmInline
    public value class Status(public val wire: String) {
        public companion object {
            /** Still being answered. */
            public val Running: Status = Status("running")

            /** Answered. */
            public val Completed: Status = Status("completed")

            /** Ended by a failure, which [AgentResponse.error] says. */
            public val Failed: Status = Status("failed")

            /** Interrupted by the caller, which is not a failure: what was said still counts. */
            public val Cancelled: Status = Status("cancelled")

            /**
             * Refused by the prompt injection screen. A rewind or a fork carries what it asked
             * forward as withheld.
             */
            public val Refused: Status = Status("refused")
        }
    }

    internal companion object {
        fun of(read: Read<ResponseSchema>): AgentResponse = of(read.schema, read)

        private fun of(schema: ResponseSchema, read: Read<ResponseSchema>): AgentResponse =
            AgentResponse(
                id = schema.id,
                sessionId = schema.sessionId,
                said = schema.said.orEmpty(),
                status = Status(read.wire("status")),
                error = schema.error.orEmpty(),
                createdAt = instant(schema.createdAt),
                finishedAt = instantOrNull(schema.finishedAt),
            )
    }
}

/** How a response ended: what [AgentResponse.awaitResult] returns. */
public class FinalResponse
internal constructor(
    /** The agent's final answer: what [AgentResponse.await] returns. */
    public val text: String,
    /**
     * What the model thought before answering, as it was written, or empty. Always empty when read
     * from [Responses.items], which do not record it.
     */
    public val reasoning: String,
    /**
     * Whether a guardrail refused something while the response ran; [text] is then usually the
     * refusal. It is not tied to this response's own turn: any refusal on the session while the
     * response ran sets it, and a refusal alone does not finish the response.
     */
    public val isBlocked: Boolean,
    /** Whether the reply was stopped before it finished; [text] is what was written by then. */
    public val isInterrupted: Boolean,
) {
    override fun equals(other: Any?): Boolean =
        this === other ||
            other is FinalResponse &&
                text == other.text &&
                reasoning == other.reasoning &&
                isBlocked == other.isBlocked &&
                isInterrupted == other.isInterrupted

    override fun hashCode(): Int = listOf(text, reasoning, isBlocked, isInterrupted).hashCode()

    override fun toString(): String =
        "FinalResponse(text=$text, reasoning=$reasoning, isBlocked=$isBlocked, " +
            "isInterrupted=$isInterrupted)"
}

/** One thing that happened inside a turn: the question, a thought, a tool, the answer. */
public data class ResponseItem(
    /** The response this belongs to, which is what rewinding to it names. */
    val responseId: String,
    /** Where in its response it happened. */
    val ordinal: Int,
    val kind: Kind,
    val text: String,
    val toolName: String,
    /**
     * What the kind carries that [text] cannot, as the router wrote it: the `call_id` that ties a
     * tool call to its result, a result's `arguments` and `error`, a guardrail's reason. A tool
     * item a retention policy redacted has `redacted: true`, and no arguments. Empty for none.
     */
    val payload: JsonObject,
    val at: Instant,
) {
    /**
     * What the item is. A kind the router added after this SDK shipped keeps its name in [wire] and
     * is none of the constants here.
     */
    @JvmInline
    public value class Kind(public val wire: String) {
        public companion object {
            /** What the person asked: [ResponseItem.text] is their words. */
            public val Said: Kind = Kind("said")

            /** The model's reasoning before it answered: [ResponseItem.text] is what it thought. */
            public val Thought: Kind = Kind("thought")

            /**
             * The model calling a tool: [ResponseItem.toolName] is which, and `payload["call_id"]`
             * names the call, as its result does.
             */
            public val ToolCall: Kind = Kind("tool_call")

            /**
             * What a tool answered: [ResponseItem.toolName] is which, [ResponseItem.text] is what
             * it returned, `payload["arguments"]` what it was called with, and `payload["error"]`
             * why it failed, if it did.
             */
            public val ToolResult: Kind = Kind("tool_result")

            /** The agent's reply: [ResponseItem.text] is what it said. */
            public val Answer: Kind = Kind("answer")

            /** A guardrail stopped the turn: [ResponseItem.payload] holds why. */
            public val Blocked: Kind = Kind("blocked")

            /** The turn failed: [ResponseItem.text] says how. */
            public val Error: Kind = Kind("error")
        }
    }

    internal companion object {
        fun of(read: Read<ItemSchema>): ResponseItem = of(read.schema, read)

        private fun of(schema: ItemSchema, read: Read<ItemSchema>): ResponseItem =
            ResponseItem(
                responseId = schema.responseId,
                ordinal = schema.ordinal,
                kind = Kind(read.wire("kind")),
                text = schema.text.orEmpty(),
                toolName = schema.toolName.orEmpty(),
                payload = JsonObject(schema.payload.orEmpty()),
                at = instant(schema.at),
            )
    }
}

/** Somebody talking to an agent before they have signed up. */
public data class Guest(
    val id: String,
    /** A Stream user token with role guest, which chat and video connect with as well. */
    val token: String,
    val name: String,
    val custom: JsonObject,
    /** When the token stops working, or null when the router did not say. */
    val expiresAt: Instant?,
) {
    /** Who the guest is, never their token. */
    override fun toString(): String =
        "Guest(id=$id, token=$REDACTED, name=$name, custom=$custom, expiresAt=$expiresAt)"

    internal companion object {
        fun of(schema: GuestSchema): Guest =
            Guest(
                id = schema.id,
                token = schema.token,
                name = schema.name.orEmpty(),
                custom = JsonObject(schema.custom.orEmpty()),
                expiresAt = instantOrNull(schema.expiresAt),
            )
    }
}

/** An image handed to the model alongside a question: an HTTP(S) URL or a data URI. */
public data class ImageSource(val url: String, val detail: Detail? = null) {
    /** How closely the model looks at the image. Null leaves it to the model. */
    public enum class Detail {
        /** The model picks how closely to look. */
        Auto,

        /** A quick, low-resolution look, which costs fewer tokens. */
        Low,

        /** A close, high-resolution look, which costs more tokens. */
        High,
    }

    internal val schema: ImageSchema
        get() =
            ImageSchema(
                url = url,
                detail =
                    when (detail) {
                        Detail.Auto -> ImageSchema.Detail.auto
                        Detail.Low -> ImageSchema.Detail.low
                        Detail.High -> ImageSchema.Detail.high
                        null -> null
                    },
            )
}

/**
 * A voice note or audio clip handed to the model alongside (or instead of) text: a public HTTP(S)
 * URL or a base64 audio data URI (`data:audio/mp4;base64,...`, at most 8 MiB).
 */
public data class AudioSource(val url: String) {
    internal val schema: AudioSchema
        get() = AudioSchema(url = url)
}

/** An empty map is the same as none: it is left off the wire. */
internal fun Map<String, JsonElement>.orNull(): Map<String, JsonElement>? = ifEmpty { null }

/**
 * A generated model and the object it was read from. The generated enums read a value they were not
 * generated with as `unknown_default_open_api`, so a value the router added later is taken from
 * [json] as it came.
 */
internal class Read<T>(val schema: T, val json: JsonObject) {
    /** The string the router sent as [key], or the empty string. */
    fun wire(key: String): String = (json[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    /** Each of [items], the ones this object holds as `items`, with the object it was read from. */
    fun <I> items(items: List<I>): List<Read<I>> {
        val objects = json["items"] as? JsonArray
        return items.mapIndexed { index, item ->
            Read(item, objects?.getOrNull(index) as? JsonObject ?: JsonObject(emptyMap()))
        }
    }
}

/** Reads what [this] reads, keeping the object it was read from. */
internal val <T> KSerializer<T>.kept: KSerializer<Read<T>>
    get() = Keeping(this)

private class Keeping<T>(private val schema: KSerializer<T>) : KSerializer<Read<T>> {
    override val descriptor: SerialDescriptor
        get() = schema.descriptor

    override fun deserialize(decoder: Decoder): Read<T> {
        val input = decoder as JsonDecoder
        val json = input.decodeJsonElement().jsonObject
        return Read(input.json.decodeFromJsonElement(schema, json), json)
    }

    override fun serialize(encoder: Encoder, value: Read<T>) {
        encoder.encodeSerializableValue(schema, value.schema)
    }
}
