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

package io.getstream.agents.android.voice.internal.sfu.rtc

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** One ICE candidate, as WebRTC's `IceCandidate` holds it. */
internal data class IceCandidateInit(
    val sdpMid: String?,
    val sdpMLineIndex: Int,
    val candidate: String,
)

/**
 * The JSON the SFU carries a candidate in (`ICETrickle.ice_candidate`), the browser's
 * `RTCIceCandidateInit`: `{"candidate", "sdpMid", "sdpMLineIndex", "usernameFragment"}`.
 */
internal object IceCandidates {
    fun encode(candidate: IceCandidateInit): String =
        buildJsonObject {
                put("candidate", candidate.candidate)
                put("sdpMid", candidate.sdpMid)
                put("sdpMLineIndex", candidate.sdpMLineIndex)
                put("usernameFragment", "")
            }
            .toString()

    /**
     * The candidate in [json], or null when it is not one: not JSON, no candidate line, or neither
     * a mid nor an m-line index to place it by. An empty candidate (the end of a generation) is
     * null too; WebRTC needs nothing for it.
     */
    fun decode(json: String): IceCandidateInit? {
        val obj =
            runCatching { Json.parseToJsonElement(json) }.getOrNull() as? JsonObject ?: return null
        val candidate = obj.string("candidate")?.takeIf { it.isNotEmpty() } ?: return null
        val mid = obj.string("sdpMid")
        val index = (obj["sdpMLineIndex"] as? JsonPrimitive)?.intOrNull
        if (mid == null && index == null) return null
        return IceCandidateInit(sdpMid = mid, sdpMLineIndex = index ?: 0, candidate = candidate)
    }

    private fun JsonObject.string(key: String): String? {
        val value = this[key] ?: return null
        if (value is JsonNull) return null
        val primitive = value as? JsonPrimitive ?: return null
        return if (primitive.isString) primitive.content else null
    }
}
