package com.philkes.notallyx.presentation.view.note

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.QuoteSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan
import androidx.core.text.HtmlCompat
import com.philkes.notallyx.R
import com.philkes.notallyx.data.model.BaseNote
import com.philkes.notallyx.data.model.NoteFormat
import com.philkes.notallyx.presentation.applySpans
import com.philkes.notallyx.presentation.dp
import com.philkes.notallyx.utils.findBareUrls
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.Document
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Heading
import org.commonmark.node.Image
import org.commonmark.node.IndentedCodeBlock
import org.commonmark.node.ListBlock
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.OrderedList
import org.commonmark.node.Paragraph
import org.commonmark.node.Text
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.CoreHtmlNodeRenderer
import org.commonmark.renderer.html.HtmlNodeRendererContext
import org.commonmark.renderer.html.HtmlRenderer

internal val markdownExtensions = listOf(StrikethroughExtension.create())
private val markdownParser =
    Parser.builder()
        .extensions(markdownExtensions)
        .includeSourceSpans(IncludeSourceSpans.BLOCKS)
        .build()
private val markdownRenderer =
    HtmlRenderer.builder()
        .extensions(markdownExtensions)
        .escapeHtml(true)
        .sanitizeUrls(true)
        .urlSanitizer(markdownUrlSanitizer)
        .softbreak("<br />")
        .nodeRendererFactory(::MarkdownHtmlRenderer)
        .build()

private const val LIST_INDENT_TAG = "notallylist"
private const val QUOTE_TAG = "notallyquote"
private const val CODE_TAG = "notallycode"
private const val CODE_BLOCK_TAG = "notallycodeblock"
private const val RULE_TAG = "notallyrule"
// Faint grey behind code, visible on light and dark backgrounds alike
internal const val CODE_BACKGROUND_COLOR = 0x33888888
internal val TASK_MARKER = Regex("""^\[([ xX])]\s+""")
private const val BLANK_LINE_TAG = "notallyblank"
private const val HEADING_TAG = "notallyheading"
private const val SOURCE_TAG = "notallysource"

// Android draws leading margins one after the other by priority, so those of outer blocks come
// first
private const val OUTER_QUOTE_PRIORITY = 200
private const val HEADING_PRIORITY = 100

/**
 * Marks where a block of the Markdown source starts in the rendered note, so that a position in the
 * rendering maps to the right place in the source, see [markdownSourceOffset].
 *
 * @param line zero-based line of the source the block starts at
 */
class MarkdownSourceSpan(val line: Int)

/** Marks the text of a Markdown heading in the rendered note, used for its table of contents. */
class MarkdownHeadingSpan(val level: Int)

/** A heading of a rendered Markdown note, [start] is its offset in the rendered text. */
data class MarkdownHeading(val level: Int, val title: String, val start: Int)

/** Headings of a note rendered by [renderMarkdown], in the order they appear. */
fun CharSequence.markdownHeadings(): List<MarkdownHeading> {
    if (this !is Spanned) return emptyList()
    return getSpans(0, length, MarkdownHeadingSpan::class.java)
        .map { span ->
            val start = getSpanStart(span)
            MarkdownHeading(span.level, substring(start, getSpanEnd(span)).trim(), start)
        }
        .filter { it.title.isNotEmpty() }
        .sortedBy { it.start }
}

const val MAX_TOC_DEPTH = 6

data class MarkdownTocEntry(val heading: MarkdownHeading, val number: String, val indent: Int)

internal fun MarkdownTocEntry.prefix(context: Context, look: MarkdownLook): CharSequence =
    SpannableStringBuilder(context.getString(R.string.table_of_contents_entry, number, "")).apply {
        styleHeading(heading.level, 0, length, look)
    }

private fun Editable.styleHeading(level: Int, start: Int, end: Int, look: MarkdownLook) {
    val spans =
        listOfNotNull(
            RelativeSizeSpan(look.style.headingSize(level)),
            StyleSpan(Typeface.BOLD),
            look.headingColor?.let(::ForegroundColorSpan),
        )
    spans.forEach { setSpan(it, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE) }
    val font =
        if (look.drawn) look.headingFont?.let(::FontSpan)
        else look.style.widgetHeadingFont?.let(::TypefaceSpan)
    // Code in a heading keeps its own font, which is applied later
    if (font != null)
        setSpan(font, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE or Spanned.SPAN_PRIORITY)
}

