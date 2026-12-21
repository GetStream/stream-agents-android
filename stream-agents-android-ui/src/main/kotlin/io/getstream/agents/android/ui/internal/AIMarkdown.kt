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

package io.getstream.agents.android.ui.internal

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import com.mikepenz.markdown.compose.LocalMarkdownColors
import com.mikepenz.markdown.compose.LocalMarkdownTypography
import com.mikepenz.markdown.compose.MarkdownElement
import com.mikepenz.markdown.compose.components.MarkdownComponent
import com.mikepenz.markdown.compose.components.MarkdownComponents
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.elements.MarkdownCheckBox
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.MarkdownColors
import com.mikepenz.markdown.model.MarkdownTypography
import com.mikepenz.markdown.model.NoOpImageTransformerImpl
import com.mikepenz.markdown.model.ReferenceLinkHandler
import com.mikepenz.markdown.model.State
import com.mikepenz.markdown.utils.getUnescapedTextInNode
import io.getstream.agents.android.core.InternalAgentsApi
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.intellij.markdown.IElementType
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.ast.findChildOfType
import org.intellij.markdown.flavours.MarkdownFlavourDescriptor
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.flavours.gfm.GFMTokenTypes
import org.intellij.markdown.parser.CancellationToken
import org.intellij.markdown.parser.MarkdownParser

/**
 * How deep a reply's Markdown may nest and still render as Markdown.
 *
 * The parser's memory grows with the square of the nesting, and the renderer draws each level
 * inside the one above, so a few hundred levels, such as a run of `>`, overflow the main thread.
 */
private const val MaxMarkdownDepth = 32

/**
 * How many columns a table shows, at most.
 *
 * The renderer lays out every cell of a table on the main thread, so a few KB of table syntax would
 * block it for seconds: a table shows at most [MaxTableColumns] columns, and the rows, header
 * included, that fit in [MaxTableCells] cells.
 */
private const val MaxTableColumns = 32

/** How many cells a table shows, at most. See [MaxTableColumns]. */
private const val MaxTableCells = 400

// The components the Material 3 renderer draws by default.
private val DefaultComponents =
    markdownComponents(checkbox = { MarkdownCheckBox(it.content, it.node, it.typography.text) })

/**
 * Renders [text], an agent's reply, as Markdown, or as plain text when it nests too deep to render
 * or fails to parse. A table shows only the columns and rows that fit its limits.
 *
 * @param text The Markdown to render.
 * @param modifier Modifier for the rendered content.
 * @param colors The colors of the rendered Markdown.
 * @param typography The text styles of the rendered Markdown.
 * @param components The composables that draw each kind of Markdown element.
 */
@InternalAgentsApi
@Composable
public fun AIMarkdown(
    text: String,
    modifier: Modifier = Modifier,
    colors: MarkdownColors = markdownColor(),
    typography: MarkdownTypography = markdownTypography(),
    components: MarkdownComponents = DefaultComponents,
) {
    val linesTooDeep = remember(text) { hasLineNestedDeeperThan(text, MaxMarkdownDepth) }
    val links = rememberReplyLinks(text)
    val parsed = rememberParsedMarkdown(if (linesTooDeep) "" else text, links)
    // Built here, as the release javadoc task can't read the sealed State in a signature.
    val markdownState =
        remember(parsed) {
            parsed.tree.fold(
                onSuccess = {
                    State.Success(
                        it,
                        parsed.content,
                        linksLookedUp = true,
                        referenceLinkHandler = links,
                    )
                },
                onFailure = { State.Error(it, links) },
            )
        }
    val limitedComponents = remember(components) { components.withTableLimits() }
    Markdown(
        state = markdownState,
        colors = colors,
        typography = typography,
        modifier = modifier,
        imageTransformer = NoImages,
        components = limitedComponents,
        success = { state, components, modifier ->
            val tooDeep =
                remember(state.node, linesTooDeep) {
                    linesTooDeep || isNestedDeeperThan(state.node, MaxMarkdownDepth)
                }
            if (tooDeep) {
                PlainText(text, modifier)
            } else {
                MarkdownBlocks(state.node, state.content, components, links, modifier)
            }
        },
        error = { modifier -> PlainText(text, modifier) },
    )
}

