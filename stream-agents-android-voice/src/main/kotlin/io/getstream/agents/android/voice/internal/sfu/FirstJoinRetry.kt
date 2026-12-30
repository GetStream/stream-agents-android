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

package io.getstream.agents.android.voice.internal.sfu

import android.os.SystemClock
import android.util.Log
import io.getstream.agents.android.voice.internal.sfu.coordinator.SfuJoinException
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.withTimeout

/** How often a first join is tried, as Stream Video tries a join three times. */
internal const val FIRST_JOIN_TRIES: Int = 3

/** How long a first join may take with its tries and its waits, as Stream Video's. */
internal const val FIRST_JOIN_LIMIT_MS: Long = 30_000

/** How long after the first failed try of a join the second starts, and the third. */
internal const val SECOND_TRY_WAIT_MS: Long = 500
internal const val THIRD_TRY_WAIT_MS: Long = 2_000

/**
 * Runs [join] for a call whose transport joins only once, again when it got no answer:
 * [FIRST_JOIN_TRIES] times in all, within [FIRST_JOIN_LIMIT_MS]. It waits for a network first, and
 * a try that failed with none is not counted. A refusal, or a try that could not let go of what it
 * joined, is thrown at once. A try an edge turned away because it is draining names that edge to
 * the next one.
 *
 * Each [join] leaves what it joined before it throws, and returns quietly when the call was left
 * meanwhile. Once [stopped] is true a wait ends and this returns, with nothing joined.
 */
internal suspend fun retryFirstJoin(
    network: NetworkSignal,
    stopped: Flow<Boolean>,
    nowMs: () -> Long = SystemClock::elapsedRealtime,
    join: suspend (migratingFrom: String?) -> Unit,
) {
    val startedAt = nowMs()
    fun left() = FIRST_JOIN_LIMIT_MS - (nowMs() - startedAt)
    var tries = 0
    var last: Exception? = null
    var edge: String? = null
    while (true) {
        val online = stopped.unlessTrue { network.awaitOnline(left()) } ?: return
        if (!online) throw last ?: SfuJoinException(null, null, "the device had no network")
        val failure =
            try {
                // Caught inside, so the failure is the one thrown, with what it suppressed.
                withTimeout(left()) {
                    try {
                        join(edge)
                        null
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        e
                    }
                }
            } catch (e: TimeoutCancellationException) {
                currentCoroutineContext().ensureActive()
                throw last ?: SfuJoinException(null, null, "the join had no answer", e)
            } ?: return
        if (!failure.isForWantOfAnAnswer()) throw failure
        last = failure
        edge = (failure as? DrainingEdgeException)?.edge ?: edge
        if (network.isOnline() && ++tries >= FIRST_JOIN_TRIES) throw failure
        Log.w("StreamAgents", "The join had no answer (${failure.javaClass.simpleName}); again.")
        val wait = if (tries <= 1) SECOND_TRY_WAIT_MS else THIRD_TRY_WAIT_MS
        if (wait >= left()) throw failure
        stopped.unlessTrue { delay(wait) } ?: return
    }
}

private fun Exception.isForWantOfAnAnswer(): Boolean =
    when {
        // What it joined may still hold the microphone.
        suppressed.isNotEmpty() -> false
        this is SfuJoinException -> isRetryable
        else -> this is IOException
    }

/** What [wait] returns, or null once this is true, which ends the wait. */
internal suspend fun <T : Any> Flow<Boolean>.unlessTrue(wait: suspend () -> T): T? =
    merge<T?>(flow { emit(wait()) }, filter { it }.map { null }).first()
