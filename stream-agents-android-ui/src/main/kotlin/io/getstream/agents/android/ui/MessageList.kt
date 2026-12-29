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

@file:Suppress("MagicNumber")
@file:OptIn(InternalAgentsApi::class)

package io.getstream.agents.android.ui

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.FileUriExposedException
import android.util.LruCache
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import androidx.exifinterface.media.ExifInterface
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.getstream.agents.android.core.InternalAgentsApi
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_DECODE_DIMENSION = 1024
private const val NETWORK_TIMEOUT_MS = 10_000
private const val MAX_IMAGE_BYTES = 16 * 1024 * 1024

/**
 * Process-wide in-memory LRU cache of decoded [ImageBitmap]s keyed by URI string so scrolling
 * [MessageList] or recomposing attachment thumbnails never re-decodes bitmaps.
 */
private val AttachmentBitmapCache: LruCache<String, ImageBitmap> = run {
    val maxMemoryBytes =
        (Runtime.getRuntime().maxMemory() / 16L)
            .coerceIn(4L * 1024L * 1024L, 24L * 1024L * 1024L)
            .toInt()
    object : LruCache<String, ImageBitmap>(maxMemoryBytes) {
        override fun sizeOf(key: String, value: ImageBitmap): Int =
            (value.width * value.height * 4).coerceAtLeast(1)
    }
}

/**
 * Scrollable AI message list backed by [AgentSessionState]: top-down turn layout, streaming
 * markdown + LaTeX, syntax-highlighted code blocks, collapsible reasoning, tool calls with live
 * running timers & inline approvals, audio notes, image/file attachments, pagination, and
 * auto-scroll with a floating scroll-to-latest button.
 *
 * With [ui], a reply shows the UI the agent wrote for it in place of its text when one of the
 * host's renderers shows it, and grows it as the agent writes it. Keep one host for as long as the
 * conversation shows, so each reply's UI keeps its state. Inside [AgentSessionScreen], it is the
 * screen's.
 */
@Composable
public fun MessageList(
    state: AgentSessionState,
    modifier: Modifier = Modifier,
    showToolCalls: Boolean = LocalShowToolCalls.current,
    componentFactory: AgentSessionComponentFactory? = null,
    ui: AIUIHost? = LocalAIUIHost.current,
) {
    CompositionLocalProvider(LocalShowToolCalls provides showToolCalls, LocalAIUIHost provides ui) {
        WithAgentSessionComponentFactory(componentFactory) {
            MessageListContent(
                state = state,
                ui = ui,
                modifier = modifier,
                showToolCalls = showToolCalls,
            )
        }
    }
}

