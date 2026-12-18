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

import io.getstream.agents.android.voice.internal.sfu.proto.models.WebsocketReconnectStrategy
import io.getstream.agents.android.voice.internal.sfu.socket.SfuDisconnect

/**
 * How a call comes back after losing the SFU: a fast reconnect to the same SFU as the same session,
 * or, when those keep failing or the SFU says so, a rejoin, which is the caller's to make. An SFU
 * that says not to reconnect ends the call for this device. Pure: the time is passed in, so the
 * same answers come for the same inputs.
 *
 * Not thread-safe; [SfuCall] uses it from its serial loop only.
 */
internal class Reconnector {
    /** What to do next. */
    enum class Decision {
        /** Open a new socket to the same SFU, as the same session, and restart ICE. */
        Fast,

        /** Give up on this SFU session: leave, and join the call again. */
        Rejoin,

        /** The SFU wants this device off the call: leave, and do not join it again. */
        End,
    }

    /** When the fast reconnects that failed did, oldest first, within [WINDOW_MS] of the last. */
    private val failures = ArrayDeque<Long>()

    /** How many reconnects were tried, for `reconnect_details.reconnect_attempt`. */
    var attempts: Int = 0
        private set

    /**
     * What to do about a socket that ended for [cause]: nothing for one this side closed, a rejoin
     * when the SFU asked for one or for a migration, the end of the call for this device when it
     * asked for no reconnect at all, else a fast reconnect. An unspecified strategy is taken as a
     * fast one.
     */
    fun onDisconnect(cause: SfuDisconnect): Decision? =
        when (cause) {
            SfuDisconnect.ByUs -> null
            is SfuDisconnect.Refused ->
                when (cause.strategy) {
                    WebsocketReconnectStrategy.WEBSOCKET_RECONNECT_STRATEGY_REJOIN,
                    WebsocketReconnectStrategy.WEBSOCKET_RECONNECT_STRATEGY_MIGRATE ->
                        Decision.Rejoin
                    WebsocketReconnectStrategy.WEBSOCKET_RECONNECT_STRATEGY_DISCONNECT ->
                        Decision.End
                    else -> Decision.Fast
                }
            SfuDisconnect.Unhealthy,
            SfuDisconnect.JoinTimeout,
            is SfuDisconnect.Transport -> Decision.Fast
        }

    /** Counts a fast reconnect starting, and returns its attempt number, from 1. */
    fun started(): Int = ++attempts

    /**
     * Records a fast reconnect that failed at [nowMs]: a rejoin once [MAX_FAILURES] failed within
     * [WINDOW_MS], else another fast reconnect, after [waitMs].
     */
    fun failed(nowMs: Long): Decision {
        failures.addLast(nowMs)
        while (failures.isNotEmpty() && nowMs - failures.first() > WINDOW_MS) failures.removeFirst()
        return if (failures.size >= MAX_FAILURES) Decision.Rejoin else Decision.Fast
    }

    /**
     * How long to wait before the next fast reconnect: 2 s after the first failure in the window,
     * then twice as long, at most 8 s. Long enough that a short loss of the network, such as a
     * handover, is over before the last try.
     */
    fun waitMs(): Long =
        (FIRST_WAIT_MS shl (failures.size - 1).coerceIn(0, 2)).coerceAtMost(LONGEST_WAIT_MS)

    companion object {
        const val MAX_FAILURES: Int = 3
        const val WINDOW_MS: Long = 30_000
        const val FIRST_WAIT_MS: Long = 2_000
        const val LONGEST_WAIT_MS: Long = 8_000
    }
}
