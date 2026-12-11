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

package io.getstream.agents.android.demo

import android.content.Context
import android.net.Uri
import io.getstream.agents.android.core.AgentEvent
import io.getstream.agents.android.core.AgentSession
import io.getstream.agents.android.core.ChannelMessage
import io.getstream.agents.android.core.ConversationChannel
import io.getstream.agents.android.core.LiveReasoning
import io.getstream.agents.android.core.SessionSocketState
import io.getstream.agents.android.core.conversationChannel
import io.getstream.agents.android.core.read
import io.getstream.chat.android.ai.compose.conversation.AIAgentActivity
import io.getstream.chat.android.ai.compose.conversation.AIConversationFeed
import io.getstream.chat.android.ai.compose.conversation.AIConversationRequest
import io.getstream.chat.android.ai.compose.conversation.AIConversationTransport
import io.getstream.chat.android.ai.compose.conversation.AIMessage
import io.getstream.chat.android.ai.compose.conversation.AIMessageAttachment
import io.getstream.chat.android.ai.compose.conversation.AIMessageRole
import io.getstream.chat.android.ai.compose.parts.AIMessagePart
import io.getstream.chat.android.ai.compose.parts.AIReasoningPart
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.scan
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Connects a written conversation's
 * [AIConversationState][io.getstream.chat.android.ai.compose.conversation.AIConversationState] to
 * its session.
 *
 * The router writes everything to the session's channel. Asking goes through the session, which
 * records the question in the channel and answers it there: the reply's text, and its steps (each
 * round of reasoning and each tool call) as attachments. The session's socket is what runs this
 * phone's tools and carries the person's answers to the ones that ask first. The messages are the
 * channel's, as the SDK watches it, after a reconnect too.
 */
class AgentTransport
private constructor(val session: AgentSession, private val channel: ConversationChannel) :
    AIConversationTransport<AgentMessage> {
    private val thinking = MutableStateFlow(0)
    private var subscription: Job? = null

    /**
     * Each reply's thinking in full, from its live updates. A stored step only keeps its opening.
     */
    private val reasoning = LiveReasoning()

    override suspend fun follow(feed: AIConversationFeed<AgentMessage>): Unit = coroutineScope {
        // The channel's messages, oldest first, each reply with the whole of its thinking. A new
        // list each time more thinking arrives, so the conversation redraws it.
        launch {
            val messages =
                channel.messages.map { messages -> messages.filter { it.deletedAt == null } }
            combine(messages, thinking) { messages, version ->
                    messages.map { AgentMessage(it, reasoning, version) }
                }
                .collect { feed.update(messages = it) }
        }
        launch {
            channel.endOfOlder.map { end -> !end }.collect { feed.update(hasOlderMessages = it) }
        }
        // What the agent is doing, from the session's socket rather than Stream's AI indicator
        // events, which Stream Chat cannot read as the router sends them. A reply that fails ends
        // with nothing written to the channel; only the socket says so, as an error of the model's,
        // which holds until the next reply starts.
        launch {
            val failed =
                session.events().scan(false) { failed, event ->
                    when {
                        event.isFailedReply -> true
                        event.kind == AgentEvent.Kind.Responding -> false
                        else -> failed
                    }
                }
            combine(session.socketState, failed) { conversation, failed ->
                    if (failed) AIAgentActivity(AIAgentActivity.State.Error)
                    else conversation.activity
                }
                .distinctUntilChanged()
                .collect { feed.update(activity = it) }
        }
    }

    override suspend fun send(request: AIConversationRequest<AgentMessage>) {
        session.responses.create(request.text)
    }

    override suspend fun stop() {
        session.interrupt()
    }

    override suspend fun loadOlderMessages() {
        channel.loadOlder()
    }

    suspend fun close() {
        subscription?.cancel()
        session.close()
    }

    private fun subscribe(scope: CoroutineScope) {
        // Each update rather than the messages for the thinking: each live update carries its own
        // window of it, and the messages fold them into one, losing all but the last.
        subscription =
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                channel.updates.collect { message ->
                    reasoning.read(message)
                    thinking.update { it + 1 }
                }
            }
    }

    companion object {
        private const val PAGE_SIZE = 30

        /** Opens the session's channel and starts following it. */
        suspend fun open(
            context: Context,
            session: AgentSession,
            scope: CoroutineScope,
        ): AgentTransport {
            val transport =
                AgentTransport(session, session.conversationChannel(context, scope, PAGE_SIZE))
            transport.subscribe(scope)
            return transport
        }
    }
}

/** What the agent says it is doing while the session works on a reply. */
private val SessionSocketState.activity: AIAgentActivity?
    get() =
        when (val state = state) {
            SessionSocketState.State.Responding -> AIAgentActivity(AIAgentActivity.State.Thinking)
            is SessionSocketState.State.Working ->
                AIAgentActivity(
                    AIAgentActivity.State.CheckingExternalSources,
                    "Working on " + state.skills.joinToString(" and ") { it.replace('_', ' ') },
                )
            else -> null
        }

/** Whether this is the router reporting that a reply failed, rather than some other part. */
private val AgentEvent.isFailedReply: Boolean
    get() = kind == AgentEvent.Kind.Error && string("context") in setOf("llm", "sts")

/** A reply the agent wrote, which Stream's AI components render. */
private val ChannelMessage.isAgentReply: Boolean
    get() = custom["ai_generated"] == true

/**
 * A message of the conversation as Stream's AI components show it.
 *
 * [version] is how much live thinking had arrived when it was made, so a reply whose thinking grew
 * is a different message and redraws.
 */
data class AgentMessage(
    val message: ChannelMessage,
    private val reasoning: LiveReasoning,
    private val version: Int,
) : AIMessage {
    override val id: String = message.id
    override val role: AIMessageRole =
        if (message.isAgentReply) AIMessageRole.Assistant else AIMessageRole.User
    override val text: String = message.text
    override val isGenerating: Boolean = message.custom["generating"] == true

    // Read on every update while a reply streams, so decoded once, when the message is made.
    // `name` is an attachment field of Stream Chat's own, and a tool call's step needs it back.
    override val parts: List<AIMessagePart> =
        AIMessagePart.parts(message.attachments.map { it.type to it.extra + ("name" to it.name) })

    override val attachments: List<AIMessageAttachment> =
        message.attachments.mapNotNull { attachment ->
            when (attachment.type) {
                "image" ->
                    (attachment.imageUrl ?: attachment.assetUrl)?.let {
                        AIMessageAttachment.image(
                            Uri.parse(it),
                            name = attachment.title ?: attachment.name,
                        )
                    }
                "file" ->
                    attachment.assetUrl?.let {
                        AIMessageAttachment.file(
                            Uri.parse(it),
                            name = attachment.title ?: attachment.name,
                            size = attachment.fileSize.takeIf { size -> size > 0 },
                            mimeType = attachment.mimeType,
                        )
                    }
                else -> null
            }
        }

    // A step keeps only the opening of its thinking; the whole of it came with the live updates,
    // while the reply was being written.
    override fun reasoningText(step: AIReasoningPart): String? = reasoning[message.id, step.id]
}
