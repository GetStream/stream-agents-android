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
import io.getstream.agents.android.core.ConversationChannel
import io.getstream.agents.android.core.InternalAgentsApi
import io.getstream.agents.android.core.described
import io.getstream.agents.android.core.warn
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * A Stream Chat channel watched over a [ChatConnection] while [scope] lasts: its newest messages,
 * older ones as they are asked for, and every change after.
 *
 * One sequential read: what the connection says while the channel waits on Stream queues behind it,
 * so an update that arrives while a query is answered is applied after what the query says. Each
 * time the connection's socket opens again, the channel is watched with it and its newest messages
 * read again, since a watch belongs to one connection. When Stream fails that, the channel asks
 * again after [retryWait], unless a socket that opens meanwhile is watched first; one Stream
 * refused for good is not asked again until the socket opens again. When [scope] ends, the channel
 * leaves the connection, which stops watching it after the last channel following it. A channel
 * deleted, or one the user was removed from, is let go of at once: it takes in nothing more and is
 * never read again.
 */
internal class WatchedChannel(
    private val cid: ChannelId,
    private val connection: ChatConnection,
    private val scope: CoroutineScope,
    private val pageSize: Int,
    /** How long to wait before asking Stream again to watch, after [attempt] failures in a row. */
    private val retryWait: (attempt: Int) -> Long = ::backoff,
) : ConversationChannel {
    private sealed interface Signal {
        class Connected(val id: String) : Signal

        class Event(val event: ChatEvent) : Signal

        class Remind(val id: String) : Signal
    }

    private val held = ChannelMessages()
    private val lock = Mutex()
    private val signals = Channel<Signal>(Channel.UNLIMITED)
    private val shownMessages = MutableStateFlow<List<ChannelMessage>>(emptyList())
    private val atTheStart = MutableStateFlow(false)
    private val paging = MutableStateFlow(false)
    private val pagingNow = AtomicBoolean(false)
    private val updated =
        MutableSharedFlow<ChannelMessage>(
            extraBufferCapacity = UPDATES_BUFFER,
            onBufferOverflow = BufferOverflow.DROP_OLDEST,
        )

    /** The socket the channel is watched over, read and written by the pump alone. */
    private var watched: String? = null

    /** Signals taken out of [signals] ahead of their turn, taken first. The pump's alone. */
    private val pending = ArrayDeque<Signal>()

    /** Whether the channel was deleted, or the user removed from it. Written by the pump alone. */
    @Volatile private var gone = false
    private val left = AtomicBoolean(false)
    private var subscription: AutoCloseable? = null
    private var failures = 0
    private var reminder: Job? = null

    override val messages: StateFlow<List<ChannelMessage>> = shownMessages.asStateFlow()
    override val endOfOlder: StateFlow<Boolean> = atTheStart.asStateFlow()
    override val loadingOlder: StateFlow<Boolean> = paging.asStateFlow()
    override val updates: Flow<ChannelMessage> = updated.asSharedFlow()

    /**
     * Subscribes to the connection's events, watches the channel and reads its newest messages,
     * then follows it in [scope]. Throws what Stream failed the first watch with.
     */
    suspend fun start() {
        // Before the watch is asked for, so nothing it misses is lost: events queue meanwhile.
        subscription =
            connection.subscribe { event ->
                // One without a channel deleted a user's messages from every channel.
                if (event.cid == cid.raw || event.cid.isEmpty() && event.type == USER_DELETED) {
                    signals.trySend(Signal.Event(event))
                }
            }
        connection.join(cid)
        try {
            watch(connection.connected())
        } catch (e: Throwable) {
            letGo(watched = false)
            signals.close()
            throw e
        }
        scope.coroutineContext[Job]?.invokeOnCompletion {
            letGo(watched = true)
            signals.close()
        }
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            connection.connectionId.collect { id ->
                if (id != null) signals.send(Signal.Connected(id))
            }
        }
        scope.launch {
            while (true) {
                val signal =
                    pending.removeFirstOrNull() ?: signals.receiveCatching().getOrNull() ?: break
                if (!gone) take(signal)
            }
        }
    }

    /** Stops taking the connection's events and leaves it, once. */
    private fun letGo(watched: Boolean) {
        if (!left.compareAndSet(false, true)) return
        subscription?.close()
        connection.leave(cid, watched)
    }

    override suspend fun loadOlder() {
        val oldest = lock.withLock { held.all.firstOrNull()?.id.takeUnless { held.endOfOlder } }
        if (oldest == null || gone || !pagingNow.compareAndSet(false, true)) return
        paging.value = true
        try {
            val page = connection.query(cid, olderPage(oldest), connectionId = null)
            lock.withLock { if (!gone && held.loadOlder(page, oldest, pageSize)) publish() }
        } finally {
            pagingNow.set(false)
            paging.value = false
        }
    }

    private suspend fun take(signal: Signal) {
        when (signal) {
            is Signal.Connected -> if (signal.id != watched) rewatch(signal.id)
            is Signal.Remind -> if (signal.id != watched) rewatch(signal.id)
            is Signal.Event -> {
                val event = signal.event
                if (event.type in LEAVES) {
                    // Gone, or no longer the user's: Stream has nothing more to send or read.
                    gone = true
                    reminder?.cancel()
                    reminder = null
                    letGo(watched = false)
                    return
                }
                if (event.type == "channel.truncated") {
                    lock.withLock {
                        held.truncate(event.truncatedAt)
                        publish()
                    }
                    // Not watched as it is now until it is read again, over the socket open now.
                    watched = null
                    connection.connectionId.value?.let { rewatch(it) }
                    return
                }
                handOn(event)
                lock.withLock { if (held.apply(event)) publish() }
            }
        }
    }

    /**
     * Hands on a message update, each one, as each carries its own window of a reply's thinking.
     */
    private fun handOn(event: ChatEvent) {
        val message = event.message ?: return
        if (event.type == "message.updated" && !message.isShadowed && !message.isThreadReply) {
            updated.tryEmit(message.shown)
        }
    }

    /**
     * Takes out of the queue the events about messages that came while the channel was read, up to
     * the first other signal, which stays first in line.
     */
    private fun queuedEvents(): List<ChatEvent> {
        val events = mutableListOf<ChatEvent>()
        while (true) {
            val next = pending.removeFirstOrNull() ?: signals.tryReceive().getOrNull() ?: break
            val event = (next as? Signal.Event)?.event
            if (event == null || event.type in LEAVES || event.type == "channel.truncated") {
                pending.addFirst(next)
                break
            }
            events += event
        }
        return events
    }

    /**
     * Watches the channel with socket [id] and reads its newest messages, unless the socket is
     * gone. Failed, it is asked again after a wait, which the socket opening again cuts short.
     */
    private suspend fun rewatch(id: String) {
        reminder?.cancel()
        reminder = null
        if (connection.connectionId.value != id) return
        try {
            watch(id)
            failures = 0
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Signed out: nothing more is read, so there is nothing to ask again.
            if (connection.isClosed) return
            warn("the conversation's channel could not be watched again (${described(e)})")
            if ((e.cause as? ChatRefusal)?.isFinal == true) return
            if (connection.connectionId.value != id) return
            val wait = retryWait(failures++)
            reminder =
                scope.launch {
                    delay(wait)
                    signals.trySend(Signal.Remind(id))
                }
        }
    }

    private suspend fun watch(id: String) {
        connection.stopped(cid, id)
        val page = connection.query(cid, latestPage(), connectionId = id)
        watched = id
        // Shown once, with what came while it was read taken in, so nothing shows the page without
        // it.
        val meanwhile = queuedEvents()
        lock.withLock {
            held.loadLatest(page, pageSize)
            for (event in meanwhile) {
                handOn(event)
                held.apply(event)
            }
            publish()
        }
    }

    /** Called holding [lock]. */
    private fun publish() {
        shownMessages.value = held.shown
        atTheStart.value = held.endOfOlder
    }

    private fun latestPage(): JsonObject = buildJsonObject {
        put("state", true)
        put("watch", true)
        putJsonObject("messages") { put("limit", pageSize) }
    }

    private fun olderPage(oldest: String): JsonObject = buildJsonObject {
        put("state", true)
        putJsonObject("messages") {
            put("limit", pageSize)
            put("id_lt", oldest)
        }
    }

    private companion object {
        /** How many updates a collector that fell behind may miss the oldest of. */
        const val UPDATES_BUFFER = 256

        const val USER_DELETED = "user.messages.deleted"

        /** The events after which the channel is no longer the user's to read. */
        val LEAVES =
            setOf(
                "channel.deleted",
                "notification.channel_deleted",
                "notification.removed_from_channel",
            )

        /** 1 s, doubling to 25 s. */
        fun backoff(attempt: Int): Long = minOf(25_000L, 1_000L shl minOf(attempt, 5))
    }
}
