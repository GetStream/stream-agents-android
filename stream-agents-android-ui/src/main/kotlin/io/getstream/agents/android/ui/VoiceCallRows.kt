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

package io.getstream.agents.android.ui

import io.getstream.agents.android.core.ActiveVoiceCall
import io.getstream.agents.android.core.AgentSession
import io.getstream.agents.android.core.VoiceCallRecord
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * A call this device had, shown in the message list after the message [anchorId] names, or before
 * every message when it is [VOICE_CALL_ANCHOR_START]. A null [anchorId] (a row waiting for a place)
 * shows the row at the end of the list; an [anchorId] the list doesn't have (a message on an older
 * page) hides it.
 *
 * For [VOICE_CALL_LATE_MESSAGES] after the call ended, the row moves down to the newest message,
 * for the call's last words the router writes after it ended, until [settled]: the person wrote
 * again, or another call started. [sawPending] is whether a message was on its way when the row was
 * last placed, which tells a message written after the call from one written during it.
 */
internal data class VoiceCallRow(
    val record: VoiceCallRecord,
    val anchorId: String?,
    val settled: Boolean = false,
    val sawPending: Boolean = false,
)

/** The [VoiceCallRow.anchorId] of a call made while the conversation had no messages. */
internal const val VOICE_CALL_ANCHOR_START: String = "__voice_call_start__"

/**
 * How long after a call ends its row keeps moving down to the newest message. The router writes
 * each line of a call to the channel from a queue, each write taking up to 10 s, and finishes what
 * the agent is saying for up to 5 s once the call is left, so the call's last lines can land after
 * this device recorded the call.
 */
internal val VOICE_CALL_LATE_MESSAGES: Duration = 30.seconds

/** The rows [MessageList] shows before the messages, after each message, and at the end. */
internal data class ArrangedVoiceCallRows(
    val leading: List<VoiceCallRow>,
    val byMessage: Map<String, List<VoiceCallRow>>,
    val end: List<VoiceCallRow>,
) {
    /** Whether no row shows. */
    val isEmpty: Boolean
        get() = leading.isEmpty() && byMessage.isEmpty() && end.isEmpty()
}

/**
 * Keeps [rows] in step with the calls of the session [session] holds, placed among [messages], for
 * as long as [scope] lives. [messages] is null until the conversation's first messages are in, and
 * no row is placed before then, so a call made before the state followed the session goes after the
 * conversation's newest message rather than before every message. [hasOlderMessages] says whether
 * messages before the oldest loaded one exist.
 *
 * Rows already placed stay when [session] moves to another session, such as after a retry: the new
 * session's calls are added after them and none is dropped.
 */
internal fun followVoiceCalls(
    session: StateFlow<AgentSession?>,
    messages: StateFlow<List<AIMessage>?>,
    hasOlderMessages: StateFlow<Boolean>,
    rows: MutableStateFlow<List<VoiceCallRow>>,
    scope: CoroutineScope,
    now: () -> Instant = { Clock.System.now() },
): Job =
    scope.launch {
        var previous: List<AIMessage>? = null
        session.collectLatest { current ->
            var shownCall: ActiveVoiceCall? = null
            combine(
                    current?.voiceCalls ?: flowOf(emptyList()),
                    current?.activeCall ?: flowOf(null),
                    messages,
                ) { records, call, msgs ->
                    Triple(records, call, msgs)
                }
                .collect { (records, call, msgs) ->
                    if (msgs == null) return@collect
                    val callStarted = call != null && call !== shownCall
                    shownCall = call
                    val before = previous
                    previous = msgs
                    rows.update { placed ->
                        val kept =
                            if (before == null) placed
                            else keepPlaces(placed, before, msgs, hasOlderMessages.value)
                        placeNewRecords(kept, records, msgs, now(), callStarted)
                    }
                }
        }
    }

/**
 * [rows] with a row for each of [records] it doesn't have yet, placed after the newest of
 * [messages], and the rows already there placed again at [now].
 *
 * A row keeps its place once it has one, so later messages go below it, except while it follows the
 * call's late lines ([VoiceCallRow]). With no messages, a row is placed before the messages that
 * follow ([VOICE_CALL_ANCHOR_START]). While any message is pending (the person's message on its
 * way, or one that could not be sent), a row waits for a place and shows at the end; it is placed
 * once nothing is pending, so a message sent during the call sits above it. A message that starts
 * on its way while a row follows was written after the call: the row stays above it. When
 * [callStarted], another call began: every row stops following, so that call's lines go below.
 */