/*
 * Every block reads the image transformer and the reference links through static composition
 * locals, so a new instance of either redraws the whole reply: both stay the same across updates.
 */
private val NoImages = NoOpImageTransformerImpl()

/**
 * Draws each top-level block of the reply on its own, so a reply that grows while it streams
 * redraws only the blocks that changed rather than all of them. A long reply's first composition is
 * spread over several frames, as [BlockPacing] describes.
 *
 * Not `State.Success`: the release javadoc task cannot read that sealed class and fails the build.
 */
@Composable
private fun MarkdownBlocks(
    root: ASTNode,
    content: String,
    components: MarkdownComponents,
    links: ReplyLinks,
    modifier: Modifier,
) {
    val blocks = root.children
    // Once per reply on screen, so a reply whose text is replaced doesn't go back to its first
    // blocks.
    val pacing = remember { BlockPacing(blocks) }
    if (!pacing.caughtUp) {
        val latestBlocks by rememberUpdatedState(blocks)
        LaunchedEffect(pacing) {
            while (pacing.composed < latestBlocks.size) {
                withFrameNanos {}
                pacing.composed = batchEnd(latestBlocks, pacing.composed, FrameBlockBudget)
            }
            pacing.caughtUp = true
        }
    }
    val composed = if (pacing.caughtUp) blocks.size else minOf(pacing.composed, blocks.size)
    val shownCount = if (pacing.caughtUp) blocks.size else minOf(pacing.firstBatch, blocks.size)
    Layout(
        content = {
            for (index in 0 until composed) {
                val node = blocks[index]
                // What the block's reference links resolve to, the only links it reads while it's
                // drawn.
                val blockLinks = referenceLabels(node, content).associateWith(links::find)
                key(index) { MarkdownBlock(BlockSource(node, content, blockLinks), components) }
            }
        },
        // Until every block shows, the ones still hidden are drawn below the reply, out of sight.
        modifier = if (pacing.caughtUp) modifier else modifier.clipToBounds(),
    ) { measurables, constraints ->
        // Each block is laid out and drawn in the frame that composes it, hidden or not.
        var used = 0
        val placeables =
            measurables.map {
                // As a Column does: in a bounded height, each block gets the height left.
                val maxHeight =
                    if (constraints.hasBoundedHeight) {
                        (constraints.maxHeight - used).coerceAtLeast(0)
                    } else {
                        Constraints.Infinity
                    }
                it.measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = maxHeight))
                    .also { placeable -> used += placeable.height }
            }
        // Sized by the blocks that show, so the reply's size changes once, when they all show.
        val shown = placeables.subList(0, minOf(shownCount, placeables.size))
        val width = constraints.constrainWidth(shown.maxOfOrNull { it.width } ?: 0)
        val height = constraints.constrainHeight(shown.sumOf { it.height })
        layout(width, height) {
            var y = 0
            placeables.forEach {
                it.placeRelative(0, y)
                y += it.height
            }
        }
    }
}

/**
 * How far a reply's first composition has got, so a long reply opened at once doesn't compose and
 * lay out every block in a single frame.
 *
 * The first batch of blocks shows at once. Then a batch is composed, laid out and drawn each frame
 * out of sight, and once every block is ready they all show together, so the reply changes size
 * once rather than once a batch, which would move a list that follows its end every frame. After
 * that, new blocks show as soon as they arrive.
 */
@Stable
private class BlockPacing(blocks: List<ASTNode>) {
    val firstBatch: Int = batchEnd(blocks, 0, FirstBlockBudget)
    var composed: Int by mutableIntStateOf(firstBatch)
    var caughtUp: Boolean by mutableStateOf(firstBatch >= blocks.size)
}

