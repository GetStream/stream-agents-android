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

package io.getstream.agents.android.voice.internal.sfu.twirp

import io.getstream.agents.android.voice.internal.sfu.proto.models.Error as SfuError
import io.getstream.agents.android.voice.internal.sfu.proto.models.ErrorCode
import java.io.IOException

/**
 * A signalling call that failed, after any attempts again.
 *
 * Which of the three it was is kept apart: [error] is the SFU's own, in an answer it sent;
 * [httpStatus] alone is a status with no answer (Twirp's JSON error body is not read); neither, with
 * a [cause], is a connection lost before an answer came. The message names the call and what
 * failed, never a host, a URL or the token.
 */
internal class SfuSignalException(
    val rpc: String,
    val httpStatus: Int?,
    val error: SfuError?,
    cause: Throwable? = null,
) : IOException(describe(rpc, httpStatus, error, cause), cause) {

    /** Whether the SFU's session for this device is gone: a socket reconnect or rejoin is due. */
    val isSessionFatal: Boolean
        get() = error?.isSessionFatal == true
}

/**
 * The SFU errors no attempt again on the same session can get past: the session needs a new socket
 * (signal lost) or a new join.
 */
internal val SfuError.isSessionFatal: Boolean
    get() =
        when (code) {
            ErrorCode.ERROR_CODE_PARTICIPANT_NOT_FOUND,
            ErrorCode.ERROR_CODE_PARTICIPANT_SIGNAL_LOST,
            ErrorCode.ERROR_CODE_PARTICIPANT_MEDIA_TRANSPORT_FAILURE,
            ErrorCode.ERROR_CODE_PARTICIPANT_RECONNECT_FAILED,
            ErrorCode.ERROR_CODE_CALL_NOT_FOUND -> true
            else -> false
        }

private fun describe(rpc: String, httpStatus: Int?, error: SfuError?, cause: Throwable?): String =
    when {
        error != null -> "$rpc: ${error.code.name}"
        httpStatus != null && cause != null -> "$rpc: unreadable answer (HTTP $httpStatus)"
        httpStatus != null -> "$rpc: HTTP $httpStatus"
        cause != null -> "$rpc: connection failed (${named(cause.javaClass)})"
        else -> "$rpc: failed"
    }

/** The type's name, or for an anonymous class the nearest type it extends that has one. */
private fun named(type: Class<*>): String {
    var named: Class<*> = type
    while (named.simpleName.isEmpty()) named = named.superclass ?: return type.name
    return named.simpleName
}