@Composable
private fun MessageListContent(
    state: AgentSessionState,
    ui: AIUIHost?,
    modifier: Modifier,
    showToolCalls: Boolean,
) {
    val factory = LocalAgentSessionComponentFactory.current
    val footer: @Composable () -> Unit = {
        factory.Footer(FooterParams(state = state, showToolCalls = showToolCalls))
    }
    val messages by state.messages.collectAsStateWithLifecycle()
    val status by state.status.collectAsStateWithLifecycle()
    val hasOlderMessages by state.hasOlderMessages.collectAsStateWithLifecycle()
    val isLoadingOlder by state.isLoadingOlderMessages.collectAsStateWithLifecycle()
    val voiceCallRows by state.voiceCallRows.collectAsStateWithLifecycle()
    val composerInset = LocalComposerInset.current

    // The rows show only the replies on screen, so the host takes every reply's UI first, and a
    // streamed card grows from its first piece to the whole document.
    ui?.receive(messages)

    val thinking = status as? ThinkingStatus.Thinking

    // A row shows after its message, inside that message's item; one made before any message shows
    // first, one waiting for a place shows at the end, and one whose message isn't loaded is
    // hidden.
    val callRows =
        remember(messages, voiceCallRows) { arrangeVoiceCallRows(messages, voiceCallRows) }

    if (messages.isEmpty() && thinking == null && callRows.isEmpty) {
        Column(modifier = modifier.fillMaxSize().composerInsetPadding(composerInset)) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                factory.EmptyContent(EmptyContentParams(state = state))
            }
            footer()
        }
        return
    }

    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val animationsEnabled = rememberAnimationsEnabled()
    val onDecideTool = remember(state) { state::decideTool }
    val onConnectTool = remember(state) { state::connectTool }
    val onDeclineAuthorization = remember(state) { state::declineToolAuthorization }
    val onRetryAuthorization = remember(state) { state::retryToolAuthorization }

    val latestAssistantId =
        remember(messages) { messages.lastOrNull { it.role == MessageRole.Assistant }?.id }
    val latestUserId =
        remember(messages) { messages.lastOrNull { it.role == MessageRole.User }?.id }

    val lastMessage = messages.lastOrNull()
    val isStreamingAssistantText =
        lastMessage != null &&
            lastMessage.role == MessageRole.Assistant &&
            lastMessage.isGenerating &&
            lastMessage.text.isNotBlank()
    val activeThinking = thinking?.takeIf { !isStreamingAssistantText }

    // Follow the latest message: on at the end of the list, off once the person scrolls away, and
    // on again when they come back. Saved, so a rotation keeps it.
    var followLatest by rememberSaveable { mutableStateOf(true) }
    // Counts the list's own scrolls, twice each: odd while one runs.
    val ownScrolls = remember(listState) { mutableIntStateOf(0) }

    // When the latest turn began thinking, so its clock counts on into the reply's first reasoning.
    var thinkingSince by remember(latestUserId) { mutableStateOf<Long?>(null) }
    LaunchedEffect(latestUserId, thinking != null) {
        if (thinking != null && thinkingSince == null) thinkingSince = System.currentTimeMillis()
    }

    // While following, end the list at the true end after every layout that moves the end away:
    // new rows, rows that grow, the composer or keyboard, a new viewport, or the first load.
    LaunchedEffect(listState) {
        var lastPosition: Pair<Int, Int>? = null
        var lastOwnScrolls = ownScrolls.intValue
        var requested = false
        snapshotFlow {
                FollowFrame(
                    position =
                        listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset,
                    canScrollForward = listState.canScrollForward,
                    scrolling = listState.isScrollInProgress,
                    ownScrolls = ownScrolls.intValue,
                    measured = listState.layoutInfo.totalItemsCount > 0,
                )
            }
            .distinctUntilChanged()
            .collect { frame ->
                // Before the first layout the list cannot scroll either way, so wait for it.
                if (!frame.measured) return@collect
                // Growth keeps the first visible row where it was; a scroll moves it.
                val own =
                    requested || frame.ownScrolls != lastOwnScrolls || frame.ownScrolls % 2 == 1
                val movedByPerson = lastPosition != null && frame.position != lastPosition && !own
                lastPosition = frame.position
                lastOwnScrolls = frame.ownScrolls
                requested = false
                when {
                    !frame.canScrollForward -> followLatest = true
                    movedByPerson -> followLatest = false
                    followLatest && !frame.scrolling -> {
                        // Clamped to the end once measured.
                        listState.requestScrollToItem(listState.layoutInfo.totalItemsCount - 1)
                        requested = true
                    }
                }
            }
    }

    // Goes to the true end in one go: animated when close, a jump otherwise, as an animation
    // over rows not yet measured stops short.
    suspend fun scrollToLatest() {
        val last = listState.layoutInfo.totalItemsCount - 1
        if (last < 0) return
        val lastShown = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        ownScrolls.intValue++
        try {
            if (animationsEnabled && last - lastShown <= ANIMATED_SCROLL_ROWS) {
                listState.animateScrollToItem(last)
            } else {
                listState.scrollToItem(last)
            }
        } finally {
            ownScrolls.intValue++
        }
    }

    // Follow again whenever the person sends a new prompt, but not when the list comes back.
    var followedUserId by rememberSaveable { mutableStateOf(latestUserId) }
    LaunchedEffect(latestUserId) {
        if (latestUserId == null || latestUserId == followedUserId) return@LaunchedEffect
        followedUserId = latestUserId
        followLatest = true
        scrollToLatest()
    }

    // Load older pages when scrolling to the top.
    val shouldLoadOlder by
        remember(listState, hasOlderMessages, messages.size) {
            derivedStateOf {
                hasOlderMessages &&
                    messages.isNotEmpty() &&
                    listState.layoutInfo.totalItemsCount > 0 &&
                    listState.firstVisibleItemIndex == 0 &&
                    listState.firstVisibleItemScrollOffset < 64
            }
        }
    LaunchedEffect(shouldLoadOlder) {
        if (shouldLoadOlder) {
            state.loadOlderMessages()
        }
    }

    val showScrollToLatest by
        remember(listState) { derivedStateOf { !followLatest && listState.canScrollForward } }
    val density = LocalDensity.current
    val contentPadding =
        remember(density, composerInset) { ComposerInsetPaddingValues(density, composerInset) }

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = contentPadding,
        ) {
            itemsIndexed(
                items = callRows.leading,
                key = { _, row -> "__voice_call_${row.record.id}" },
                contentType = { _, _ -> "voice_call" },
            ) { index, row ->
                val last = index == callRows.leading.lastIndex
                VoiceCallStatusItem(
                    factory,
                    row,
                    top = if (index > 0) 16.dp else 0.dp,
                    bottom = if (last && messages.isNotEmpty()) 16.dp else 0.dp,
                )
            }

            itemsIndexed(
                items = messages,
                key = { _, msg -> msg.id },
                contentType = { _, msg -> msg.role },
            ) { index, msg ->
                Column(modifier = Modifier.fillMaxWidth()) {
                    when (msg.role) {
                        MessageRole.User -> {
                            // A new turn sits further from the previous one than parts of a turn.
                            Box(modifier = Modifier.padding(top = if (index > 0) 24.dp else 0.dp)) {
                                factory.UserMessage(UserMessageParams(message = msg))
                            }
                        }
                        MessageRole.Assistant -> {
                            // The reply's last part and the actions row pad the space between
                            // them.
                            Column(
                                modifier =
                                    Modifier.fillMaxWidth()
                                        .padding(top = if (index > 0) 16.dp else 0.dp)
                            ) {
                                CompositionLocalProvider(
                                    LocalThinkingSince provides thinkingSince
                                ) {
                                    factory.AssistantMessage(
                                        AssistantMessageParams(
                                            message = msg,
                                            onDecideTool = onDecideTool,
                                            onConnectTool = onConnectTool,
                                            onDeclineAuthorization = onDeclineAuthorization,
                                            onRetryAuthorization = onRetryAuthorization,
                                        )
                                    )
                                }
                                factory.ReplyActions(
                                    ReplyActionsParams(
                                        message = msg,
                                        isLatestReply = msg.id == latestAssistantId,
                                    )
                                )
                            }
                        }
                    }
                    callRows.byMessage[msg.id]?.forEach { row ->
                        key(row.record.id) { VoiceCallStatusItem(factory, row, top = 16.dp) }
                    }
                }
            }

            items(
                items = callRows.end,
                key = { row -> "__voice_call_${row.record.id}" },
                contentType = { "voice_call" },
            ) { row ->
                val anythingAbove = messages.isNotEmpty() || callRows.leading.isNotEmpty()
                VoiceCallStatusItem(factory, row, top = if (anythingAbove) 16.dp else 0.dp)
            }

            if (activeThinking != null) {
                item(key = "__agent_thinking__", contentType = "thinking") {
                    val anythingAbove = messages.isNotEmpty() || !callRows.isEmpty
                    Box(Modifier.padding(top = if (anythingAbove) 16.dp else 0.dp)) {
                        AgentThinkingIndicator(thinking = activeThinking, since = thinkingSince)
                    }
                }
            }

            // The footer and the 1dp anchor share one item, and an empty footer adds no gap.
            item(key = "__conversation_footer__", contentType = "footer") {
                Column {
                    Box(
                        Modifier.layout { measurable, constraints ->
                            val placeable = measurable.measure(constraints)
                            val top = if (placeable.height > 0) 16.dp.roundToPx() else 0
                            layout(placeable.width, placeable.height + top) {
                                placeable.place(0, top)
                            }
                        }
                    ) {
                        footer()
                    }
                    Spacer(Modifier.height(1.dp))
                }
            }
        }

        if (isLoadingOlder) {
            val loadingDescription = stringResource(R.string.stream_ai_loading_older)
            CircularProgressIndicator(
                strokeWidth = 2.dp,
                modifier =
                    Modifier.align(Alignment.TopCenter).padding(top = 8.dp).size(20.dp).semantics {
                        contentDescription = loadingDescription
                    },
            )
        }

        AnimatedVisibility(
            visible = showScrollToLatest,
            enter =
                if (animationsEnabled) {
                    fadeIn(tween(150)) + scaleIn(tween(150), initialScale = 0.85f)
                } else {
                    EnterTransition.None
                },
            exit =
                if (animationsEnabled) {
                    fadeOut(tween(150)) + scaleOut(tween(150), targetScale = 0.85f)
                } else {
                    ExitTransition.None
                },
            modifier =
                Modifier.align(Alignment.BottomCenter).offset {
                    // 8dp between the composer and the button's visible circle, inside its 48dp
                    // touch target.
                    IntOffset(0, -(composerInset() + 4.dp.roundToPx()))
                },
        ) {
            ScrollToLatestButton(
                onClick = {
                    followLatest = true
                    coroutineScope.launch { scrollToLatest() }
                }
            )
        }
    }
}

