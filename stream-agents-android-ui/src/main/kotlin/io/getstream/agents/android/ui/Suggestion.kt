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

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * A conversation starter shown as a card: its [title], an optional [description] and [icon], and
 * the [prompt] that picking it puts in the composer, its title unless given. [actionLabel] titles
 * the card's button in the list; without it the card has no button.
 */
@Immutable
public data class Suggestion(
    public val title: String,
    public val description: String? = null,
    public val icon: ImageVector? = null,
    public val prompt: String = title,
    public val actionLabel: String? = null,
)
