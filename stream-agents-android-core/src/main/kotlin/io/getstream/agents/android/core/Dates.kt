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

package io.getstream.agents.android.core

import kotlin.time.Instant

/**
 * Reads a timestamp the router wrote.
 *
 * Go's `time.Time` marshals to RFC 3339 with however many fractional digits the value needs and
 * none when it needs none, so one is `...:50.89279Z` and the next `...:50Z`. The generated models
 * keep them as strings so that reading them is decided here, once.
 */
internal fun instant(value: String): Instant =
    try {
        Instant.parse(value)
    } catch (e: IllegalArgumentException) {
        throw AgentsException.Unreadable("$value is not a timestamp", e)
    }

internal fun instantOrNull(value: String?): Instant? =
    if (value.isNullOrEmpty()) null else instant(value)
