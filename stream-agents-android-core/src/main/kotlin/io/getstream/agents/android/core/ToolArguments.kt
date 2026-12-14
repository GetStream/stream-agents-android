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

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/**
 * A call's arguments as JSON text, from the `arguments` of its step as Stream Chat read it: an
 * object or a list written back as JSON in the order read, a string as it is, or null when there
 * are none.
 */
@InternalAgentsApi
public fun toolArgumentsJson(value: Any?): String? =
    when (value) {
        is String -> value.takeIf { it.isNotBlank() }
        is JsonElement,
        is Map<*, *>,
        is List<*> -> value.asJson(sortKeys = false).toString()
        else -> null
    }

/**
 * A call's [arguments] as a person reads them before allowing it: JSON indented two spaces, or
 * null when there are none (nothing, `null`, or an empty object or list). Text that is not JSON is
 * shown as it is.
 */
@InternalAgentsApi
public fun toolArgumentsText(arguments: String?): String? {
    if (arguments.isNullOrBlank()) return null
    val parsed =
        try {
            Json.parseToJsonElement(arguments)
        } catch (_: IllegalArgumentException) {
            return arguments
        }
    return when {
        parsed is JsonNull -> null
        parsed is JsonObject && parsed.isEmpty() -> null
        parsed is JsonArray && parsed.isEmpty() -> null
        else -> shown.encodeToString(JsonElement.serializer(), parsed)
    }
}

/**
 * Whether a call's arguments, as [toolArgumentsText] shows them, are long enough that a card starts
 * with them folded away: over [LONG_ARGUMENTS_CHARS] characters or [LONG_ARGUMENTS_LINES] lines.
 */
@InternalAgentsApi
public fun isLongToolArguments(text: String): Boolean =
    text.length > LONG_ARGUMENTS_CHARS || text.lines().size > LONG_ARGUMENTS_LINES

private const val LONG_ARGUMENTS_CHARS = 280
private const val LONG_ARGUMENTS_LINES = 6

@OptIn(ExperimentalSerializationApi::class)
private val shown = Json {
    prettyPrint = true
    prettyPrintIndent = "  "
}
