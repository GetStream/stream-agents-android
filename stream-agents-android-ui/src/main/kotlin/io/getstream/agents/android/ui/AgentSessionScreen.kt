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

@file:OptIn(InternalAgentsApi::class)

package io.getstream.agents.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.getstream.agents.android.core.InternalAgentsApi
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * Drop-in, edge-to-edge AI chat screen backed by [AgentSessionState], [MessageList], and
 * [MessageComposer].
 *
 * Handles connection loading/retry states, `WindowInsets.safeDrawing`, `imePadding()`, and
 * `navigationBarsPadding()` out of the box. Every piece of the screen (top bar, empty, connecting,
 * and connection-failed states, offline banner, footer, message list, composer, and each message)
 * comes from [componentFactory], or [LocalAgentSessionComponentFactory] when it is `null`; override
 * the [AgentSessionComponentFactory] methods you want to replace.
 *
 * [suggestions] show while the conversation is empty, as a stack of cards under the empty content.
 * A tap on the stack opens the list of them all; picking one puts its prompt in the composer and
 * focuses it, to send as it is or change first. While the list is open, [TopBarParams] carries
 * `onCloseSuggestions`, and Back closes it.
 *
 * With [ui], a reply shows the UI the agent wrote for it in place of its text, drawn by the host's
 * renderers, and grows as the agent writes it: the screen gives the host every message. The
 * factory's [MessageList] uses it too. Keep one host for as long as the conversation shows, and
 * send what the person does in it with `state.createResponse(action.label, uiAction =
 * action.json)`.
 *
 * With [onReturnToCall], the factory's [AgentSessionComponentFactory.VoiceCallBar] shows under the
 * top bar while this device is on a call on the conversation (`session.activeCall`), and a tap on
 * it calls [onReturnToCall]. The conversation starts below the bar.
 */