/** Depth is relative to the shallowest heading, so a note can start at ## or deeper. */
fun List<MarkdownHeading>.tableOfContents(depth: Int): List<MarkdownTocEntry> {
    if (depth <= 0) return emptyList()
    val topLevel = minOfOrNull { it.level } ?: return emptyList()
    val levels = mutableListOf<Int>()
    val counters = IntArray(MAX_TOC_DEPTH)
    return filter { it.level - topLevel < depth }
        .map { heading ->
            // Count actual ancestors so a jump from # to ### never introduces a zero chapter.
            while (levels.isNotEmpty() && levels.last() >= heading.level) levels.removeLast()
            val indent = levels.size
            levels.add(heading.level)
            counters[indent]++
            counters.fill(0, indent + 1)
            MarkdownTocEntry(heading, counters.take(indent + 1).joinToString("."), indent)
        }
}

/** @param blankLineScale height of blank Markdown lines relative to a regular text line */
internal fun BaseNote.renderedBody(
    blankLineScale: Float = 1f,
    look: MarkdownLook = MarkdownLook(),
): CharSequence =
    if (format == NoteFormat.MARKDOWN) renderMarkdown(body, blankLineScale, look = look)
    else body.applySpans(spans)

/**
 * @param blankLineScale height of blank lines relative to a regular text line, 0 hides them
 * @param leadingBlankLines whether to keep blank lines at the start, as the editor shows them
 */