// Where a batch from [start] ends: the blocks whose cost fits [budget], and at least one.
private fun batchEnd(blocks: List<ASTNode>, start: Int, budget: Int): Int {
    var end = start
    var spent = 0
    while (end < blocks.size) {
        val node = blocks[end]
        spent += BlockCost + node.endOffset - node.startOffset
        if (spent > budget && end > start) break
        end++
    }
    return end
}

/**
 * What composing and laying out a block costs, in characters of its text, on top of the text
 * itself: a short block, such as a heading or a one-cell table, costs about as much as a long one.
 */
private const val BlockCost = 100

/** How many characters' worth of blocks a reply shows on its first frame. */
private const val FirstBlockBudget = 3_000

/** How many characters' worth of blocks a reply gets ready in each frame after that. */
private const val FrameBlockBudget = 1_500

@Composable
private fun MarkdownBlock(block: BlockSource, components: MarkdownComponents) {
    val type = block.node.type
    if (type == MarkdownTokenTypes.EOL || type == MarkdownTokenTypes.WHITE_SPACE) {
        MarkdownElement(block.node, components, block.content)
    } else {
        // In a layer of its own, so a block that changes doesn't record the others' drawing again.
        Column(Modifier.graphicsLayer()) { MarkdownElement(block.node, components, block.content) }
    }
}

/**
 * A top-level block of a reply, equal to another block of the same kind with the same text at the
 * same place, parsed with the same reference links, as the two draw the same.
 */
@Immutable
private class BlockSource(
    val node: ASTNode,
    val content: String,
    private val links: Map<String, String>,
) {

    override fun equals(other: Any?): Boolean {
        if (other !is BlockSource) return false
        val length = node.endOffset - node.startOffset
        return other.node.type == node.type &&
            other.node.startOffset == node.startOffset &&
            other.node.endOffset == node.endOffset &&
            content.regionMatches(
                node.startOffset,
                other.content,
                other.node.startOffset,
                length,
            ) &&
            other.links == links
    }

    override fun hashCode(): Int = 31 * node.startOffset + node.endOffset
}

// The labels of the links in [node] that resolve their destination by label, as `[text][label]`
// does.
private fun referenceLabels(node: ASTNode, content: String): Set<String> {
    val labels = mutableSetOf<String>()
    val pending = ArrayDeque<ASTNode>()
    pending.addLast(node)
    while (pending.isNotEmpty()) {
        val current = pending.removeLast()
        if (
            current.type == MarkdownElementTypes.FULL_REFERENCE_LINK ||
                current.type == MarkdownElementTypes.SHORT_REFERENCE_LINK
        ) {
            current.findChildOfType(MarkdownElementTypes.LINK_LABEL)?.let {
                labels += it.getUnescapedTextInNode(content)
            }
        } else {
            current.children.forEach(pending::addLast)
        }
    }
    return labels
}

/**
 * The parse of [content], with [links] holding the links it defines.
 *
 * The first text of a reply, and a text that replaces it, is parsed at once, so it shows on its
 * first frame. A text that only grows the reply is parsed on a background thread while the last
 * parse stays on screen. Parses run one at a time, each on the latest text, so a reply that streams
 * in faster than it parses still shows its progress and never goes back to an older text.
 */
@Composable
private fun rememberParsedMarkdown(content: String, links: ReplyLinks): ParsedText {
    // A flavour per reply, as a parse of the replaced reply may still be running with its own.
    val flavour = remember(links) { GFMFlavourDescriptor() }
    val parsed = remember(links) { mutableStateOf(parse(content, links, flavour)) }
    val latest by rememberUpdatedState(content)
    LaunchedEffect(parsed) {
        snapshotFlow { latest }
            .conflate()
            .collect { next ->
                if (next != parsed.value.content) {
                    parsed.value =
                        withContext(Dispatchers.Default) {
                            // Stops the parse once the reply is replaced or leaves the screen.
                            val job = coroutineContext.job
                            parse(next, links, flavour, CancellationToken { job.ensureActive() })
                        }
                }
            }
    }
    return parsed.value
}