internal fun placeNewRecords(
    rows: List<VoiceCallRow>,
    records: List<VoiceCallRecord>,
    messages: List<AIMessage>,
    now: Instant,
    callStarted: Boolean = false,
): List<VoiceCallRow> {
    val pending = messages.any { it.isPending }
    val newest =
        when {
            pending -> null
            messages.isEmpty() -> VOICE_CALL_ANCHOR_START
            else -> messages.last().id
        }
    val known = rows.mapTo(HashSet()) { it.record.id }
    val added =
        records
            .filter { known.add(it.id) }
            .map {
                VoiceCallRow(
                    record = it,
                    anchorId = newest,
                    settled = callStarted,
                    sawPending = pending,
                )
            }
    val placed =
        rows
            .map { if (callStarted && !it.settled) it.copy(settled = true) else it }
            .map { it.placedAgain(newest, pending, now) }
    if (added.isEmpty() && placed == rows) return rows
    return placed + added
}

private fun VoiceCallRow.placedAgain(
    newest: String?,
    pending: Boolean,
    now: Instant,
): VoiceCallRow {
    val waiting = anchorId == null
    val follows = !settled && now < record.endedAt + VOICE_CALL_LATE_MESSAGES
    if (!waiting && !follows) return this
    val next =
        when {
            waiting -> if (newest != null) copy(anchorId = newest) else this
            pending && !sawPending -> copy(settled = true)
            newest != null -> copy(anchorId = newest)
            else -> this
        }
    return if (next.sawPending == pending) next else next.copy(sawPending = pending)
}

/**
 * [rows] with each row whose message went from [before] to [messages] placed again: after the
 * nearest older message still there when its message was deleted, or before every message when it
 * was the first and there are no [olderMessages]. A row whose message went with every message
 * before it, as when only the newest page is kept after a reconnect, keeps its message, and stays
 * hidden until that message is loaded again.
 */
internal fun keepPlaces(
    rows: List<VoiceCallRow>,
    before: List<AIMessage>,
    messages: List<AIMessage>,
    olderMessages: Boolean,
): List<VoiceCallRow> {
    if (rows.isEmpty() || before == messages) return rows
    val ids = messages.mapTo(HashSet()) { it.id }
    return rows.map { row ->
        val anchor = row.anchorId
        if (anchor == null || anchor == VOICE_CALL_ANCHOR_START || anchor in ids) return@map row
        val at = before.indexOfFirst { it.id == anchor }
        // Not loaded before either: it is still on an older page.
        if (at < 0) return@map row
        val older = (at - 1 downTo 0).firstOrNull { before[it].id in ids }
        when {
            older != null -> row.copy(anchorId = before[older].id)
            !olderMessages && messages.firstOrNull()?.id == before.getOrNull(at + 1)?.id ->
                row.copy(anchorId = VOICE_CALL_ANCHOR_START)
            else -> row
        }
    }
}

/**
 * [rows] split into those before every message, those after a message among [messages], and those
 * at the end: rows waiting for a place, in order. A row whose message isn't among [messages] is
 * left out: its message is on a page not loaded.
 */
internal fun arrangeVoiceCallRows(
    messages: List<AIMessage>,
    rows: List<VoiceCallRow>,
): ArrangedVoiceCallRows {
    if (rows.isEmpty()) return NoVoiceCallRows
    val ids = messages.mapTo(HashSet()) { it.id }
    val leading = rows.filter { it.anchorId == VOICE_CALL_ANCHOR_START }
    val end = rows.filter { it.anchorId == null }
    val anchored = rows.filter { it.anchorId != null && it.anchorId in ids }
    return ArrangedVoiceCallRows(
        leading = leading,
        byMessage = anchored.groupBy { it.anchorId.orEmpty() },
        end = end,
    )
}

private val NoVoiceCallRows = ArrangedVoiceCallRows(emptyList(), emptyMap(), emptyList())
