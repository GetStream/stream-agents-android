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

import io.getstream.agents.android.core.AgentSession
import io.getstream.agents.android.core.VoiceCallRecord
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
 * every message when it is [VOICE_CALL_ANCHOR_START]. A null [anchorId] (a row waiting for a
 * place) shows the row at the end of the list, as does an [anchorId] the list no longer has.
 */
internal data class VoiceCallRow(val record: VoiceCallRecord, val anchorId: String?)

/** The [VoiceCallRow.anchorId] of a call made while the conversation had no messages. */
internal const val VOICE_CALL_ANCHOR_START: String = "__voice_call_start__"

/** The rows [MessageList] shows before the messages, after each message, and at the end. */
internal data class ArrangedVoiceCallRows(
    val leading: List<VoiceCallRow>,
    val byMessage: Map<String, List<VoiceCallRow>>,
    val end: List<VoiceCallRow>,
)

/**
 * Keeps [rows] in step with the calls of the session [session] holds, placed among [messages], for
 * as long as [scope] lives.
 *
 * Rows already placed stay when [session] moves to another session, such as after a retry: the new
 * session's calls are added after them and none is dropped.
 */
internal fun followVoiceCalls(
    session: StateFlow<AgentSession?>,
    messages: StateFlow<List<AIMessage>>,
    rows: MutableStateFlow<List<VoiceCallRow>>,
    scope: CoroutineScope,
): Job =
    scope.launch {
        session.collectLatest { current ->
            combine(current?.voiceCalls ?: flowOf(emptyList()), messages) { records, msgs ->
                    records to msgs
                }
                .collect { (records, msgs) ->
                    rows.update { placed -> placeNewRecords(placed, records, msgs) }
                }
        }
    }

/**
 * [rows] with a row for each of [records] it doesn't have yet, placed after the newest of
 * [messages], and gives rows still waiting for a place the same place.
 *
 * A row keeps its place once it has one, so later messages go below it. With no messages, a row is
 * placed before the messages that follow ([VOICE_CALL_ANCHOR_START]). While any message is pending
 * (the person's message on its way, or one that could not be sent), a row waits for a place and
 * shows at the end; it is placed once nothing is pending, so a message sent during the call sits
 * above it.
 */
internal fun placeNewRecords(
    rows: List<VoiceCallRow>,
    records: List<VoiceCallRecord>,
    messages: List<AIMessage>,
): List<VoiceCallRow> {
    val anchorId =
        when {
            messages.any { it.isPending } -> null
            messages.isEmpty() -> VOICE_CALL_ANCHOR_START
            else -> messages.last().id
        }
    val known = rows.mapTo(HashSet()) { it.record.id }
    val added =
        records.filter { known.add(it.id) }.map { VoiceCallRow(record = it, anchorId = anchorId) }
    val placeWaiting = anchorId != null && rows.any { it.anchorId == null }
    if (added.isEmpty() && !placeWaiting) return rows
    val kept =
        if (placeWaiting) {
            rows.map { if (it.anchorId == null) it.copy(anchorId = anchorId) else it }
        } else {
            rows
        }
    return kept + added
}

/**
 * [rows] split into those before every message, those after a message among [messages], and those
 * at the end: rows waiting for a place and rows whose message isn't listed, in order.
 */
internal fun arrangeVoiceCallRows(
    messages: List<AIMessage>,
    rows: List<VoiceCallRow>,
): ArrangedVoiceCallRows {
    if (rows.isEmpty()) return NoVoiceCallRows
    val ids = messages.mapTo(HashSet()) { it.id }
    val leading = rows.filter { it.anchorId == VOICE_CALL_ANCHOR_START }
    val (anchored, end) =
        rows
            .filter { it.anchorId != VOICE_CALL_ANCHOR_START }
            .partition { it.anchorId != null && it.anchorId in ids }
    return ArrangedVoiceCallRows(
        leading = leading,
        byMessage = anchored.groupBy { it.anchorId.orEmpty() },
        end = end,
    )
}

private val NoVoiceCallRows = ArrangedVoiceCallRows(emptyList(), emptyMap(), emptyList())
