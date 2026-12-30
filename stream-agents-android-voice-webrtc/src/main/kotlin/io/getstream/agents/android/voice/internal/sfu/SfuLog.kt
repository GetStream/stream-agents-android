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

import android.util.Log
import io.getstream.android.core.api.log.StreamLogger
import io.getstream.android.core.api.log.StreamLoggerProvider

/**
 * What the SFU client and the Stream core pieces under it log, as this SDK's logcat lines: a
 * warning or an error only. Below a warning core writes every frame the socket carries, and the
 * first frame out is the join request, which holds the SFU token, so nothing below one is even put
 * into words. A throwable is written as its type alone: its stack trace and its message can name
 * the SFU's host.
 */
internal object SfuLog : StreamLoggerProvider {
    private const val TAG = "StreamAgents"

    override fun taggedLogger(tag: String): StreamLogger =
        object : StreamLogger {
            override fun log(
                level: StreamLogger.LogLevel,
                throwable: Throwable?,
                message: () -> String,
            ) {
                if (level.level < StreamLogger.LogLevel.Warning.level) return
                Log.w(TAG, "SFU: " + message() + throwable?.let { " (${named(it)})" }.orEmpty())
            }
        }

    /** [error]'s type, or for an anonymous class the nearest type it extends that has a name. */
    private fun named(error: Throwable): String =
        generateSequence<Class<*>>(error.javaClass) { it.superclass }
            .map { it.simpleName }
            .firstOrNull { it.isNotEmpty() } ?: "an exception"
}
