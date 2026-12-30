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

package io.getstream.agents.android.voice.transport

import io.getstream.agents.android.core.InternalAgentsApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A STUN or TURN server the coordinator hands out with a join. */
@InternalAgentsApi
public data class IceServerDto(
    public val urls: List<String>,
    public val username: String,
    public val password: String,
) {
    /** The URLs and the user name, never the password: it is a credential for the TURN server. */
    override fun toString(): String =
        "IceServerDto(urls=$urls, username=$username, password=$REDACTED)"
}

/**
 * What the coordinator's join answers with: the SFU to connect to, its token and the ICE servers.
 * Everything else in the answer (the call, its members, its settings) is left unread.
 */
@InternalAgentsApi
public class JoinCredentials(
    public val sfuUrl: String,
    public val wsEndpoint: String,
    public val edgeName: String,
    public val token: String,
    public val iceServers: List<IceServerDto>,
) {
    /** Every field but the token, which is shown as `[redacted]`. */
    override fun toString(): String =
        "JoinCredentials(sfuUrl=$sfuUrl, wsEndpoint=$wsEndpoint, edgeName=$edgeName, " +
            "token=$REDACTED, iceServers=$iceServers)"

    internal companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /**
         * Reads `credentials{token, ice_servers, server{url, ws_endpoint, edge_name}}` from a
         * join's answer, ignoring every other key, or null when one of those is missing or not what
         * it should be. `ice_servers` may be absent or empty; a server in it with no URL is
         * skipped.
         */
        fun parse(body: String): JoinCredentials? {
            val root = runCatching { json.parseToJsonElement(body) }.getOrNull() as? JsonObject
            val credentials = root?.obj("credentials") ?: return null
            val server = credentials.obj("server") ?: return null
            val token = credentials.str("token")?.takeIf { it.isNotEmpty() } ?: return null
            val url = server.str("url")?.takeIf { it.isNotEmpty() } ?: return null
            val ws = server.str("ws_endpoint")?.takeIf { it.isNotEmpty() } ?: return null
            val ice =
                (credentials["ice_servers"] as? JsonArray).orEmpty().mapNotNull { element ->
                    val entry = element as? JsonObject ?: return@mapNotNull null
                    val urls =
                        (entry["urls"] as? JsonArray).orEmpty().mapNotNull {
                            (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content
                        }
                    if (urls.isEmpty()) return@mapNotNull null
                    IceServerDto(
                        urls,
                        entry.str("username").orEmpty(),
                        entry.str("password").orEmpty(),
                    )
                }
            return JoinCredentials(
                sfuUrl = url,
                wsEndpoint = ws,
                edgeName = server.str("edge_name").orEmpty(),
                token = token,
                iceServers = ice,
            )
        }

        private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject

        private fun JsonObject.str(key: String): String? =
            (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    }
}

/** What a credential is shown as where it is held but must not be printed. */
internal const val REDACTED: String = "[redacted]"
