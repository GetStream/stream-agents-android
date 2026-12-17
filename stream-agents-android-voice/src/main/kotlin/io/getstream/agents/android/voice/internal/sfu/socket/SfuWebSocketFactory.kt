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

import io.getstream.android.core.api.model.config.StreamSocketConfig
import io.getstream.android.core.api.socket.StreamWebSocketFactory
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/**
 * Opens the SFU's socket on the app's [http] client. The `ws_endpoint` the join answered with is
 * used as it is, and the only header added is `X-Stream-Client` ([clientHeader]): core's own
 * factory appends `api_key`, the auth type and the client header to the URL, which the SFU neither
 * needs nor wants (it authenticates the join request's token).
 *
 * [clientHeader] is passed here rather than read from [StreamSocketConfig.clientInfoHeader], which
 * can only be built in core's own format.
 */
internal class SfuWebSocketFactory(
    private val http: OkHttpClient,
    private val clientHeader: String,
) : StreamWebSocketFactory {
    override fun create(
        streamSocketConfig: StreamSocketConfig,
        listener: WebSocketListener,
    ): Result<WebSocket> {
        val request =
            try {
                Request.Builder()
                    .url(streamSocketConfig.url.rawValue)
                    .header("X-Stream-Client", clientHeader)
                    .build()
            } catch (_: IllegalArgumentException) {
                // OkHttp's message quotes the URL, and core logs a factory failure's message.
                return Result.failure(IllegalArgumentException("The SFU endpoint is not a URL"))
            }
        return Result.success(http.newWebSocket(request, listener))
    }
}