/** The parse of [content]: its tree, or the error that stopped it. */
private class ParsedText(val content: String, val tree: Result<ASTNode>)

// Parses [content] as the renderer does, storing the links it defines in [links].
private fun parse(
    content: String,
    links: ReplyLinks,
    flavour: MarkdownFlavourDescriptor,
    cancellation: CancellationToken = CancellationToken.NonCancellable,
): ParsedText {
    // As a CharSequence: the String overload is deprecated.
    val text: CharSequence = content
    val tree = runCatching {
        MarkdownParser(flavour, cancellationToken = cancellation).buildMarkdownTreeFromString(text)
    }
    tree.onFailure { if (it is CancellationException) throw it }
    tree.onSuccess { storeLinks(it, content, links) }
    return ParsedText(content, tree)
}

/**
 * Stores each link of [tree] in [links] by its label, in the order of the text, as the renderer
 * looks a link up by its label or address before it opens it.
 */
private fun storeLinks(tree: ASTNode, content: String, links: ReplyLinks) {
    val pending = ArrayDeque<ASTNode>()
    pending.addLast(tree)
    while (pending.isNotEmpty()) {
        val node = pending.removeLast()
        when (node.type) {
            MarkdownElementTypes.LINK_DEFINITION ->
                storeLink(node, MarkdownElementTypes.LINK_LABEL, content, links)
            MarkdownElementTypes.INLINE_LINK ->
                storeLink(node, MarkdownElementTypes.LINK_TEXT, content, links)
            MarkdownElementTypes.AUTOLINK -> {
                val address =
                    node.children.firstOrNull { it.type.name == MarkdownElementTypes.AUTOLINK.name }
                        ?: node
                val url = address.getUnescapedTextInNode(content)
                links.store(url, url)
            }
        }
        node.children.asReversed().forEach(pending::addLast)
    }
}

private fun storeLink(link: ASTNode, labelType: IElementType, content: String, links: ReplyLinks) {
    val label = link.findChildOfType(labelType)?.getUnescapedTextInNode(content) ?: return
    val destination =
        link.findChildOfType(MarkdownElementTypes.LINK_DESTINATION)?.getUnescapedTextInNode(content)
    links.store(label, destination)
}

/**
 * The reference links of a reply, kept while it only grows, such as while it streams in, and
 * replaced when its text is replaced, so a link from an earlier text never resolves.
 */
@Composable
private fun rememberReplyLinks(text: String): ReplyLinks {
    val lineage = remember { ReplyLineage() }
    return remember(text) {
        if (!text.startsWith(lineage.text)) lineage.links = ReplyLinks()
        lineage.text = text
        lineage.links
    }
}

private class ReplyLineage {
    var text: String = ""
    var links: ReplyLinks = ReplyLinks()
}

/** The links the parser finds in a reply, by label, as the renderer resolves reference links. */
private class ReplyLinks : ReferenceLinkHandler {
    // A growing reply is parsed on a background thread while the main thread reads the links.
    private val stored = ConcurrentHashMap<String, String>()

    override fun store(label: String, destination: String?) {
        stored[label.lowercase()] = destination.orEmpty()
    }

    override fun find(label: String): String = stored[label.lowercase()].orEmpty()
}

// The text unformatted, in the style the renderer gives a paragraph.
@Composable
private fun PlainText(text: String, modifier: Modifier) {
    Text(
        text = text,
        modifier = modifier,
        style = LocalMarkdownTypography.current.paragraph,
        color = LocalMarkdownColors.current.text,
    )
}

/**
 * Whether a line of [text] opens with more than [maxDepth] quote or list markers, such as `> > >`
 * or `- - -`, which nest a level each.
 */
internal fun hasLineNestedDeeperThan(text: String, maxDepth: Int): Boolean {
    var index = 0
    while (index < text.length) {
        var markers = 0
        while (true) {
            while (index < text.length && (text[index] == ' ' || text[index] == '\t')) index++
            val next = markerEnd(text, index) ?: break
            markers++
            index = next
        }
        if (markers > maxDepth) return true
        val lineEnd = text.indexOf('\n', index)
        if (lineEnd < 0) return false
        index = lineEnd + 1
    }
    return false
}

