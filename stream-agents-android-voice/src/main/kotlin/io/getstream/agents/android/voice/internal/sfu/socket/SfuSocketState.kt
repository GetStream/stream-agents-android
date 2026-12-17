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

package io.getstream.agents.android.voice.internal.sfu.socket

import io.getstream.agents.android.voice.internal.sfu.proto.event.JoinResponse
import io.getstream.agents.android.voice.internal.sfu.proto.models.Error as SfuError
import io.getstream.agents.android.voice.internal.sfu.proto.models.WebsocketReconnectStrategy
import java.io.IOException

/** Where one [SfuSocketSession] is. It goes forward only: a session is never opened again. */
internal sealed interface SfuSocketState {
    /** Not connected yet. */
    data object Idle : SfuSocketState

    /** The socket is opening, or open with the join request sent and no answer yet. */
    data object Connecting : SfuSocketState

    /** The SFU answered the join. Health checks run from here. */
    data class Joined(val response: JoinResponse) : SfuSocketState

    /** The socket is closed for good, and [cause] says why. */
    data class Disconnected(val cause: SfuDisconnect) : SfuSocketState
}

/** Why an [SfuSocketSession] ended. */
internal sealed interface SfuDisconnect {
    /** [SfuSocketSession.close] or [SfuSocketSession.leave]. */
    data object ByUs : SfuDisconnect

    /** Nothing came from the SFU, not even a health check answer, for the liveness threshold. */
    data object Unhealthy : SfuDisconnect

    /** The socket opened but the SFU did not answer the join in time. */
    data object JoinTimeout : SfuDisconnect

    /**
     * The connection failed ([error], from OkHttp) or the SFU closed it ([closeCode]). [error] is
     * never logged with its message, which can name the SFU's host.
     */
    data class Transport(val error: Throwable?, val closeCode: Int?) : SfuDisconnect

    /**
     * The SFU sent an `error` event, and with it how the client should come back: a fast reconnect,
     * a rejoin, a migration, or not at all. An unspecified or unknown strategy arrives as
     * `WEBSOCKET_RECONNECT_STRATEGY_UNSPECIFIED`.
     */
    data class Refused(val strategy: WebsocketReconnectStrategy, val error: SfuError?) :
        SfuDisconnect
}

/**
 * What [SfuSocketSession.connect] fails with: the socket ended before the SFU answered the join.
 */
internal class SfuSocketClosed(val disconnect: SfuDisconnect) :
    IOException("The SFU socket closed before the join was answered: ${described(disconnect)}")

/**
 * [disconnect] in a few words for a log line: never a throwable's message, which can name a host.
 */
internal fun described(disconnect: SfuDisconnect): String =
    when (disconnect) {
        SfuDisconnect.ByUs -> "closed here"
        SfuDisconnect.Unhealthy -> "unhealthy"
        SfuDisconnect.JoinTimeout -> "join timed out"
        is SfuDisconnect.Transport ->
            "transport" +
                disconnect.closeCode?.let { ", close code $it" }.orEmpty() +
                disconnect.error?.let { ", ${it.javaClass.simpleName}" }.orEmpty()
        is SfuDisconnect.Refused -> "refused, ${disconnect.strategy}, ${disconnect.error?.code}"
    }
