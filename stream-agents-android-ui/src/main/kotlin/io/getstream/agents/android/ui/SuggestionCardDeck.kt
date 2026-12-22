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

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/**
 * The starter cards [AgentSessionScreen] shows on an empty conversation, for a screen of your own:
 * a stack under [header], the front card with the next two peeking out beneath it, that opens into
 * a scrolling list of every card in full. The caller keeps [expanded] and changes it when
 * [onExpandedChange] asks.
 *
 * A tap on the front card asks to expand; a lone card is picked on tap instead. While [expanded], a
 * tap on a card or on its button (shown when it has a [Suggestion.actionLabel]) calls
 * [onSuggestionClick]; the list stays open, so collapse it there if the pick should close it. Back
 * asks to collapse while [expanded]. The header fades out while [expanded].
 *
 * While [composing], the cards fade out and ignore taps; [header] stays. Expanded and composing, it
 * shows nothing yet Back still collapses it, so collapse the deck when composing starts. Draws
 * nothing, and handles no Back, for an empty list; [expanded] is left as it is, so a list that
 * comes back shows open.
 *
 * Fills the space it is given and centres the stack in it, so give it a bounded height: it scrolls
 * itself, and inside a parent that scrolls vertically it cannot be measured.
 */
@Composable
public fun SuggestionCardDeck(
    suggestions: List<Suggestion>,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onSuggestionClick: (Suggestion) -> Unit,
    modifier: Modifier = Modifier,
    composing: Boolean = false,
    header: @Composable () -> Unit = {},
) {
    SuggestionStack(
        suggestions = suggestions,
        open = expanded,
        picked = null,
        composerInUse = composing,
        onOpen = { onExpandedChange(true) },
        onPick = { index -> suggestions.getOrNull(index)?.let(onSuggestionClick) },
        onClose = { onExpandedChange(false) },
        modifier = modifier,
        header = header,
    )
}