internal fun renderMarkdown(
    body: String,
    blankLineScale: Float = 1f,
    leadingBlankLines: Boolean = false,
    look: MarkdownLook = MarkdownLook(),
): CharSequence {
    val html = markdownRenderer.render(markdownParser.parse(body))
    var itemStart = 0
    var ruleStart = 0
    val drawnSpans = mutableListOf<DrawnSpan>()
    val quoteStarts = ArrayDeque<Int>()
    val codeStarts = ArrayDeque<Int>()
    val codeRanges = mutableListOf<IntRange>()
    val inlineCode = mutableListOf<IntRange>()
    val headingStarts = ArrayDeque<Int>()
    val rendered =
        HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_COMPACT, null) { opening, tag, text, _
            ->
            if (tag.startsWith(SOURCE_TAG)) {
                val line = tag.removePrefix(SOURCE_TAG).toIntOrNull()
                if (opening && line != null) {
                    text.setSpan(
                        MarkdownSourceSpan(line),
                        text.length,
                        text.length,
                        Spanned.SPAN_MARK_MARK,
                    )
                }
                return@fromHtml
            }
            when (tag) {
                BLANK_LINE_TAG -> {
                    if (!opening && blankLineScale > 0f) text.appendBlankLine(blankLineScale)
                    return@fromHtml
                }
                RULE_TAG -> {
                    if (opening) {
                        ruleStart = text.length
                    } else {
                        drawnSpans.add(DrawnSpan(MarkdownRuleSpan(), ruleStart, text.length))
                    }
                    return@fromHtml
                }
                CODE_TAG,
                CODE_BLOCK_TAG -> {
                    if (opening) {
                        codeStarts.addLast(text.length)
                    } else {
                        val start = codeStarts.removeLastOrNull() ?: return@fromHtml
                        if (text.length > start) {
                            codeRanges.add(start until text.length)
                            text.setSpan(
                                TypefaceSpan("monospace"),
                                start,
                                text.length,
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                            when {
                                !look.drawn ->
                                    text.setSpan(
                                        BackgroundColorSpan(CODE_BACKGROUND_COLOR),
                                        start,
                                        text.length,
                                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                                    )
                                tag == CODE_BLOCK_TAG ->
                                    drawnSpans.add(DrawnSpan(codeBox(look), start, text.length))
                                else -> inlineCode.add(start until text.length)
                            }
                        }
                    }
                    return@fromHtml
                }
                QUOTE_TAG -> {
                    if (opening) {
                        quoteStarts.addLast(text.length)
                    } else {
                        val start = quoteStarts.removeLastOrNull() ?: return@fromHtml
                        var end = text.length
                        while (end > start && text[end - 1] == '\n') end--
                        if (end > start) {
                            text.setSpan(
                                StyleSpan(Typeface.ITALIC),
                                start,
                                end,
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                            val priority = OUTER_QUOTE_PRIORITY - quoteStarts.size
                            if (look.drawn)
                                drawnSpans.add(DrawnSpan(quoteBox(look), start, end, priority))
                            else text.setQuoteStripe(start, text.length, look)
                        }
                    }
                    return@fromHtml
                }
            }
            if (tag.startsWith(HEADING_TAG)) {
                val level = tag.removePrefix(HEADING_TAG).toIntOrNull() ?: return@fromHtml
                if (opening) {
                    headingStarts.addLast(text.length)
                } else {
                    var start = headingStarts.removeLastOrNull() ?: return@fromHtml
                    var end = text.length
                    // The heading's block element adds line breaks around its text
                    while (start < end && text[start] == '\n') start++
                    while (end > start && text[end - 1] == '\n') end--
                    if (end > start) {
                        text.styleHeading(level, start, end, look)
                        drawnSpans.add(
                            DrawnSpan(HeadingSpan(level, look), start, end, HEADING_PRIORITY)
                        )
                        text.setSpan(
                            MarkdownHeadingSpan(level),
                            start,
                            end,
                            Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                        )
                    }
                }
                return@fromHtml
            }
            if (!tag.startsWith(LIST_INDENT_TAG)) return@fromHtml
            val depth = tag.removePrefix(LIST_INDENT_TAG).toIntOrNull() ?: return@fromHtml
            if (opening) {
                itemStart = text.length
            } else if (text.length > itemStart) {
                val firstLineMargin = depth * 16.dp
                text.setSpan(
                    LeadingMarginSpan.Standard(firstLineMargin, firstLineMargin + 16.dp),
                    itemStart,
                    text.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
                val markerEnd = text.indexOf(' ', itemStart)
                val accent = look.accent
                if (accent != null && markerEnd > itemStart) {
                    text.setSpan(
                        ForegroundColorSpan(accent),
                        itemStart,
                        markerEnd,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            }
        }
    val text =
        SpannableStringBuilder(rendered)
            .apply {
                linkBareUrls(codeRanges)
                if (look.drawn) setDrawnSpans(drawnSpans)
                inlineCode.forEach { setInlineCodeBox(it.first, it.last + 1) }
            }
            .trimEnd('\n')
    if (!leadingBlankLines || blankLineScale <= 0f || text.isEmpty()) return text
    // HtmlCompat drops line breaks at the start
    val blankLines = body.lineSequence().takeWhile { it.isBlank() }.count()
    if (blankLines == 0) return text
    return SpannableStringBuilder()
        .apply { repeat(blankLines) { appendBlankLine(blankLineScale) } }
        .append(text)
}

private fun Editable.appendBlankLine(scale: Float) {
    val start = length
    append('\n')
    if (scale != 1f)
        setSpan(RelativeSizeSpan(scale), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
}

/** A block of the note: its range in the rendering and in the Markdown source. */
private data class MarkdownBlock(
    val renderedStart: Int,
    val renderedEnd: Int,
    val sourceStart: Int,
    val sourceEnd: Int,
)

private fun markdownBlocks(rendered: CharSequence, source: String): List<MarkdownBlock> {
    val lineStarts = buildList {
        add(0)
        source.forEachIndexed { index, char -> if (char == '\n') add(index + 1) }
    }
    val marks =
        (rendered as? Spanned)
            ?.let { text ->
                text.getSpans(0, text.length, MarkdownSourceSpan::class.java).map {
                    text.getSpanStart(it) to lineStarts.getOrElse(it.line) { source.length }
                }
            }
            .orEmpty()
            .sortedBy { it.first }
    if (marks.isEmpty()) return listOf(MarkdownBlock(0, rendered.length, 0, source.length))
    return buildList {
        if (marks.first().first > 0)
            add(MarkdownBlock(0, marks.first().first, 0, marks.first().second))
        marks.forEachIndexed { index, (renderedStart, sourceStart) ->
            val next = marks.getOrNull(index + 1)
            val sourceEnd = next?.second?.takeIf { it >= sourceStart } ?: source.length
            add(
                MarkdownBlock(renderedStart, next?.first ?: rendered.length, sourceStart, sourceEnd)
            )
        }
    }
}

private val WORD_SEPARATORS = charArrayOf(' ', '\n', '\u00A0', '\t')

/**
 * The position in [to] that matches [offset] in [from], both covering the same block. Finds the
 * word at [offset] near its proportional position, so Markdown syntax does not shift it.
 */
private fun matchInBlock(
    from: CharSequence,
    fromStart: Int,
    fromEnd: Int,
    to: CharSequence,
    toStart: Int,
    toEnd: Int,
    offset: Int,
): Int {
    val fromLength = (fromEnd - fromStart).coerceAtLeast(1)
    val estimate =
        (toStart + (offset - fromStart).toLong() * (toEnd - toStart) / fromLength)
            .toInt()
            .coerceIn(toStart, toEnd)
    val text = from.toString()
    val wordStart =
        (text.lastIndexOfAny(WORD_SEPARATORS, (offset - 1).coerceAtLeast(0)) + 1).let {
            if (offset == 0) 0 else it
        }
    val wordEnd = text.indexOfAny(WORD_SEPARATORS, offset).let { if (it < 0) text.length else it }
    val word = text.substring(wordStart.coerceAtMost(wordEnd), wordEnd)
    if (word.isBlank()) return estimate
    val target = to.subSequence(toStart, toEnd).toString()
    val match =
        generateSequence(target.indexOf(word).takeIf { it >= 0 }) { previous ->
                target.indexOf(word, previous + 1).takeIf { it >= 0 }
            }
            .minByOrNull { kotlin.math.abs(toStart + it - estimate) } ?: return estimate
    return toStart + match + (offset - wordStart).coerceIn(0, word.length)
}

/** Maps [offset] in a note rendered by [renderMarkdown] to the matching position in [source]. */
fun markdownSourceOffset(rendered: CharSequence, source: String, offset: Int): Int {
    if (source.isEmpty()) return 0
    val position = offset.coerceIn(0, rendered.length)
    val block =
        markdownBlocks(rendered, source).lastOrNull { it.renderedStart <= position } ?: return 0
    return matchInBlock(
            rendered,
            block.renderedStart,
            block.renderedEnd,
            source,
            block.sourceStart,
            block.sourceEnd,
            position,
        )
        .coerceIn(0, source.length)
}

/** The inverse of [markdownSourceOffset]: maps [sourceOffset] to the rendered note. */
fun markdownRenderedOffset(rendered: CharSequence, source: String, sourceOffset: Int): Int {
    if (rendered.isEmpty()) return 0
    val position = sourceOffset.coerceIn(0, source.length)
    val block =
        markdownBlocks(rendered, source).lastOrNull { it.sourceStart <= position } ?: return 0
    return matchInBlock(
            source,
            block.sourceStart,
            block.sourceEnd,
            rendered,
            block.renderedStart,
            block.renderedEnd,
            position,
        )
        .coerceIn(0, rendered.length)
}

/** Links URLs written as plain text, as in GitHub Markdown, except inside code. */
private fun SpannableStringBuilder.linkBareUrls(codeRanges: List<IntRange>) {
    findBareUrls().forEach { url ->
        val inCode = codeRanges.any { url.start <= it.last && url.end > it.first }
        if (inCode || getSpans(url.start, url.end, URLSpan::class.java).isNotEmpty()) return@forEach
        setSpan(URLSpan(url.url), url.start, url.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }
}

// HtmlCompat supports only a subset of HTML that can become Android text spans.
private class MarkdownHtmlRenderer(context: HtmlNodeRendererContext) :
    CoreHtmlNodeRenderer(context) {
    private val writer = context.writer
    private var itemNumber: Int? = null
    private var listDepth = -1

    override fun visit(document: Document) = renderBlocks(document.firstChild)

    // Rendered as a custom tag: HtmlCompat's blockquote uses the platform's bright blue stripe
    override fun visit(quote: BlockQuote) {
        writer.tag("div")
        writer.tag(QUOTE_TAG)
        renderBlocks(quote.firstChild)
        writer.tag("/$QUOTE_TAG")
        writer.tag("/div")
    }

    private fun renderBlocks(first: Node?, precedingLine: Int? = null) {
        var previousLine = precedingLine
        generateSequence(first) { it.next }
            .forEach { block ->
                val spans = block.sourceSpans
                val firstLine = spans.firstOrNull()?.lineIndex
                val end = previousLine
                if (firstLine != null && end != null) {
                    // HtmlCompat supplies one newline between adjacent blocks in compact mode.
                    repeat((firstLine - end - 1).coerceAtLeast(0)) {
                        writer.raw("<$BLANK_LINE_TAG></$BLANK_LINE_TAG>")
                    }
                }
                if (firstLine != null) writer.raw("<$SOURCE_TAG$firstLine></$SOURCE_TAG$firstLine>")
                context.render(block)
                previousLine = spans.lastOrNull()?.lineIndex ?: previousLine
            }
    }

    override fun visit(code: Code) {
        writer.tag(CODE_TAG)
        writer.text(code.literal.replace(' ', '\u00a0'))
        writer.tag("/$CODE_TAG")
    }

    override fun visit(block: FencedCodeBlock) = codeBlock(block.literal)

    override fun visit(block: IndentedCodeBlock) = codeBlock(block.literal)

    private fun codeBlock(text: String) {
        writer.tag("div")
        writer.tag(CODE_BLOCK_TAG)
        text.removeSuffix("\n").split('\n').forEachIndexed { index, line ->
            if (index > 0) writer.raw("<br />")
            writer.text(line.replace("\t", "    ").replace(' ', '\u00a0'))
        }
        writer.tag("/$CODE_BLOCK_TAG")
        writer.tag("/div")
    }

    // Keep inline image markers as text, InlineImages.render shows them as images afterwards
    override fun visit(image: Image) {
        val marker = InlineImages.markerOfDestination(image.destination)
        if (marker != null) writer.text(marker) else visitChildren(image)
    }

    // The marker sits inside the heading: before the block element the HTML parser would nest it
    // around all following text
    override fun visit(heading: Heading) {
        val marker = "$HEADING_TAG${heading.level}"
        writer.line()
        // Use a neutral block so HtmlCompat doesn't multiply our heading sizes by its own.
        writer.tag("div")
        writer.tag(marker)
        visitChildren(heading)
        writer.tag("/$marker")
        writer.tag("/div")
        writer.line()
    }

    override fun visit(breakNode: ThematicBreak) {
        writer.raw("<div><$RULE_TAG>────</$RULE_TAG></div>")
    }

    override fun visit(list: OrderedList) = renderList(list, list.markerStartNumber ?: 1)

    override fun visit(list: BulletList) = renderList(list, null)

    private fun renderList(list: ListBlock, firstNumber: Int?) {
        val outerItemNumber = itemNumber
        itemNumber = firstNumber
        listDepth++
        renderBlocks(list.firstChild)
        listDepth--
        itemNumber = outerItemNumber
    }

    override fun visit(item: ListItem) {
        val number = itemNumber
        // GFM task entries such as "- [x] Done" show a checkbox instead of the bullet
        val taskText = (item.firstChild as? Paragraph)?.firstChild as? Text
        val task = taskText?.literal?.let(TASK_MARKER::find)
        val marker =
            when {
                task != null -> if (task.groupValues[1] == " ") "☐" else "☑"
                number != null -> "$number."
                listDepth == 0 -> "•"
                else -> "–"
            }
        if (task != null) taskText.literal = taskText.literal.substring(task.range.last + 1)
        if (number != null) itemNumber = number + 1

        val indentTag = "$LIST_INDENT_TAG$listDepth"
        writer.tag("div")
        writer.tag(indentTag)
        writer.text("$marker ")
        val first = item.firstChild
        if (first is Paragraph) visitChildren(first)
        writer.raw("<br />")
        writer.tag("/$indentTag")
        writer.tag("/div")

        val remaining = if (first is Paragraph) first.next else first
        renderBlocks(remaining, (first as? Paragraph)?.sourceSpans?.lastOrNull()?.lineIndex)
    }
}

/** Marks a quote with a thin stripe that also renders in widgets. */
private fun Editable.setQuoteStripe(start: Int, end: Int, look: MarkdownLook) {
    // Insets the stripe from the edge so it sits close to the text. Set first: Android draws
    // leading margins in span order, each after the previous ones.
    setSpan(LeadingMarginSpan.Standard(6.dp), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    val color = look.accent ?: QUOTE_STRIPE_COLOR
    val stripe =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) QuoteSpan(color, 3.dp, 6.dp)
        else QuoteSpan(color)
    setSpan(stripe, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
}

/** A span for [MarkdownLook.drawn], higher priorities come first. */
private class DrawnSpan(val span: Any, val start: Int, val end: Int, val priority: Int = 0)

/**
 * Only for the finished text: HtmlCompat stretches all spans of paragraphs to whole lines, without
 * their priority.
 */
private fun Editable.setDrawnSpans(spans: List<DrawnSpan>) = spans.forEach {
    val priority = it.priority.coerceAtLeast(0) shl Spanned.SPAN_PRIORITY_SHIFT
    if (it.end > it.start)
        setSpan(it.span, it.start, it.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE or priority)
}
