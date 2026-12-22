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

package io.getstream.agents.androidassistant

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Luggage
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.getstream.agents.android.openui.rendering.ProvideOpenUITheme
import io.getstream.agents.android.ui.AgentSessionComponentFactory
import io.getstream.agents.android.ui.AgentSessionScreen
import io.getstream.agents.android.ui.EmptyContentParams
import io.getstream.agents.android.ui.MessageComposer
import io.getstream.agents.android.ui.MessageComposerParams
import io.getstream.agents.android.ui.Suggestion
import io.getstream.agents.android.ui.TopBarParams
import java.util.Calendar

private val starters =
    listOf(
        Suggestion(
            title = "Review my day",
            description = "See what's on your calendar today.",
            icon = Icons.Outlined.CalendarToday,
            prompt = "What's on my calendar today?",
            actionLabel = "Show my day",
        ),
        Suggestion(
            title = "Set a reminder",
            description = "Get a nudge to call mum at 6pm.",
            icon = Icons.Outlined.Alarm,
            prompt = "Remind me to call mum at 6pm",
            actionLabel = "Remind me",
        ),
        Suggestion(
            title = "Plan a weekend",
            description = "Two days in Lisbon, sorted.",
            icon = Icons.Outlined.Luggage,
            prompt = "Plan a weekend in Lisbon",
            actionLabel = "Plan it",
        ),
        Suggestion(
            title = "Dinner ideas",
            description = "Something to cook tonight.",
            icon = Icons.Outlined.Restaurant,
            prompt = "What should I cook tonight?",
            actionLabel = "Get ideas",
        ),
    )

/**
 * One conversation, on the SDK's [AgentSessionScreen]: the top bar with [title] and the way into
 * the conversations ([onOpenDrawer]), the messages, the suggestions before anything is said, and
 * the composer with the way into voice mode beside it. A reply's generated UI is drawn in the
 * brand's OpenUI theme by the conversation's host.
 */
@Composable
fun ChatScreen(
    viewModel: ChatViewModel,
    title: String,
    onOpenDrawer: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.conversation.collectAsStateWithLifecycle()
    val failure by viewModel.failure.collectAsStateWithLifecycle()
    val brand by viewModel.brand.collectAsStateWithLifecycle()
    val isIncognito by viewModel.isIncognito.collectAsStateWithLifecycle()
    val selected by viewModel.selected.collectAsStateWithLifecycle()
    val signIn = LocalSignIn.current
    DisposableEffect(viewModel, signIn) {
        viewModel.signIn = signIn
        onDispose { if (viewModel.signIn === signIn) viewModel.signIn = null }
    }
    val components =
        remember(viewModel, isIncognito, failure, title, selected, onOpenDrawer) {
            AssistantComponents(
                viewModel = viewModel,
                isIncognito = isIncognito,
                failure = failure,
                title = title,
                // Only a new chat can be incognito: one in the list is kept already.
                canGoIncognito = selected == null,
                onOpenDrawer = onOpenDrawer,
            )
        }

    ProvideOpenUITheme(brand.openUITheme()) {
        AgentSessionScreen(
            state = state,
            modifier = modifier.fillMaxSize(),
            suggestions = starters,
            componentFactory = components,
            // The top bar keeps clear of the status bar, and the screen of the keyboard and the
            // navigation bar, themselves; the content only steps aside from a side cutout.
            contentWindowInsets = WindowInsets.displayCutout.only(WindowInsetsSides.Horizontal),
            ui = viewModel.uiHost,
        )
    }
}

/**
 * The SDK's views, with Juno's top bar and welcome, and the way into voice mode beside the
 * composer.
 */
