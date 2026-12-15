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

package io.getstream.agents.android.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/**
 * Horizontal scrolling strip of quick-prompt suggestion chips shown above [MessageComposer] before
 * a conversation has started.
 */
@Deprecated(
    message =
        "AgentSessionScreen no longer calls this; suggestions show as cards. Pass List<Suggestion> to AgentSessionScreen.",
    level = DeprecationLevel.WARNING,
)
@Composable
public fun Suggestions(
    suggestions: List<String>,
    onSuggestionClick: (String) -> Unit,
    modifier: Modifier = Modifier,
    chipContent: @Composable (suggestion: String, onClick: () -> Unit) -> Unit =
        { suggestion, onClick ->
            DefaultSuggestionChip(suggestion = suggestion, onClick = onClick)
        },
) {
    if (suggestions.isEmpty()) return

    LazyRow(
        modifier = modifier.fillMaxWidth(),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(items = suggestions, key = { index, text -> "$index:$text" }) { _, suggestion
            ->
            chipContent(suggestion) { onSuggestionClick(suggestion) }
        }
    }
}

@Composable
private fun DefaultSuggestionChip(suggestion: String, onClick: () -> Unit) {
    val containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    val border = remember(outlineColor) { BorderStroke(1.dp, outlineColor) }

    Surface(
        onClick = onClick,
        shape = LocalStreamAIShapes.current.suggestionChip,
        color = containerColor,
        border = border,
    ) {
        Text(
            text = suggestion,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.widthIn(max = 260.dp).padding(horizontal = 14.dp, vertical = 10.dp),
        )
    }
}
