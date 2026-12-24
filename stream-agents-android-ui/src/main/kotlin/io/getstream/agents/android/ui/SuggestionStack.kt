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

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.dropShadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.shadow.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.HorizontalAlignmentLine
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import io.getstream.agents.android.core.InternalAgentsApi
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

/**
 * The suggestions of an empty conversation, under [header]: a stack of cards, the front one with
 * the next two peeking out beneath it. A tap on the stack calls [onOpen] (a lone card is picked
 * instead); while [open], every card shows in full in a list that scrolls under the composer.
 * [picked] is the index of the card whose prompt is in the composer: it moves above the composer
 * and the others fade. While [composerInUse] with nothing picked, the cards fade out and [header]
 * stays. Back calls [onClose] while [open].
 */
@Composable
internal fun SuggestionStack(
    suggestions: List<Suggestion>,
    open: Boolean,
    picked: Int?,
    composerInUse: Boolean,
    onOpen: () -> Unit,
    onPick: (Int) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    header: @Composable () -> Unit = {},
) {
    if (suggestions.isEmpty()) return
    val animates = rememberAnimationsEnabled()
    val progress = remember { Animatable(if (open) 1f else 0f) }
    val pickProgress = remember { Animatable(if (picked != null) 1f else 0f) }
    val othersAlpha = remember { Animatable(if (picked != null) 0f else 1f) }
    val focusAlpha = remember { Animatable(1f) }
    // The picked card keeps its place while it travels back into the stack.
    var travelling by remember { mutableIntStateOf(picked ?: NoCard) }
    val scroll = rememberScrollState()

    LaunchedEffect(open) {
        val target = if (open) 1f else 0f
        if (animates) progress.animateTo(target, FoldSpring) else progress.snapTo(target)
        if (!open) scroll.scrollTo(0)
    }
    LaunchedEffect(picked) {
        if (picked != null) travelling = picked
        val target = if (picked != null) 1f else 0f
        launch {
            val others = if (picked != null) 0f else 1f
            if (animates) {
                othersAlpha.animateTo(others, tween(if (picked != null) 150 else 300))
            } else {
                othersAlpha.snapTo(others)
            }
        }
        if (animates) pickProgress.animateTo(target, FoldSpring) else pickProgress.snapTo(target)
        if (picked == null) travelling = NoCard
    }
    val hidden = composerInUse && picked == null
    LaunchedEffect(hidden) {
        val target = if (hidden) 0f else 1f
        if (animates) focusAlpha.animateTo(target, tween(200)) else focusAlpha.snapTo(target)
    }
    BackHandler(enabled = open, onBack = onClose)

    val inset = LocalComposerInset.current
    val closeLabel = stringResource(R.string.stream_ai_suggestions_close)
    val openLabel = stringResource(R.string.stream_ai_suggestions_open)
    val several = suggestions.size > 1
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val viewport = constraints.maxHeight
        Layout(
            modifier =
                Modifier.fillMaxSize()
                    .verticalScroll(scroll, enabled = open && picked == null)
                    .then(
                        if (open) {
                            Modifier.semantics {
                                dismiss(label = closeLabel) {
                                    onClose()
                                    true
                                }
                            }
                        } else {
                            Modifier
                        }
                    ),
            content = {
                Box(
                    modifier =
                        Modifier.graphicsLayer { alpha = 1f - progress.value }
                            .then(if (open) Modifier.clearAndSetSemantics {} else Modifier)
                ) {
                    header()
                    // Fading out, the header is still placed; this keeps taps from its buttons.
                    if (open) Box(Modifier.matchParentSize().pointerInput(Unit) {})
                }
                suggestions.forEachIndexed { index, suggestion ->
                    val isPicked = picked == index
                    // In the stack only the front card takes taps; it stands for the stack.
                    val interactive = !hidden && picked == null && (open || index == 0)
                    SuggestionCard(
                        suggestion = suggestion,
                        depth = min(index, StackDepth - 1),
                        progress = { progress.value },
                        open = open,
                        showAction = open && !isPicked,
                        enabled = interactive,
                        onClickLabel = if (!open && several) openLabel else null,
                        onClick = {
                            when {
                                open -> onPick(index)
                                several -> onOpen()
                                else -> onPick(index)
                            }
                        },
                        onAction = { onPick(index) },
                        modifier =
                            Modifier.graphicsLayer {
                                    val p = progress.value
                                    val resting = if (index < StackDepth) StackAlpha[index] else 0f
                                    var a = lerp(resting, 1f, p)
                                    val moving = picked ?: travelling
                                    if (moving != NoCard && moving != index) a *= othersAlpha.value
                                    if (moving != index) a *= focusAlpha.value
                                    alpha = a
                                }
                                .then(
                                    if (interactive || isPicked) Modifier
                                    else Modifier.clearAndSetSemantics {}
                                ),
                    )
                }
            },
        ) { measurables, constraints ->
            val width = constraints.maxWidth
            val side = CardSide.roundToPx()
            val listWidth = max(0, width - 2 * side)
            val headerPlaceable = measurables[0].measure(Constraints(maxWidth = width))
            val cards = measurables.drop(1).map { it.measure(Constraints(maxWidth = listWidth)) }
            val expanded =
                cards.map { card ->
                    card[ExpandedHeight].takeIf { it != AlignmentLine.Unspecified } ?: card.height
                }
            val gap = ListGap.roundToPx()
            val padding = ListPadding.roundToPx()
            val bottomInset = inset()
            val listHeight = 2 * padding + expanded.sum() + gap * (cards.size - 1) + bottomInset
            val block = headerPlaceable.height + StackGap.roundToPx() + StackFrame.roundToPx()
            val restTop = ((viewport - bottomInset - block) / 2).coerceAtLeast(0)
            val stackTop = restTop + headerPlaceable.height + StackGap.roundToPx()
            val p = progress.value
            val q = pickProgress.value
            val moving = picked ?: travelling
            val scrollY = scroll.value
            layout(width, max(viewport, listHeight)) {
                // Fully open, the header stays composed, keeping its state, but is not placed:
                // nothing under the list takes taps.
                if (p < 1f) {
                    headerPlaceable.place((width - headerPlaceable.width) / 2, scrollY + restTop)
                }
                val listTops = IntArray(cards.size)
                var top = padding
                expanded.forEachIndexed { index, height ->
                    listTops[index] = top
                    top += height + gap
                }
                // The front card goes last, on top.
                for (index in cards.indices.reversed()) {
                    val card = cards[index]
                    val drop = StackDrop.roundToPx() * min(index, StackDepth - 1)
                    var y = lerp(scrollY + stackTop + drop, listTops[index], p)
                    if (index == moving) {
                        val above = scrollY + viewport - bottomInset - gap - card.height
                        y = lerp(y, above, q)
                    }
                    card.place((width - card.width) / 2, y)
                }
            }
        }
    }
}