/** A call's status line in the list, [top] and [bottom] spacing it from the items around it. */
@Composable
private fun VoiceCallStatusItem(
    factory: AgentSessionComponentFactory,
    row: VoiceCallRow,
    top: Dp,
    bottom: Dp = 0.dp,
) {
    Box(modifier = Modifier.padding(top = top, bottom = bottom)) {
        factory.VoiceCallStatus(VoiceCallStatusParams(record = row.record))
    }
}

/** What the list follows the latest message by, read after each layout. */
private data class FollowFrame(
    val position: Pair<Int, Int>,
    val canScrollForward: Boolean,
    val scrolling: Boolean,
    val ownScrolls: Int,
    val measured: Boolean,
)

/** How many rows below the screen scroll-to-latest still animates over. */
private const val ANIMATED_SCROLL_ROWS = 3

/** A round button over the list that scrolls it back to the latest message. */
@Composable
private fun ScrollToLatestButton(onClick: () -> Unit) {
    val tokens = streamAITokens()
    Box(
        modifier =
            Modifier.minimumInteractiveComponentSize()
                .size(40.dp)
                .dropShadow(
                    shape = CircleShape,
                    shadow =
                        Shadow(
                            radius = 6.dp,
                            color = tokens.shadowElevation2,
                            offset = DpOffset(0.dp, 2.dp),
                        ),
                )
                .clip(CircleShape)
                .background(tokens.backgroundElevation1)
                .border(1.dp, tokens.borderDefault, CircleShape)
                .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Rounded.ArrowDownward,
            contentDescription = stringResource(R.string.stream_ai_scroll_to_latest),
            tint = tokens.textPrimary,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * The list's padding: [EdgePadding] on every side, and [inset] more at the bottom, read while the
 * list measures so the list follows the composer without recomposing.
 */
private class ComposerInsetPaddingValues(
    private val density: Density,
    private val inset: () -> Int,
) : PaddingValues {
    override fun calculateLeftPadding(layoutDirection: LayoutDirection): Dp = EdgePadding

    override fun calculateTopPadding(): Dp = EdgePadding

    override fun calculateRightPadding(layoutDirection: LayoutDirection): Dp = EdgePadding

    override fun calculateBottomPadding(): Dp = EdgePadding + with(density) { inset().toDp() }

    private companion object {
        val EdgePadding = 16.dp
    }
}

/** Pads the bottom by [inset] pixels, read while measuring. */
internal fun Modifier.composerInsetPadding(inset: () -> Int): Modifier =
    layout { measurable, constraints ->
        val bottom = inset().coerceAtLeast(0)
        val placeable = measurable.measure(constraints.offset(vertical = -bottom))
        layout(placeable.width, constraints.constrainHeight(placeable.height + bottom)) {
            placeable.place(0, 0)
        }
    }

/**
 * Default user message bubble: right-aligned attachments followed by a rounded pill surface for
 * text.
 */
@Composable
internal fun DefaultUserMessage(params: UserMessageParams) {
    val factory = LocalAgentSessionComponentFactory.current
    val message = params.message
    val tokens = streamAITokens()
    Column(
        modifier = params.modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.End,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (message.attachments.isNotEmpty()) {
            message.attachments.forEachIndexed { index, attachment ->
                key(index, attachment.uri?.toString() ?: attachment.name) {
                    factory.Attachment(AttachmentParams(attachment = attachment))
                }
            }
        }
        if (message.text.isNotBlank()) {
            // A long press copies the message.
            val clipboard = LocalClipboard.current
            val haptics = LocalHapticFeedback.current
            val scope = rememberCoroutineScope()
            val copyLabel = stringResource(R.string.stream_ai_reply_copy)
            val copy =
                remember(message.text, clipboard, scope) {
                    fun() {
                        scope.launch {
                            clipboard.setClipEntry(
                                ClipEntry(ClipData.newPlainText(null, message.text))
                            )
                        }
                    }
                }
            Surface(
                shape = LocalStreamAIShapes.current.userBubble,
                color = tokens.userMessageBackground,
                modifier =
                    Modifier.widthIn(max = 264.dp)
                        .pointerInput(copy) {
                            detectTapGestures(
                                onLongPress = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    copy()
                                }
                            )
                        }
                        .semantics {
                            onLongClick(label = copyLabel) {
                                copy()
                                true
                            }
                        },
            ) {
                Text(
                    text = message.text,
                    style = StreamAIType.body,
                    color = tokens.userMessageText,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
        }
    }
}

/**
 * Default attachment renderer supporting LRU-cached async images and compact Material 3 chips for
 * audio, video, and generic files.
 */
@Composable
internal fun DefaultAttachmentView(params: AttachmentParams) {
    val attachment = params.attachment
    val isImage =
        attachment.kind == MessageAttachment.Kind.Image ||
            attachment.mimeType?.startsWith("image/") == true
    // A tap opens the attachment in an app that shows it.
    val context = LocalContext.current
    val openIntent = remember(attachment) { attachmentViewIntent(attachment) }
    val openModifier =
        if (openIntent != null) {
            Modifier.clickable(
                onClickLabel = stringResource(R.string.stream_ai_attachment_open),
                role = Role.Button,
            ) {
                openAttachment(context, openIntent)
            }
        } else {
            Modifier
        }
    if (isImage) {
        ImageAttachmentCard(
            uri = attachment.uri,
            contentDescription =
                attachment.name ?: stringResource(R.string.stream_ai_attachment_image),
            modifier = params.modifier,
            openModifier = openModifier,
        )
        return
    }

    FileAttachmentChip(
        attachment = attachment,
        modifier = params.modifier,
        openModifier = openModifier,
    )
}

/**
 * The type an attachment opens as: its MIME type, or a wildcard for its kind. `null` for a web
 * address, which opens in whatever app handles the link.
 */
internal fun attachmentViewType(
    kind: MessageAttachment.Kind,
    mimeType: String?,
    scheme: String?,
): String? {
    val lowerScheme = scheme?.lowercase(Locale.US)
    if (lowerScheme == "http" || lowerScheme == "https") return null
    return mimeType?.takeIf { it.contains('/') }
        ?: when (kind) {
            MessageAttachment.Kind.Image -> "image/*"
            MessageAttachment.Kind.Video -> "video/*"
            MessageAttachment.Kind.Audio -> "audio/*"
            MessageAttachment.Kind.File -> "*/*"
        }
}

/** An intent that views [attachment], or `null` when it has no URI. */
internal fun attachmentViewIntent(attachment: MessageAttachment): Intent? {
    val uri = attachment.uri ?: return null
    val type = attachmentViewType(attachment.kind, attachment.mimeType, uri.scheme)
    return Intent(Intent.ACTION_VIEW).apply {
        if (type != null) setDataAndType(uri, type) else data = uri
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

/** Opens [intent] in the app that views its attachment, and does nothing when none can. */
internal fun openAttachment(context: Context, intent: Intent) {
    // Outside an activity the viewer needs a task of its own.
    if (context.findActivity() == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // No app on the device views this attachment.
    } catch (_: FileUriExposedException) {
        // A file:// address can't be handed to another app.
    } catch (_: SecurityException) {
        // The right to read it is gone, as after a restart, so it can't be handed on.
    }
}

@Composable
private fun ImageAttachmentCard(
    uri: Uri?,
    contentDescription: String,
    modifier: Modifier = Modifier,
    openModifier: Modifier = Modifier,
) {
    val bitmap by rememberAsyncImageBitmap(uri)
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    val border = remember(outlineColor) { BorderStroke(1.dp, outlineColor) }
    val shape = LocalStreamAIShapes.current.imageAttachment

    Surface(
        modifier = modifier.clip(shape).then(openModifier),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        border = border,
    ) {
        val loaded = bitmap
        if (loaded != null) {
            Image(
                bitmap = loaded,
                contentDescription = contentDescription,
                contentScale = ContentScale.Crop,
                modifier =
                    Modifier.widthIn(min = 120.dp, max = 260.dp)
                        .heightIn(min = 120.dp, max = 260.dp),
            )
        } else {
            Box(
                modifier = Modifier.size(width = 180.dp, height = 140.dp),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Image,
                    contentDescription = contentDescription,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.size(32.dp),
                )
            }
        }
    }
}

@Composable
private fun FileAttachmentChip(
    attachment: MessageAttachment,
    modifier: Modifier = Modifier,
    openModifier: Modifier = Modifier,
) {
    val isVideo =
        attachment.kind == MessageAttachment.Kind.Video ||
            attachment.mimeType?.startsWith("video/") == true
    val displayName =
        attachment.name?.takeIf { it.isNotBlank() }
            ?: stringResource(
                if (isVideo) R.string.stream_ai_attachment_video
                else R.string.stream_ai_attachment_file
            )
    val sizeText = attachment.size?.takeIf { it > 0L }?.let { formatAttachmentSize(it) }
    val outlineColor = MaterialTheme.colorScheme.outlineVariant
    val border = remember(outlineColor) { BorderStroke(1.dp, outlineColor) }

    val shape = LocalStreamAIShapes.current.fileChip

    Surface(
        modifier = modifier.widthIn(max = 260.dp).clip(shape).then(openModifier),
        shape = shape,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = border,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(
                imageVector = if (isVideo) Icons.Rounded.Videocam else Icons.Rounded.Description,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(20.dp),
            )
            Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = displayName,
                    style =
                        MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (sizeText != null) {
                    Text(
                        text = sizeText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun AgentThinkingIndicator(
    thinking: ThinkingStatus.Thinking,
    since: Long?,
    modifier: Modifier = Modifier,
) {
    val label =
        when {
            !thinking.label.isNullOrBlank() -> thinking.label
            thinking.skills.isNotEmpty() -> {
                val separator = stringResource(R.string.stream_ai_list_conjunction)
                val formatted = thinking.skills.joinToString(separator) { it.replace('_', ' ') }
                stringResource(R.string.stream_ai_thinking_working_on, formatted)
            }
            thinking.isWorking -> stringResource(R.string.stream_ai_thinking_checking_sources)
            else -> null
        }
    val announcedLabel = label ?: stringResource(R.string.stream_ai_thinking)
    // Plain thinking counts the seconds it takes.
    val displayLabel =
        label
            ?: run {
                val elapsedMs by rememberThinkingClock(since)
                thinkingElapsedText(elapsedMs)?.let {
                    stringResource(R.string.stream_ai_reasoning_thinking_for, it)
                } ?: announcedLabel
            }

    val animationsEnabled = rememberAnimationsEnabled()
    val pulseAlpha =
        if (animationsEnabled) {
            val transition = rememberInfiniteTransition(label = "thinking-pulse")
            val animated by
                transition.animateFloat(
                    initialValue = 0.35f,
                    targetValue = 1f,
                    animationSpec =
                        infiniteRepeatable(
                            animation = tween(durationMillis = 800),
                            repeatMode = RepeatMode.Reverse,
                        ),
                    label = "thinking-alpha",
                )
            animated
        } else {
            1f
        }

    Row(
        modifier =
            modifier.padding(vertical = 4.dp).semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier =
                Modifier.size(8.dp)
                    .clip(CircleShape)
                    .alpha(pulseAlpha)
                    .background(MaterialTheme.colorScheme.primary)
        )
        Text(
            text = displayLabel,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier =
                Modifier.alpha(pulseAlpha)
                    // The ticking seconds are left out of what is announced.
                    .clearAndSetSemantics { contentDescription = announcedLabel },
        )
    }
}

/**
 * Decodes [uri] off the main thread on [Dispatchers.IO] with downsampling, EXIF orientation
 * handling, and an in-memory [LruCache] so scrolling and recomposition never re-decode.
 */
@Composable
internal fun rememberAsyncImageBitmap(uri: Uri?): State<ImageBitmap?> {
    val isPreview = LocalInspectionMode.current
    val context = LocalContext.current.applicationContext
    val key = uri?.toString()
    val cached = remember(key) { key?.let { AttachmentBitmapCache.get(it) } }

    return produceState(initialValue = cached, key1 = key, key2 = isPreview) {
        if (cached != null || uri == null || key == null || isPreview) {
            value = cached
            return@produceState
        }
        val decoded = withContext(Dispatchers.IO) { decodeImageBitmap(context, uri) }
        if (decoded != null) {
            AttachmentBitmapCache.put(key, decoded)
            value = decoded
        }
    }
}

private fun decodeImageBitmap(context: Context, uri: Uri): ImageBitmap? =
    runCatching {
            val bytes = readUriBytes(context, uri) ?: return@runCatching null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

            val sampleSize =
                calculateInSampleSize(
                    width = bounds.outWidth,
                    height = bounds.outHeight,
                    maxDimension = MAX_DECODE_DIMENSION,
                )
            val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val rawBitmap =
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
                    ?: return@runCatching null
            val oriented = applyExifOrientation(rawBitmap, bytes)
            oriented.asImageBitmap()
        }
        .getOrNull()

private fun readUriBytes(context: Context, uri: Uri): ByteArray? {
    val scheme = uri.scheme?.lowercase(Locale.US)
    return if (scheme == "http" || scheme == "https") {
        val connection = (URL(uri.toString()).openConnection() as? HttpURLConnection) ?: return null
        try {
            connection.connectTimeout = NETWORK_TIMEOUT_MS
            connection.readTimeout = NETWORK_TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.inputStream.use { stream -> readCappedBytes(stream) }
        } finally {
            connection.disconnect()
        }
    } else {
        context.contentResolver.openInputStream(uri)?.use { stream -> readCappedBytes(stream) }
    }
}

private fun readCappedBytes(input: java.io.InputStream): ByteArray? {
    val buffer = java.io.ByteArrayOutputStream()
    val chunk = ByteArray(8 * 1024)
    var total = 0
    while (true) {
        val read = input.read(chunk)
        if (read <= 0) break
        total += read
        if (total > MAX_IMAGE_BYTES) return null
        buffer.write(chunk, 0, read)
    }
    return buffer.toByteArray()
}

private fun calculateInSampleSize(width: Int, height: Int, maxDimension: Int): Int {
    var inSampleSize = 1
    var halfW = width
    var halfH = height
    while (halfW > maxDimension || halfH > maxDimension) {
        inSampleSize *= 2
        halfW /= 2
        halfH /= 2
    }
    return inSampleSize.coerceAtLeast(1)
}

private fun applyExifOrientation(bitmap: Bitmap, bytes: ByteArray): Bitmap {
    val orientation =
        runCatching {
                ExifInterface(ByteArrayInputStream(bytes))
                    .getAttributeInt(
                        ExifInterface.TAG_ORIENTATION,
                        ExifInterface.ORIENTATION_NORMAL,
                    )
            }
            .getOrDefault(ExifInterface.ORIENTATION_NORMAL)

    val matrix = Matrix()
    when (orientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
        ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
        ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
        ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
        ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
        ExifInterface.ORIENTATION_TRANSPOSE -> {
            matrix.postRotate(90f)
            matrix.preScale(-1f, 1f)
        }
        ExifInterface.ORIENTATION_TRANSVERSE -> {
            matrix.postRotate(270f)
            matrix.preScale(-1f, 1f)
        }
        else -> return bitmap
    }

    return runCatching {
            val rotated =
                Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
            if (rotated !== bitmap) bitmap.recycle()
            rotated
        }
        .getOrDefault(bitmap)
}

@Composable
private fun formatAttachmentSize(bytes: Long): String {
    if (bytes < 1024L) return stringResource(R.string.stream_ai_size_bytes, bytes)
    val kb = bytes / 1024.0
    if (kb < 1024.0) return stringResource(R.string.stream_ai_size_kb, kb)
    val mb = kb / 1024.0
    if (mb < 1024.0) return stringResource(R.string.stream_ai_size_mb, mb)
    val gb = mb / 1024.0
    return stringResource(R.string.stream_ai_size_gb, gb)
}
