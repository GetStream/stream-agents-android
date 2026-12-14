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

@file:OptIn(InternalAgentsApi::class)

package io.getstream.agents.android.core.chat

import io.getstream.agents.android.core.ChannelMessage
import io.getstream.agents.android.core.InternalAgentsApi
import kotlin.time.Instant

/**
 * The messages of a Stream Chat channel as far as they are loaded, and what its events change: a
 * value, so what a channel's answers and events mean is tested with no network. Not thread safe;
 * its owner holds it under one lock.
 */
internal class ChannelMessages {
    /**
     * Oldest first, as the channel holds them: a thread's replies are not among them, and a message
     * marked deleted or written by somebody shadow banned is, for [shown] to decide.
     */
    var all: List<ChatMessage> = emptyList()
        private set

    /** Whether the oldest message loaded is the channel's first. */
    var endOfOlder: Boolean = false
        private set

    /**
     * When Stream last changed each message the last watch read, by its id, until an event replaces
     * it: an event older than that came while the channel was read, and is already in what was
     * read.
     */
    private val read = HashMap<String, Instant>()

    /** What the conversation shows: every message but those written by somebody shadow banned. */
    val shown: List<ChannelMessage>
        get() = all.filter { !it.isShadowed }.map { it.shown }

    /**
     * Takes in the channel's newest messages, [page], asked for [limit] at a time, as a channel
     * reads them each time it is watched. What was loaded before them is kept when the page starts
     * at a message already held, so a socket that opened again misses nothing: from that message
     * on, the page is what the channel holds now, which leaves out what was deleted for good
     * meanwhile. A page with no message held, after more than a page came meanwhile, starts over
     * from it. A page shorter than [limit] is the whole channel.
     */
    fun loadLatest(page: List<ChatMessage>, limit: Int) {
        val kept = page.filter { !it.isThreadReply }
        read.clear()
        for (message in kept) message.changedAt?.let { read[message.id] = it }
        val first = kept.firstOrNull()
        val held = first?.let { message -> all.indexOfFirst { it.id == message.id } } ?: -1
        when {
            page.size < limit -> {
                all = kept
                endOfOlder = true
            }
            held >= 0 -> all = all.subList(0, held) + kept
            else -> {
                all = kept
                endOfOlder = false
            }
        }
    }

    /**
     * Takes in [page], the messages before [oldest], asked for [limit] at a time, saying whether it
     * was taken. A page that no longer comes before the oldest message, as when the channel was
     * read again meanwhile, is not.
     */
    fun loadOlder(page: List<ChatMessage>, oldest: String, limit: Int): Boolean {
        if (all.firstOrNull()?.id != oldest) return false
        val held = all.mapTo(HashSet()) { it.id }
        all = page.filter { !it.isThreadReply && it.id !in held } + all
        endOfOlder = page.size < limit
        return true
    }

    /**
     * Lets go of every message created before [at], or of all of them when it is null, as Stream
     * did when the channel was truncated. Those left are the channel's first.
     */
    fun truncate(at: Instant?) {
        all = if (at == null) emptyList() else all.filter { (it.shown.createdAt ?: at) > at }
        endOfOlder = true
        read.keys.retainAll(all.mapTo(HashSet()) { it.id })
    }

    /**
     * Takes in one of the channel's events, saying whether what it holds changed. A new message
     * joins the end; an update replaces the message; a message deleted for good goes, and one
     * marked deleted is replaced. A restored message replaces the one held, or, when it is no
     * longer held, comes back where it was written if that is among the messages loaded. A user's
     * messages deleted at once go when deleted for good, and are marked deleted otherwise. A
     * message older than what the last watch read of it, as an update that came while the channel
     * was read and is already in what was read, does not replace it. After the first that does,
     * events replace it in the order they come, which is Stream's, whatever their timestamps say.
     */
    fun apply(event: ChatEvent): Boolean {
        if (event.type == "user.messages.deleted") return deleteUserMessages(event)
        val message = event.message ?: return false
        val held = all.indexOfFirst { it.id == message.id }
        return when (event.type) {
            "message.new" -> {
                if (message.isThreadReply) return false
                if (held >= 0) {
                    if (isOlderThanRead(message)) return false
                    all = all.replaced(held, message)
                } else {
                    all = all + message
                }
                true
            }
            "message.updated" -> {
                if (held < 0 || isOlderThanRead(message)) return false
                all = all.replaced(held, message)
                true
            }
            "message.undeleted" -> {
                if (message.isThreadReply) return false
                if (held >= 0) {
                    if (isOlderThanRead(message)) return false
                    all = all.replaced(held, message)
                    return true
                }
                val at = message.shown.createdAt
                val oldest = all.firstOrNull()?.shown?.createdAt
                // Back only among the messages loaded: one before them is read with its page.
                if (!endOfOlder && (at == null || oldest == null || at < oldest)) return false
                val after =
                    if (at == null) -1 else all.indexOfFirst { it.shown.createdAt.isAfter(at) }
                all =
                    if (after < 0) all + message
                    else all.toMutableList().apply { add(after, message) }
                true
            }
            "message.deleted" -> {
                if (held < 0) return false
                read.remove(message.id)
                all =
                    if (event.isHardDelete) all.filterIndexed { i, _ -> i != held }
                    else all.replaced(held, message)
                true
            }
            else -> false
        }
    }

    /**
     * Takes in a `user.messages.deleted`: the messages its user wrote go when it deleted them for
     * good, and are marked deleted when it was sent, or as they were, otherwise.
     */
    private fun deleteUserMessages(event: ChatEvent): Boolean {
        val user = event.userId
        if (user.isEmpty() || all.none { it.shown.userId == user }) return false
        all =
            all.mapNotNull { message ->
                when {
                    message.shown.userId != user -> message
                    event.isHardDelete -> null
                    message.shown.deletedAt != null -> message
                    else -> {
                        val at =
                            event.createdAt
                                ?: message.changedAt
                                ?: message.shown.createdAt
                                ?: Instant.fromEpochSeconds(0)
                        message.copy(
                            shown = message.shown.copy(deletedAt = at, attachments = emptyList()),
                            changedAt = at,
                        )
                    }
                }
            }
        for (message in all) if (message.shown.userId == user) read.remove(message.id)
        if (event.isHardDelete) read.keys.retainAll(all.mapTo(HashSet()) { it.id })
        return true
    }

    /**
     * Whether Stream changed [message] before the last watch read it. One that is not replaces what
     * was read, so the next event is taken as it comes. One that does not say when is not.
     */
    private fun isOlderThanRead(message: ChatMessage): Boolean {
        val since = read[message.id] ?: return false
        val changed = message.changedAt
        if (changed != null && changed < since) return true
        read.remove(message.id)
        return false
    }

    private fun Instant?.isAfter(at: Instant): Boolean = this != null && this > at

    private fun List<ChatMessage>.replaced(index: Int, message: ChatMessage): List<ChatMessage> =
        toMutableList().also { it[index] = message }
}
