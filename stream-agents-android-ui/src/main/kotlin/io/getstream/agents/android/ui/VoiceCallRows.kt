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
 * A call this device had, shown in the message list after the message [anchorId] names. A null
 * [anchorId] shows the row at the end of the list, as does an [anchorId] the list no longer has.
 */
internal data class VoiceCallRow(val record: VoiceCallRecord, val anchorId: String?)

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
 * [messages], and rows not yet placed placed the same way.
 *
 * A row keeps its place once it has one, so later messages go below it. While any message is
 * pending (the person's message on its way, or one that could not be sent), or there are no
 * messages, a row has no place yet and shows at the end; it is placed once that is over, so a
 * message sent during the call sits above it.
 */
internal fun placeNewRecords(
    rows: List<VoiceCallRow>,
    records: List<VoiceCallRecord>,
    messages: List<AIMessage>,
): List<VoiceCallRow> {
    val anchorId = if (messages.any { it.isPending }) null else messages.lastOrNull()?.id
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
 * [rows] by the message they follow among [messages], and the rows shown at the end: those with no
 * place yet and those whose message isn't listed, in order.
 */
internal fun arrangeVoiceCallRows(
    messages: List<AIMessage>,
    rows: List<VoiceCallRow>,
): Pair<Map<String, List<VoiceCallRow>>, List<VoiceCallRow>> {
    if (rows.isEmpty()) return emptyMap<String, List<VoiceCallRow>>() to emptyList()
    val ids = messages.mapTo(HashSet()) { it.id }
    val (anchored, end) = rows.partition { it.anchorId != null && it.anchorId in ids }
    return anchored.groupBy { it.anchorId.orEmpty() } to end
}
