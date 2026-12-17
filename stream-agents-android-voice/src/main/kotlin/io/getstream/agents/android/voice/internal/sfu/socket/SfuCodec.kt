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

import io.getstream.agents.android.voice.internal.sfu.proto.event.SfuEvent
import io.getstream.agents.android.voice.internal.sfu.proto.event.SfuRequest
import okio.ByteString

/** The SFU socket's binary frames: one protobuf `SfuRequest` out, one `SfuEvent` in. */
internal object SfuCodec {
    fun encode(r: SfuRequest): ByteArray = SfuRequest.ADAPTER.encode(r)

    /**
     * The event [b] holds, or null when it is not one this client can read: bytes that are not an
     * `SfuEvent`, or an event whose payload is a kind added after these protos were copied (it
     * decodes with no known field set). Neither is fatal; the frame is skipped.
     */
    fun decode(b: ByteString): SfuEvent? {
        val event =
            try {
                SfuEvent.ADAPTER.decode(b)
            } catch (_: Exception) {
                // Wire throws IOException (ProtocolException) or IllegalStateException on bytes
                // that are not an SfuEvent. Decoding never suspends, so no cancellation is lost.
                return null
            }
        return event.takeUnless { it.copy(unknownFields = ByteString.EMPTY) == EMPTY }
    }

    private val EMPTY = SfuEvent()
}