/**
 * One suggestion card: a compact row in the stack and the full card in the list, crossfading as
 * [progress] goes from 0 to 1. Its width narrows by [depth] in the stack; its height grows from the
 * compact row to the full card, which it reports as [ExpandedHeight].
 */
@Composable
private fun SuggestionCard(
    suggestion: Suggestion,
    depth: Int,
    progress: () -> Float,
    open: Boolean,
    showAction: Boolean,
    enabled: Boolean,
    onClickLabel: String?,
    onClick: () -> Unit,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = streamAITokens()
    val shape = remember(progress) { CardShape(progress) }
    Layout(
        modifier =
            modifier
                .dropShadow(
                    shape = shape,
                    shadow =
                        Shadow(
                            radius = 6.dp,
                            color = tokens.shadowElevation2,
                            offset = DpOffset(0.dp, 2.dp),
                        ),
                )
                .clip(shape)
                .background(tokens.backgroundElevation1)
                .border(1.dp, tokens.borderDefault, shape)
                .clickable(
                    enabled = enabled,
                    onClickLabel = onClickLabel,
                    role = Role.Button,
                    onClick = onClick,
                ),
        content = {
            CompactCardContent(
                suggestion = suggestion,
                modifier =
                    Modifier.graphicsLayer { alpha = 1f - progress() }
                        .then(if (open) Modifier.clearAndSetSemantics {} else Modifier),
            )
            ExpandedCardContent(
                suggestion = suggestion,
                showAction = showAction,
                actionEnabled = enabled,
                onAction = onAction,
                modifier =
                    Modifier.graphicsLayer { alpha = progress() }
                        .then(if (open) Modifier else Modifier.clearAndSetSemantics {}),
            )
        },
    ) { measurables, constraints ->
        val listWidth = constraints.maxWidth
        val p = progress()
        val inset = (StackInset.toPx() * depth).roundToInt()
        val width = lerp(max(0, listWidth - 2 * inset), listWidth, p)
        val compactHeight = CompactHeight.roundToPx()
        val compact = measurables[0].measure(Constraints.fixed(width, compactHeight))
        val full = measurables[1].measure(Constraints(minWidth = listWidth, maxWidth = listWidth))
        val height = lerp(compactHeight, full.height, p)
        layout(width, height, mapOf<AlignmentLine, Int>(ExpandedHeight to full.height)) {
            compact.place(0, 0)
            full.place(0, 0)
        }
    }
}

