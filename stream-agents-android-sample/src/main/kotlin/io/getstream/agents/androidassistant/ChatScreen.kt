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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.getstream.agents.android.openui.rendering.ProvideOpenUITheme
import io.getstream.agents.android.ui.AgentSessionComponentFactory
import io.getstream.agents.android.ui.AgentSessionScreen
import io.getstream.agents.android.ui.EmptyContentParams
import io.getstream.agents.android.ui.MessageComposer
import io.getstream.agents.android.ui.MessageComposerParams
import java.util.Calendar

private val starters =
    listOf(
        "What's on my calendar today?",
        "Remind me to call mum at 6pm",
        "Plan a weekend in Lisbon",
        "What should I cook tonight?",
    )

/**
 * One conversation, on the SDK's [AgentSessionScreen]: the messages, the suggestions before
 * anything is said, and the composer with the way into voice mode beside it. A reply's generated UI
 * is drawn in the brand's OpenUI theme by the conversation's host.
 */
@Composable
fun ChatScreen(viewModel: ChatViewModel, modifier: Modifier = Modifier) {
    val state by viewModel.conversation.collectAsStateWithLifecycle()
    val failure by viewModel.failure.collectAsStateWithLifecycle()
    val brand by viewModel.brand.collectAsStateWithLifecycle()
    val isIncognito by viewModel.isIncognito.collectAsStateWithLifecycle()
    val signIn = LocalSignIn.current
    DisposableEffect(viewModel, signIn) {
        viewModel.signIn = signIn
        onDispose { if (viewModel.signIn === signIn) viewModel.signIn = null }
    }
    val components =
        remember(viewModel, isIncognito, failure) {
            AssistantComponents(viewModel, isIncognito, failure)
        }

    ProvideOpenUITheme(brand.openUITheme()) {
        AgentSessionScreen(
            state = state,
            modifier = modifier.fillMaxSize(),
            suggestions = starters,
            componentFactory = components,
            // The app's own top bar sits above, and the screen keeps clear of the keyboard and
            // the navigation bar itself.
            contentWindowInsets = WindowInsets(0),
            ui = viewModel.uiHost,
        )
    }
}

/** The SDK's views, with Juno's welcome and the way into voice mode beside the composer. */
private class AssistantComponents(
    private val viewModel: ChatViewModel,
    private val isIncognito: Boolean,
    private val failure: String?,
) : AgentSessionComponentFactory {
    @Composable
    override fun EmptyContent(params: EmptyContentParams) {
        Column(params.modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
            Welcome(isIncognito, Modifier.align(Alignment.CenterHorizontally))
        }
    }

    @Composable
    override fun MessageComposer(params: MessageComposerParams) {
        Column(params.modifier.fillMaxWidth()) {
            failure?.let {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier =
                        Modifier.padding(horizontal = 16.dp).align(Alignment.CenterHorizontally),
                ) {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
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
        modifier = modifier.padding(32.dp),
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
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private fun greeting(): String {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val part = if (hour < 12) "morning" else if (hour < 18) "afternoon" else "evening"
    return "Good $part, ${Assistant.user.name}"
}