private class AssistantComponents(
    private val viewModel: ChatViewModel,
    private val isIncognito: Boolean,
    private val failure: Failure?,
    private val title: String,
    private val canGoIncognito: Boolean,
    private val onOpenDrawer: () -> Unit,
) : AgentSessionComponentFactory {
    /** The menu into the conversations turns into a close button while the suggestions are open. */
    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    override fun TopBar(params: TopBarParams) {
        CenterAlignedTopAppBar(
            title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = {
                val onCloseSuggestions = params.onCloseSuggestions
                if (onCloseSuggestions != null) {
                    IconButton(onClick = onCloseSuggestions) {
                        Icon(Icons.Outlined.Close, contentDescription = "Close suggestions")
                    }
                } else {
                    IconButton(onClick = onOpenDrawer) {
                        Icon(Icons.Outlined.Menu, contentDescription = "Conversations")
                    }
                }
            },
            actions = {
                if (canGoIncognito) {
                    IconToggleButton(
                        checked = isIncognito,
                        onCheckedChange = { viewModel.toggleIncognito() },
                        modifier = Modifier.semantics { contentDescription = "Incognito chat" },
                    ) {
                        Icon(
                            if (isIncognito) Icons.Filled.VisibilityOff
                            else Icons.Outlined.VisibilityOff,
                            contentDescription = null,
                        )
                    }
                }
            },
        )
    }

    @Composable
    override fun EmptyContent(params: EmptyContentParams) {
        Column(params.modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Welcome(isIncognito)
        }
    }

    @Composable
    override fun MessageComposer(params: MessageComposerParams) {
        val isOffline by params.state.isOffline.collectAsStateWithLifecycle()
        Column(params.modifier.fillMaxWidth()) {
            failure?.let {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier =
                        Modifier.padding(horizontal = 16.dp).align(Alignment.CenterHorizontally),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(start = 12.dp),
                    ) {
                        // Offline, the screen's own banner offers to try again.
                        val offers = it.remedy == Failure.Remedy.Dismiss || !isOffline
                        Text(
                            it.text,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier =
                                Modifier.weight(1f, fill = false)
                                    .padding(end = if (offers) 0.dp else 12.dp)
                                    .padding(vertical = 6.dp),
                        )
                        // A stopped session is carried on, with the question it could not
                        // take, and an incognito one makes way for a new chat; a setting the
                        // backend refused has nothing to try again.
                        if (offers) {
                            when (it.remedy) {
                                Failure.Remedy.TryAgain ->
                                    TextButton(onClick = params.state::retry) { Text("Try again") }
                                Failure.Remedy.NewChat ->
                                    TextButton(
                                        onClick = { viewModel.show(null, incognito = true) }
                                    ) {
                                        Text("New chat")
                                    }
                                Failure.Remedy.Dismiss ->
                                    TextButton(onClick = viewModel::dismissFailure) {
                                        Text("Dismiss")
                                    }
                            }
                        }
                    }
                }
            }
            MessageComposer(
                state = params.state,
                trailingActions = { TalkButton(onClick = viewModel::talk) },
            )
        }
    }
}

/** A 32 dp filled circle into voice mode, with a 48 dp touch target. */
@Composable
private fun TalkButton(onClick: () -> Unit) {
    Box(modifier = Modifier.size(32.dp), contentAlignment = Alignment.Center) {
        Surface(
            onClick = onClick,
            shape = CircleShape,
            color = Color.Transparent,
            modifier = Modifier.requiredSize(48.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Box(
                    modifier =
                        Modifier.size(32.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_talk_waveform),
                        contentDescription = "Talk to Juno",
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

/** What a new conversation shows before anything is said. */
@Composable
private fun Welcome(isIncognito: Boolean, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            if (isIncognito) Icons.Outlined.VisibilityOff else Icons.Outlined.AutoAwesome,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(44.dp),
        )
        Text(
            if (isIncognito) "Incognito chat" else greeting(),
            style = MaterialTheme.typography.titleLarge,
        )
        Text(
            if (isIncognito) {
                "This chat won't be saved or listed, and Juno won't remember anything from it."
            } else {
                "Ask me anything, show me a photo, or tap the waveform to talk."
            },
            style = MaterialTheme.typography.bodyMedium,
            // Stream's tertiary text colour, which StreamAITheme gives the scheme's secondary role.
            color = MaterialTheme.colorScheme.secondary,
            textAlign = TextAlign.Center,
        )
    }
}

private fun greeting(): String {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val part = if (hour < 12) "morning" else if (hour < 18) "afternoon" else "evening"
    return "Good $part, ${Assistant.user.name}"
}
