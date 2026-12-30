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
import java.io.IOException
import java.net.HttpURLConnection.HTTP_INTERNAL_ERROR

/** Asks Stream Video's coordinator for an SFU to join a call on. */
@InternalAgentsApi
public interface CoordinatorJoin {
    /**
     * Joins [callType]:[callId], creating it first when [create], as the coordinator socket's
     * [connectionId] when there is one. Avoid [migratingFrom] when changing edges.
     *
     * @throws SfuJoinException when the coordinator refused or could not be reached.
     */
    public suspend fun join(
        callType: String,
        callId: String,
        create: Boolean,
        connectionId: String?,
        migratingFrom: String? = null,
    ): JoinCredentials
}

/**
 * A join the coordinator refused ([httpStatus], and Stream's error [code] when the answer carried
 * one), an answer that could not be read, or no answer at all ([cause]). The message names no host,
 * URL or token.
 */
@InternalAgentsApi
public class SfuJoinException(
    public val httpStatus: Int?,
    public val code: Int?,
    message: String,
    cause: Throwable? = null,
    public val isRetryable: Boolean = httpStatus == null || httpStatus >= HTTP_INTERNAL_ERROR,
) : IOException(message, cause)

/** A join the SFU gave up on because it is draining: the next one avoids [edge]. */
@InternalAgentsApi
public class DrainingEdgeException(public val edge: String, cause: IOException) :
    IOException("The SFU is draining", cause)
