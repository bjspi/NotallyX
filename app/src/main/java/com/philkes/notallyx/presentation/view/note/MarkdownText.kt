package com.philkes.notallyx.presentation.view.note

import android.content.Context
import android.graphics.Typeface
import android.os.Build
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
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

private val markdownExtensions = listOf(StrikethroughExtension.create())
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
        .softbreak("<br />")
        .nodeRendererFactory(::MarkdownHtmlRenderer)
        .build()

private const val LIST_INDENT_TAG = "notallylist"
private const val QUOTE_TAG = "notallyquote"
private const val CODE_TAG = "notallycode"
// Faint grey behind code, visible on light and dark backgrounds alike
private const val CODE_BACKGROUND_COLOR = 0x33888888
private val TASK_MARKER = Regex("""^\[([ xX])]\s+""")
private const val BLANK_LINE_TAG = "notallyblank"
private const val HEADING_TAG = "notallyheading"
// Neutral half-transparent grey that reads as a subtle accent on light and dark backgrounds
private const val QUOTE_STRIPE_COLOR = 0x80888888.toInt()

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

internal fun MarkdownTocEntry.prefix(context: Context): CharSequence =
    SpannableStringBuilder(context.getString(R.string.table_of_contents_entry, number, "")).apply {
        styleHeading(heading.level, 0, length)
    }

private fun Editable.styleHeading(level: Int, start: Int, end: Int) {
    val size =
        when (level) {
            1 -> 1.85f
            2 -> 1.35f
            3 -> 1.2f
            4 -> 1.1f
            5 -> 1.05f
            else -> 1f
        }
    setSpan(RelativeSizeSpan(size), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    setSpan(StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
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
internal fun BaseNote.renderedBody(blankLineScale: Float = 1f): CharSequence =
    if (format == NoteFormat.MARKDOWN) renderMarkdown(body, blankLineScale)
    else body.applySpans(spans)

/** @param blankLineScale height of blank lines relative to a regular text line, 0 hides them */
internal fun renderMarkdown(body: String, blankLineScale: Float = 1f): CharSequence {
    val html = markdownRenderer.render(markdownParser.parse(body))
    var itemStart = 0
    val quoteStarts = ArrayDeque<Int>()
    val codeStarts = ArrayDeque<Int>()
    val codeRanges = mutableListOf<IntRange>()
    val headingStarts = ArrayDeque<Int>()
    val rendered =
        HtmlCompat.fromHtml(html, HtmlCompat.FROM_HTML_MODE_COMPACT, null) { opening, tag, text, _
            ->
            when (tag) {
                BLANK_LINE_TAG -> {
                    if (!opening && blankLineScale > 0f) {
                        val start = text.length
                        text.append('\n')
                        if (blankLineScale != 1f) {
                            text.setSpan(
                                RelativeSizeSpan(blankLineScale),
                                start,
                                text.length,
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                        }
                    }
                    return@fromHtml
                }
                CODE_TAG -> {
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
                            text.setSpan(
                                BackgroundColorSpan(CODE_BACKGROUND_COLOR),
                                start,
                                text.length,
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                        }
                    }
                    return@fromHtml
                }
                QUOTE_TAG -> {
                    if (opening) {
                        quoteStarts.addLast(text.length)
                    } else {
                        val start = quoteStarts.removeLastOrNull() ?: return@fromHtml
                        if (text.length > start) text.setQuoteSpans(start, text.length)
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
                        text.styleHeading(level, start, end)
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
            }
        }
    return SpannableStringBuilder(rendered).apply { linkBareUrls(codeRanges) }.trimEnd('\n')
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
        writer.tag(CODE_TAG)
        text.removeSuffix("\n").split('\n').forEachIndexed { index, line ->
            if (index > 0) writer.raw("<br />")
            writer.text(line.replace("\t", "    ").replace(' ', '\u00a0'))
        }
        writer.tag("/$CODE_TAG")
        writer.tag("/div")
    }

    override fun visit(image: Image) = visitChildren(image)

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
        writer.raw("<div>────</div>")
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

/** Marks a quote with a thin muted stripe and italic text; both spans also render in widgets. */
private fun Editable.setQuoteSpans(start: Int, end: Int) {
    val stripe =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            QuoteSpan(QUOTE_STRIPE_COLOR, 3.dp, 12.dp)
        } else QuoteSpan(QUOTE_STRIPE_COLOR)
    setSpan(stripe, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    setSpan(StyleSpan(Typeface.ITALIC), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
}