@Composable
private fun CompactCardContent(suggestion: Suggestion, modifier: Modifier = Modifier) {
    val tokens = streamAITokens()
    Row(
        modifier = modifier.fillMaxWidth().height(CompactHeight).padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        suggestion.icon?.let { SuggestionIconTile(it) }
        Column {
            Text(
                text = suggestion.title,
                style = StreamAIType.headingSm,
                color = tokens.textPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            suggestion.description?.let {
                Text(
                    text = it,
                    style = StreamAIType.metadata,
                    color = tokens.textSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun ExpandedCardContent(
    suggestion: Suggestion,
    showAction: Boolean,
    actionEnabled: Boolean,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tokens = streamAITokens()
    Column(modifier = modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            suggestion.icon?.let { SuggestionIconTile(it) }
            Text(
                text = suggestion.title,
                style = StreamAIType.headingSm,
                color = tokens.textPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        suggestion.description?.let {
            Text(text = it, style = StreamAIType.body, color = tokens.textSecondary)
        }
        val actionLabel = suggestion.actionLabel
        if (showAction && actionLabel != null) {
            // A 40dp capsule in a 48dp touch target. A faded card keeps its button, but not its
            // taps.
            Surface(
                onClick = onAction,
                enabled = actionEnabled,
                modifier = Modifier.fillMaxWidth().height(40.dp),
                shape = CircleShape,
                color = tokens.backgroundElevation1,
                contentColor = tokens.textPrimary,
                border = BorderStroke(1.dp, tokens.borderDefault),
            ) {
                Box(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = actionLabel,
                        style = StreamAIType.headingSm,
                        color = tokens.textPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun SuggestionIconTile(icon: androidx.compose.ui.graphics.vector.ImageVector) {
    val tokens = streamAITokens()
    Box(
        modifier =
            Modifier.size(40.dp)
                .clip(RoundedCornerShape(16.dp))
                .background(tokens.suggestionIconTile),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tokens.accent,
            modifier = Modifier.size(20.dp),
        )
    }
}

/**
 * A rounded rectangle whose corners grow from the compact to the full card's as [progress] does.
 */
@Stable
private class CardShape(private val progress: () -> Float) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): Outline {
        val radius = with(density) { lerp(CompactRadius.toPx(), FullRadius.toPx(), progress()) }
        return Outline.Rounded(RoundRect(size.toRect(), CornerRadius(radius)))
    }
}

private fun lerp(start: Int, stop: Int, fraction: Float): Int =
    (start + (stop - start) * fraction).roundToInt()

private fun lerp(start: Float, stop: Float, fraction: Float): Float =
    start + (stop - start) * fraction

private fun Size.toRect() = androidx.compose.ui.geometry.Rect(0f, 0f, width, height)

/** The height a card has in the list, reported to the stack that places it. */
private val ExpandedHeight = HorizontalAlignmentLine { old, new -> max(old, new) }

private const val NoCard = -1
private const val StackDepth = 3
private val StackAlpha = floatArrayOf(1f, 0.75f, 0.5f)
private val StackDrop = 8.dp
private val StackInset = 6.dp
private val StackGap = 16.dp
private val StackFrame = 104.dp
private val CardSide = 16.dp
private val ListGap = 12.dp
private val ListPadding = 16.dp
private val CompactHeight = 72.dp
private val CompactRadius = 24.dp
private val FullRadius = 32.dp
private val FoldSpring = spring<Float>(dampingRatio = 0.95f, stiffness = 195f)

/**
 * Lets the screen fill the composer it shows and hears whether that composer is in use. The
 * composer attaches and reports through [ComposerLinkEffect]. Only the latest edit is kept, so an
 * edit nothing applied never replays later.
 */
@Stable
internal class ComposerLink {
    /** Whether the composer has focus. */
    var isFocused: Boolean by mutableStateOf(false)

    /** Whether the composer holds a draft that isn't blank. */
    var hasDraft: Boolean by mutableStateOf(false)

    /** Whether the composer is dictating: listening, or waiting for the final result. */
    var isDictating: Boolean by mutableStateOf(false)

    /**
     * Whether the composer is in use: focused, holding a draft, or dictating. A pick would replace
     * the draft, or be written over by the dictation, so the cards keep away meanwhile.
     */
    val isInUse: Boolean
        get() = isFocused || hasDraft || isDictating

    private var attached by mutableIntStateOf(0)

    /** Whether a composer applies this link's edits. */
    val hasComposer: Boolean
        get() = attached > 0

    internal var pending: ComposerEdit? by mutableStateOf(null)

    /** Puts [text] in the composer and focuses it, raising the keyboard. */
    fun fill(text: String) {
        pending = ComposerEdit.Fill(text)
    }

    /** Empties the composer, and lets go of its focus, while it still holds exactly [text]. */
    fun clearIfUnchanged(text: String) {
        pending = ComposerEdit.ClearIf(text)
    }

    internal fun attach() {
        attached++
    }

    internal fun detach() {
        attached--
        if (attached == 0) {
            pending = null
            isFocused = false
            hasDraft = false
            isDictating = false
        }
    }
}

internal sealed interface ComposerEdit {
    class Fill(val text: String) : ComposerEdit

    class ClearIf(val text: String) : ComposerEdit
}

/** The [ComposerLink] of the screen around a composer, if any. */
internal val LocalComposerLink = staticCompositionLocalOf<ComposerLink?> { null }

/**
 * Connects a composer to [link] while in the composition: applies its edits to [setDraft] and
 * [focusRequester], and reports [isFocused], whether [draft] holds text, and [dictating].
 */
@Composable
internal fun ComposerLinkEffect(
    link: ComposerLink,
    draft: String,
    setDraft: (String) -> Unit,
    focusRequester: FocusRequester,
    isFocused: Boolean,
    dictating: Boolean,
) {
    SideEffect {
        link.isFocused = isFocused
        link.hasDraft = draft.isNotBlank()
        link.isDictating = dictating
    }
    DisposableEffect(link) {
        link.attach()
        onDispose { link.detach() }
    }
    val currentDraft by rememberUpdatedState(draft)
    val currentSetDraft by rememberUpdatedState(setDraft)
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    LaunchedEffect(link) {
        snapshotFlow { link.pending }
            .filterNotNull()
            .collect { edit ->
                if (link.pending === edit) link.pending = null
                when (edit) {
                    is ComposerEdit.Fill -> {
                        currentSetDraft(edit.text)
                        runCatching { focusRequester.requestFocus() }
                        keyboard?.show()
                    }
                    is ComposerEdit.ClearIf ->
                        if (currentDraft == edit.text) {
                            // Losing focus flushes the keyboard's composing text back into the
                            // field, so the text is cleared only once that has happened.
                            keyboard?.hide()
                            focusManager.clearFocus()
                            withFrameNanos {}
                            if (currentDraft == edit.text) currentSetDraft("")
                        }
                }
            }
    }
}