// Where the quote or list marker at [start] ends, or null when none starts there.
private fun markerEnd(text: String, start: Int): Int? {
    if (start >= text.length) return null
    val char = text[start]
    if (char == '>') return start + 1
    if (char == '-' || char == '*' || char == '+') return (start + 1).takeIf { isSpaceAt(text, it) }
    var end = start
    while (end < text.length && end - start < MaxOrderedMarkerDigits && text[end].isDigit()) end++
    val delimiter = text.getOrNull(end)
    if (end == start || (delimiter != '.' && delimiter != ')')) return null
    return (end + 1).takeIf { isSpaceAt(text, it) }
}

private fun isSpaceAt(text: String, index: Int) =
    index < text.length && (text[index] == ' ' || text[index] == '\t')

// CommonMark caps an ordered list marker at nine digits.
private const val MaxOrderedMarkerDigits = 9

/**
 * Whether [node] has a descendant more than [maxDepth] levels below it.
 *
 * @param node The root of a parsed Markdown tree.
 * @param maxDepth The deepest level allowed, counting [node]'s children as level 1.
 */
internal fun isNestedDeeperThan(node: ASTNode, maxDepth: Int): Boolean {
    // Walked with a stack of its own, as the tree can be deeper than the thread's.
    val pending = ArrayDeque<Pair<ASTNode, Int>>()
    pending.addLast(node to 0)
    while (pending.isNotEmpty()) {
        val (current, depth) = pending.removeLast()
        if (depth > maxDepth) return true
        current.children.forEach { pending.addLast(it to depth + 1) }
    }
    return false
}

// [this], with tables limited to the columns and rows that fit their limits.
private fun MarkdownComponents.withTableLimits(): MarkdownComponents {
    val table = this.table
    return object : MarkdownComponents by this {
        override val table: MarkdownComponent = { model ->
            val node =
                remember(model.node) { limitTable(model.node, MaxTableColumns, MaxTableCells) }
            table(model.copy(node = node))
        }
    }
}

/**
 * [table] with each row cut to as many cells as its header has, at most [maxColumns], and only the
 * rows, header included, that fit in [maxCells] cells. [table] itself when nothing is cut.
 */
internal fun limitTable(table: ASTNode, maxColumns: Int, maxCells: Int): ASTNode {
    val header = table.children.firstOrNull { it.type == GFMElementTypes.HEADER } ?: return table
    val columns = header.children.count { it.type == GFMTokenTypes.CELL }.coerceIn(1, maxColumns)
    val maxRows = (maxCells / columns).coerceAtLeast(1)
    var rows = 0
    var cut = false
    val children =
        table.children.mapNotNull { child ->
            when (child.type) {
                GFMElementTypes.HEADER,
                GFMElementTypes.ROW -> {
                    if (rows == maxRows) {
                        cut = true
                        null
                    } else {
                        rows++
                        limitRow(child, columns).also { if (it !== child) cut = true }
                    }
                }
                else -> child
            }
        }
    return if (cut) CutNode(table, children) else table
}

// [row] with only its first [columns] cells, or [row] itself when it has no more.
private fun limitRow(row: ASTNode, columns: Int): ASTNode {
    val cells = row.children.indices.filter { row.children[it].type == GFMTokenTypes.CELL }
    if (cells.size <= columns) return row
    return CutNode(row, row.children.take(cells[columns - 1] + 1))
}

/**
 * [original] with only [children]. Unlike the parser's nodes, it leaves the parent of each child as
 * it is, so the parsed tree stays whole.
 */
private class CutNode(original: ASTNode, override val children: List<ASTNode>) : ASTNode {
    override val type: IElementType = original.type
    override val startOffset: Int = original.startOffset
    override val endOffset: Int = children.lastOrNull()?.endOffset ?: original.startOffset
    override val parent: ASTNode? = original.parent
}