@JvmName("AgentSessionScreen")
@Composable
public fun AgentSessionScreen(
    state: AgentSessionState,
    modifier: Modifier = Modifier,
    showToolCalls: Boolean = true,
    suggestions: List<Suggestion> = emptyList(),
    componentFactory: AgentSessionComponentFactory? = null,
    contentWindowInsets: WindowInsets = WindowInsets.safeDrawing,
    containerColor: Color = MaterialTheme.colorScheme.background,
    ui: AIUIHost? = null,
    onReturnToCall: (() -> Unit)? = null,
) {
    val connection by state.connection.collectAsStateWithLifecycle()
    val hasMessages by state.hasMessages.collectAsStateWithLifecycle()
    val sessionOffline by state.isOffline.collectAsStateWithLifecycle()
    val deviceOffline by rememberIsDeviceOffline()
    val isOffline = sessionOffline || deviceOffline
    val onRetry = remember(state) { state::retry }
    val activeCall by rememberActiveCall(state)

    val composerLink = remember { ComposerLink() }
    var suggestionsOpen by rememberSaveable { mutableStateOf(false) }
    // The picked card is kept by its title and prompt, so a changed list can't show another one.
    var pickedTitle by rememberSaveable { mutableStateOf<String?>(null) }
    var pickedPrompt by rememberSaveable { mutableStateOf<String?>(null) }
    val showsCallRows by rememberShowsVoiceCallRows(state)
    // A call row in an empty conversation shows in the message list, in place of the cards.
    val showsSuggestions =
        connection is SessionConnectionState.Ready &&
            !hasMessages &&
            !showsCallRows &&
            suggestions.isNotEmpty()
    // Without the cards there's no pick to keep. Leaving Ready before any message also takes the
    // composer and its draft away, so a pick kept across it would mark a card nothing holds.
    LaunchedEffect(showsSuggestions) {
        if (!showsSuggestions) {
            suggestionsOpen = false
            pickedTitle = null
            pickedPrompt = null
        }
    }
    val pickedSuggestion =
        suggestions
            .indexOfFirst { it.title == pickedTitle && it.prompt == pickedPrompt }
            .takeIf { it >= 0 }
    val currentSuggestions by rememberUpdatedState(suggestions)
    val openSuggestions = remember { { suggestionsOpen = true } }
    val pickSuggestion =
        remember(composerLink, state) {
            { index: Int ->
                val suggestion = currentSuggestions[index]
                if (composerLink.hasComposer) {
                    pickedTitle = suggestion.title
                    pickedPrompt = suggestion.prompt
                    suggestionsOpen = true
                    composerLink.fill(suggestion.prompt)
                } else {
                    // A composer of the app's own can't be filled, so the prompt is sent.
                    state.createResponse(suggestion.prompt)
                }
            }
        }
    val closeSuggestions =
        remember(composerLink) {
            {
                suggestionsOpen = false
                pickedPrompt?.let(composerLink::clearIfUnchanged)
                pickedTitle = null
                pickedPrompt = null
            }
        }
    val onCloseSuggestions = if (showsSuggestions && suggestionsOpen) closeSuggestions else null

    CompositionLocalProvider(
        LocalShowToolCalls provides showToolCalls,
        LocalAIUIHost provides ui,
        LocalComposerLink provides composerLink,
    ) {
        WithAgentSessionComponentFactory(componentFactory) {
            val factory = LocalAgentSessionComponentFactory.current
            val showsConversation = showsConversation(connection, hasMessages)
            val composerInsetPx = remember { mutableIntStateOf(0) }
            val composerInset = remember { { composerInsetPx.intValue } }
            Scaffold(
                modifier = modifier,
                containerColor = containerColor,
                contentWindowInsets =
                    contentWindowInsets.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal),
                topBar = {
                    val call = activeCall
                    TopBarWithCallBar(
                        insets = contentWindowInsets,
                        topBar = {
                            factory.TopBar(
                                TopBarParams(
                                    state = state,
                                    hasMessages = hasMessages,
                                    onCloseSuggestions = onCloseSuggestions,
                                )
                            )
                        },
                        callBar =
                            if (onReturnToCall != null && call != null) {
                                {
                                    factory.VoiceCallBar(
                                        VoiceCallBarParams(
                                            call = call,
                                            onClick = onReturnToCall,
                                            modifier =
                                                Modifier.windowInsetsPadding(
                                                        contentWindowInsets.only(
                                                            WindowInsetsSides.Horizontal
                                                        )
                                                    )
                                                    .padding(horizontal = 16.dp),
                                        )
                                    )
                                }
                            } else {
                                null
                            },
                    )
                },
            ) { innerPadding ->
                // The sides step in for the content, but the composer's fade runs edge to edge.
                val layoutDirection = LocalLayoutDirection.current
                val sidePadding =
                    PaddingValues(
                        start = innerPadding.calculateStartPadding(layoutDirection),
                        end = innerPadding.calculateEndPadding(layoutDirection),
                    )
                CompositionLocalProvider(LocalComposerInset provides composerInset) {
                    Box(
                        modifier =
                            Modifier.fillMaxSize().padding(top = innerPadding.calculateTopPadding())
                    ) {
                        Box(
                            modifier =
                                Modifier.fillMaxSize()
                                    .padding(sidePadding)
                                    .then(
                                        if (showsConversation) Modifier
                                        else
                                            Modifier.windowInsetsPadding(
                                                contentWindowInsets.only(WindowInsetsSides.Bottom)
                                            )
                                    ),
                            contentAlignment = Alignment.Center,
                        ) {
                            SessionPhaseContent(
                                connection = connection,
                                isOffline = isOffline,
                                onRetry = onRetry,
                                factory = factory,
                                hasMessages = hasMessages,
                            ) {
                                SessionMessages(
                                    state = state,
                                    showToolCalls = showToolCalls,
                                    isOffline = isOffline,
                                    onRetry = onRetry,
                                    ui = ui,
                                    factory = factory,
                                    suggestions =
                                        if (showsSuggestions) {
                                            { suggestionsModifier ->
                                                SuggestionStack(
                                                    suggestions = suggestions,
                                                    open = suggestionsOpen,
                                                    picked = pickedSuggestion,
                                                    composerInUse = composerLink.isInUse,
                                                    onOpen = openSuggestions,
                                                    onPick = pickSuggestion,
                                                    onClose = closeSuggestions,
                                                    modifier = suggestionsModifier,
                                                    header = {
                                                        SuggestionsHeader(
                                                            state = state,
                                                            showToolCalls = showToolCalls,
                                                            factory = factory,
                                                        )
                                                    },
                                                )
                                            }
                                        } else {
                                            null
                                        },
                                )
                            }
                        }
                        if (showsConversation) {
                            // The composer floats over the conversation, which scrolls on beneath
                            // it and fades out under its gradient.
                            val fadeColor = streamAITokens().backgroundElevation1
                            val fade =
                                if (containerColor.alpha == 0f) Modifier
                                else
                                    Modifier.background(
                                        Brush.verticalGradient(
                                            0f to fadeColor.copy(alpha = 0f),
                                            0.5f to fadeColor,
                                            1f to fadeColor,
                                        )
                                    )
                            Column(
                                modifier =
                                    Modifier.align(Alignment.BottomCenter)
                                        .fillMaxWidth()
                                        .onSizeChanged { composerInsetPx.intValue = it.height }
                                        .then(fade)
                                        .padding(sidePadding)
                                        // The navigation bar adds only what the sides lack.
                                        .consumeWindowInsets(sidePadding)
                                        .navigationBarsPadding()
                                        .imePadding()
                            ) {
                                factory.MessageComposer(MessageComposerParams(state = state))
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * The [factory]'s offline banner while [isOffline], above its message list, which gets [ui], or
 * above [suggestions] in its place when given.
 */
@Composable
internal fun SessionMessages(
    state: AgentSessionState,
    showToolCalls: Boolean,
    isOffline: Boolean,
    onRetry: () -> Unit,
    ui: AIUIHost?,
    factory: AgentSessionComponentFactory,
    suggestions: (@Composable (Modifier) -> Unit)? = null,
) {
    val density = LocalDensity.current
    val composerInset = LocalComposerInset.current
    val contentPadding =
        remember(density, composerInset) { ComposerInsetPadding(density, composerInset) }
    Column(modifier = Modifier.fillMaxSize()) {
        if (isOffline) {
            factory.OfflineBanner(OfflineBannerParams(onRetry = onRetry))
        }
        if (suggestions != null) {
            suggestions(Modifier.weight(1f).fillMaxWidth())
        } else {
            factory.MessageList(
                MessageListParams(
                    state = state,
                    showToolCalls = showToolCalls,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    ui = ui,
                    contentPadding = contentPadding,
                )
            )
        }
    }
}

/** Above the suggestions: the [factory]'s empty content, and its footer while not idle. */
@Composable
private fun SuggestionsHeader(
    state: AgentSessionState,
    showToolCalls: Boolean,
    factory: AgentSessionComponentFactory,
) {
    val status by state.status.collectAsStateWithLifecycle()
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        factory.EmptyContent(EmptyContentParams(state = state))
        if (status != ThinkingStatus.Idle) {
            factory.Footer(FooterParams(state = state, showToolCalls = showToolCalls))
        }
    }
}

/** Kept for binary compatibility with the version without `onReturnToCall`. */
@Deprecated(message = "Kept for binary compatibility.", level = DeprecationLevel.HIDDEN)
@JvmName("AgentSessionScreen")
@Composable
public fun AgentSessionScreen(
    state: AgentSessionState,
    modifier: Modifier = Modifier,
    showToolCalls: Boolean = true,
    suggestions: List<Suggestion> = emptyList(),
    componentFactory: AgentSessionComponentFactory? = null,
    contentWindowInsets: WindowInsets = WindowInsets.safeDrawing,
    containerColor: Color = MaterialTheme.colorScheme.background,
    ui: AIUIHost? = null,
) {
    AgentSessionScreen(
        state = state,
        modifier = modifier,
        showToolCalls = showToolCalls,
        suggestions = suggestions,
        componentFactory = componentFactory,
        contentWindowInsets = contentWindowInsets,
        containerColor = containerColor,
        ui = ui,
        onReturnToCall = null,
    )
}

/**
 * [AgentSessionScreen] with plain prompts for [suggestions], each shown as a card titled with it.
 * To pass none, leave [suggestions] out or pass `emptyList<Suggestion>()`.
 */
@JvmName("AgentSessionScreenWithPrompts")
@Composable
public fun AgentSessionScreen(
    state: AgentSessionState,
    modifier: Modifier = Modifier,
    showToolCalls: Boolean = true,
    suggestions: List<String>,
    componentFactory: AgentSessionComponentFactory? = null,
    contentWindowInsets: WindowInsets = WindowInsets.safeDrawing,
    containerColor: Color = MaterialTheme.colorScheme.background,
    ui: AIUIHost? = null,
    onReturnToCall: (() -> Unit)? = null,
) {
    val cards = remember(suggestions) { suggestions.map { Suggestion(title = it) } }
    AgentSessionScreen(
        state = state,
        modifier = modifier,
        showToolCalls = showToolCalls,
        suggestions = cards,
        componentFactory = componentFactory,
        contentWindowInsets = contentWindowInsets,
        containerColor = containerColor,
        ui = ui,
        onReturnToCall = onReturnToCall,
    )
}

/** Kept for binary compatibility with the version of plain prompts without `onReturnToCall`. */
@Deprecated(message = "Kept for binary compatibility.", level = DeprecationLevel.HIDDEN)
@JvmName("AgentSessionScreenWithPrompts")
@Composable
public fun AgentSessionScreen(
    state: AgentSessionState,
    modifier: Modifier = Modifier,
    showToolCalls: Boolean = true,
    suggestions: List<String>,
    componentFactory: AgentSessionComponentFactory? = null,
    contentWindowInsets: WindowInsets = WindowInsets.safeDrawing,
    containerColor: Color = MaterialTheme.colorScheme.background,
    ui: AIUIHost? = null,
) {
    AgentSessionScreen(
        state = state,
        modifier = modifier,
        showToolCalls = showToolCalls,
        suggestions = suggestions,
        componentFactory = componentFactory,
        contentWindowInsets = contentWindowInsets,
        containerColor = containerColor,
        ui = ui,
        onReturnToCall = null,
    )
}

/** Kept for binary compatibility with the version that took plain prompts by default. */
@Deprecated(message = "Kept for binary compatibility.", level = DeprecationLevel.HIDDEN)
@Composable
public fun AgentSessionScreen(
    state: AgentSessionState,
    modifier: Modifier = Modifier,
    showToolCalls: Boolean = true,
    suggestions: List<String> = emptyList(),
    componentFactory: AgentSessionComponentFactory? = null,
    contentWindowInsets: WindowInsets = WindowInsets.safeDrawing,
    containerColor: Color = MaterialTheme.colorScheme.background,
    ui: AIUIHost? = null,
) {
    AgentSessionScreen(
        state = state,
        modifier = modifier,
        showToolCalls = showToolCalls,
        suggestions = suggestions,
        componentFactory = componentFactory,
        contentWindowInsets = contentWindowInsets,
        containerColor = containerColor,
        ui = ui,
    )
}

/**
 * Whether [state]'s message list shows any call row. False until first read: rows are placed only
 * once the conversation's first messages are in, after the screen first shows.
 */
@Composable
private fun rememberShowsVoiceCallRows(state: AgentSessionState): State<Boolean> {
    val shows =
        remember(state) {
            combine(state.messages, state.voiceCallRows) { messages, rows ->
                    !arrangeVoiceCallRows(messages, rows).isEmpty
                }
                .distinctUntilChanged()
        }
    return shows.collectAsStateWithLifecycle(initialValue = false)
}

/**
 * Whether the conversation and its composer show for [connection]: once connected, and while
 * connecting again with [hasMessages], so the conversation stays in view.
 */
internal fun showsConversation(connection: SessionConnectionState, hasMessages: Boolean): Boolean =
    connection is SessionConnectionState.Ready ||
        (connection is SessionConnectionState.Connecting && hasMessages)

/**
 * Draws the [factory]'s connecting or connection-failed content for [connection], or [ready] once
 * connected. While connecting again with [hasMessages], the connecting content shows over [ready].
 * A failure reads as offline when the device is.
 */
@Composable
internal fun SessionPhaseContent(
    connection: SessionConnectionState,
    isOffline: Boolean,
    onRetry: () -> Unit,
    factory: AgentSessionComponentFactory,
    hasMessages: Boolean = false,
    ready: @Composable () -> Unit,
) {
    if (showsConversation(connection, hasMessages)) {
        // One place for the conversation in both states, so it keeps its scroll as it reconnects.
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            ready()
            if (connection is SessionConnectionState.Connecting) {
                // Centred in the space above the composer floating over the conversation.
                Box(
                    modifier =
                        Modifier.fillMaxSize().composerInsetPadding(LocalComposerInset.current),
                    contentAlignment = Alignment.Center,
                ) {
                    factory.ConnectingContent(ConnectingContentParams())
                }
            }
        }
        return
    }
    when (connection) {
        SessionConnectionState.Connecting -> factory.ConnectingContent(ConnectingContentParams())

        is SessionConnectionState.Failed -> {
            val effectiveFailed =
                remember(connection, isOffline) {
                    if (connection.isOffline || !isOffline) connection
                    else connection.copy(isOffline = true)
                }
            factory.ConnectionFailedContent(
                ConnectionFailedContentParams(failed = effectiveFailed, onRetry = onRetry)
            )
        }

        SessionConnectionState.Ready -> Unit
    }
}

/**
 * The height in pixels of the composer floating over the bottom of the conversation, so the message
 * list keeps its last message clear of it. Read it only while measuring or drawing.
 */
internal val LocalComposerInset = staticCompositionLocalOf<() -> Int> { { 0 } }

/** Padding with the [inset] pixels at the bottom, read only when the padding is. */
private class ComposerInsetPadding(private val density: Density, private val inset: () -> Int) :
    PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = 0.dp

    override fun calculateTopPadding(): Dp = 0.dp

    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = 0.dp

    override fun calculateBottomPadding(): Dp = with(density) { inset().coerceAtLeast(0).toDp() }
}

private val LocalSessionFactoryProvided = staticCompositionLocalOf { false }

@Composable
internal fun WithAgentSessionComponentFactory(
    factory: AgentSessionComponentFactory?,
    content: @Composable () -> Unit,
) {
    val alreadyProvided = LocalSessionFactoryProvided.current
    if (factory == null && alreadyProvided) {
        content()
        return
    }
    val resolved = factory ?: LocalAgentSessionComponentFactory.current
    val baseTypography = MaterialTheme.typography
    val chatTypography = remember(baseTypography) { chatMarkdownTypography(baseTypography) }
    CompositionLocalProvider(
        LocalAgentSessionComponentFactory provides resolved,
        LocalSessionFactoryProvided provides true,
        LocalChatMarkdownTypography provides chatTypography,
        content = content,
    )
}

@Composable
internal fun DefaultConversationFooter(
    state: AgentSessionState,
    showToolCalls: Boolean,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (showToolCalls) {
            PendingThinkingToolCalls(state = state)
        }
        ConversationErrorBanner(state = state)
    }
}

/**
 * Isolated footer section for in-flight tool calls. Only subscribes to the latest message's
 * tool-call IDs (distinct-until-changed) while tool calls are actually active, so plain text
 * streaming triggers zero footer recompositions.
 */
@Composable
private fun PendingThinkingToolCalls(state: AgentSessionState) {
    val activeToolCalls by state.activeToolCalls.collectAsStateWithLifecycle()
    val latestCarriesToolSteps by state.latestCarriesToolSteps.collectAsStateWithLifecycle()
    if (activeToolCalls.isEmpty() || latestCarriesToolSteps) return

    val latestRenderedToolIdsFlow =
        remember(state) { state.messages.map(::latestReplyToolIds).distinctUntilChanged() }
    val latestRenderedToolIds by
        latestRenderedToolIdsFlow.collectAsStateWithLifecycle(initialValue = emptySet())

    val pendingThinkingToolCalls =
        remember(activeToolCalls, latestRenderedToolIds, latestCarriesToolSteps) {
            footerToolCalls(activeToolCalls, latestRenderedToolIds, latestCarriesToolSteps)
        }

    if (pendingThinkingToolCalls.isNotEmpty()) {
        ToolCallsPanel(
            toolCalls = pendingThinkingToolCalls,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            showToolCalls = true,
        )
    }
}

@Composable
private fun ConversationErrorBanner(state: AgentSessionState) {
    val status by state.status.collectAsStateWithLifecycle()
    val error = status as? ThinkingStatus.Error ?: return
    val onRetry = remember(state) { state::retry }
    val onClearError = remember(state) { state::clearError }

    if (isOfflineError(error.cause)) {
        LocalAgentSessionComponentFactory.current.OfflineBanner(
            OfflineBannerParams(
                onRetry = onRetry,
                message = stringResource(R.string.stream_ai_offline_send_message),
            )
        )
    } else {
        val displayMessage =
            error.message.ifBlank {
                if (error.canRetry) {
                    stringResource(R.string.stream_ai_error_generic)
                } else {
                    stringResource(R.string.stream_ai_error_agent_could_not_answer)
                }
            }
        Row(
            modifier =
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp).semantics {
                    liveRegion = LiveRegionMode.Polite
                },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = displayMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.weight(1f, fill = false),
            )
            TextButton(onClick = if (error.canRetry) onRetry else onClearError) {
                Text(
                    stringResource(
                        if (error.canRetry) R.string.stream_ai_action_retry
                        else R.string.stream_ai_action_dismiss
                    )
                )
            }
        }
    }
}

@Composable
internal fun DefaultSessionEmptyState(modifier: Modifier = Modifier) {
    val tokens = streamAITokens()
    Column(
        modifier = modifier.padding(horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.stream_ai_empty_title),
            style = StreamAIType.headingMd,
            color = tokens.textPrimary,
            textAlign = TextAlign.Center,
        )
        Text(
            text = stringResource(R.string.stream_ai_empty_subtitle),
            style = StreamAIType.body,
            color = tokens.textTertiary,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
internal fun DefaultSessionConnectingState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CircularProgressIndicator()
        Text(
            text = stringResource(R.string.stream_ai_session_connecting),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
