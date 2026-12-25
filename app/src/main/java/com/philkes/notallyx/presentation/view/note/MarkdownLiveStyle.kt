package com.philkes.notallyx.presentation.view.note

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.Editable
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.text.style.LeadingMarginSpan
import android.text.style.MetricAffectingSpan
import android.text.style.ReplacementSpan
import android.text.style.UpdateLayout
import com.philkes.notallyx.presentation.dp
import org.commonmark.ext.gfm.strikethrough.Strikethrough
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.BlockQuote
import org.commonmark.node.BulletList
import org.commonmark.node.Code
import org.commonmark.node.CustomNode
import org.commonmark.node.Delimited
import org.commonmark.node.Emphasis
import org.commonmark.node.FencedCodeBlock
import org.commonmark.node.Heading
import org.commonmark.node.Link
import org.commonmark.node.ListBlock
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import org.commonmark.node.StrongEmphasis
import org.commonmark.node.ThematicBreak
import org.commonmark.parser.IncludeSourceSpans
import org.commonmark.parser.Parser

/**
 * Live preview while editing Markdown: the text stays the Markdown source, spans only change how it
 * looks. Syntax such as `#` or `**` is hidden, except on the lines holding the cursor, so it can
 * still be edited there. None of these spans is saved, see [MarkdownLiveSpan].
 */
enum class LiveKind {
    /** Syntax that takes no space. */
    HIDE,
    HEADING,
    BOLD,
    ITALIC,
    STRIKE,
    CODE,
    /** Whole lines of code, including the fences around them. */
    CODE_BLOCK,
    /** A horizontal rule. */
    RULE,
    LINK,
    QUOTE,
    /** A list marker shown as a bullet. */
    BULLET,
    /** The lines of a list item, wrapped below its text. */
    LIST_ITEM,
    TASK_OPEN,
    TASK_DONE,
    /** A blank line, shown as low as in the preview. */
    BLANK,
}

/** @param level heading level for [LiveKind.HEADING], nesting depth for list items and markers */
data class LiveRange(val start: Int, val end: Int, val kind: LiveKind, val level: Int = 0) {
    /**
     * Whether this only shows while the cursor is elsewhere, as it replaces the source. A bullet
     * stays, it stands for a single character.
     */
    val replacesSource
        get() =
            kind == LiveKind.HIDE ||
                kind == LiveKind.TASK_OPEN ||
                kind == LiveKind.TASK_DONE ||
                kind == LiveKind.RULE
}

private val liveParser =
    Parser.builder()
        .extensions(listOf(StrikethroughExtension.create()))
        .includeSourceSpans(IncludeSourceSpans.BLOCKS_AND_INLINES)
        .build()

private val Node.start: Int?
    get() = sourceSpans.firstOrNull()?.inputIndex

private val Node.end: Int?
    get() = sourceSpans.lastOrNull()?.let { it.inputIndex + it.length }

/** The live preview styles of [source], see [applyMarkdownLiveStyle]. */
fun markdownLiveRanges(source: String): List<LiveRange> {
    val ranges = ArrayList<LiveRange>()
    fun add(start: Int, end: Int, kind: LiveKind, level: Int = 0) {
        if (start in 0 until end && end <= source.length) {
            ranges.add(LiveRange(start, end, kind, level))
        }
    }
    fun lineStart(offset: Int) = source.lastIndexOf('\n', offset - 1) + 1
    fun lineEnd(offset: Int) =
        source.indexOf('\n', offset).let { if (it < 0) source.length else it }

    val codeBlocks = ArrayList<IntRange>()
    liveParser
        .parse(source)
        .accept(
            object : AbstractVisitor() {
                override fun visit(heading: Heading) {
                    val start = heading.start
                    val end = heading.end
                    if (start != null && end != null) {
                        val contentStart = heading.firstChild?.start
                        val contentEnd = heading.lastChild?.end
                        if (contentStart != null && contentEnd != null) {
                            // ATX headings: hide "## " in front of the text
                            if (source[start] == '#') add(start, contentStart, LiveKind.HIDE)
                            add(contentStart, contentEnd, LiveKind.HEADING, heading.level)
                        }
                    }
                    visitChildren(heading)
                }

                override fun visit(emphasis: Emphasis) {
                    delimited(emphasis, LiveKind.ITALIC)
                    visitChildren(emphasis)
                }

                override fun visit(strong: StrongEmphasis) {
                    delimited(strong, LiveKind.BOLD)
                    visitChildren(strong)
                }

                override fun visit(node: CustomNode) {
                    if (node is Strikethrough) delimited(node, LiveKind.STRIKE)
                    visitChildren(node)
                }

                private fun delimited(node: Node, kind: LiveKind) {
                    val start = node.start ?: return
                    val end = node.end ?: return
                    val length = (node as? Delimited)?.openingDelimiter?.length ?: return
                    if (end - start <= 2 * length) return
                    add(start, start + length, LiveKind.HIDE)
                    add(start + length, end - length, kind)
                    add(end - length, end, LiveKind.HIDE)
                }

                override fun visit(code: Code) {
                    val start = code.start ?: return
                    val end = code.end ?: return
                    var ticks = 0
                    while (start + ticks < end && source[start + ticks] == '`') ticks++
                    if (ticks == 0 || end - start <= 2 * ticks) return
                    add(start, start + ticks, LiveKind.HIDE)
                    add(start + ticks, end - ticks, LiveKind.CODE)
                    add(end - ticks, end, LiveKind.HIDE)
                }

                override fun visit(link: Link) {
                    val start = link.start
                    val end = link.end
                    val textStart = link.firstChild?.start
                    val textEnd = link.lastChild?.end
                    // Only "[text](url)": hide the brackets and the URL around the text
                    if (
                        start != null &&
                            end != null &&
                            textStart != null &&
                            textEnd != null &&
                            source[start] == '['
                    ) {
                        add(start, textStart, LiveKind.HIDE)
                        add(textStart, textEnd, LiveKind.LINK)
                        add(textEnd, end, LiveKind.HIDE)
                    }
                    visitChildren(link)
                }

                override fun visit(quote: BlockQuote) {
                    val start = quote.start
                    val end = quote.end
                    if (start != null && end != null) {
                        add(
                            lineStart(start),
                            lineEnd((end - 1).coerceAtLeast(start)),
                            LiveKind.QUOTE,
                        )
                        quote.sourceSpans.forEach { span ->
                            val marker = source.indexOf('>', span.inputIndex)
                            if (marker in span.inputIndex until span.inputIndex + span.length) {
                                val space = if (source.getOrNull(marker + 1) == ' ') 1 else 0
                                add(marker, marker + 1 + space, LiveKind.HIDE)
                            }
                        }
                    }
                    visitChildren(quote)
                }

                override fun visit(item: ListItem) {
                    val start = item.start
                    val depth =
                        generateSequence(item.parent) { it.parent }.count { it is ListBlock } - 1
                    val lines = (item.firstChild as? Paragraph)?.sourceSpans.orEmpty()
                    if (start != null && lines.isNotEmpty()) {
                        val last = lines.last().let { it.inputIndex + it.length }
                        add(lineStart(start), lineEnd(last), LiveKind.LIST_ITEM, depth)
                        // The margin takes the place of the spaces in front of each line
                        (listOf(start) + lines.drop(1).map { it.inputIndex }).forEach { text ->
                            val line = lineStart(text)
                            if (source.substring(line, text).isBlank())
                                add(line, text, LiveKind.HIDE)
                        }
                    }
                    if (start != null && item.parent is BulletList && source[start] in "-*+") {
                        val task = TASK.find(source.substring(start, lineEnd(start)))
                        when {
                            task != null && task.groupValues[1] == " " ->
                                add(start, start + task.value.length, LiveKind.TASK_OPEN, depth)
                            task != null ->
                                add(start, start + task.value.length, LiveKind.TASK_DONE, depth)
                            else -> add(start, start + 1, LiveKind.BULLET, depth)
                        }
                    }
                    visitChildren(item)
                }

                override fun visit(block: FencedCodeBlock) {
                    val start = block.start ?: return
                    val end = block.end ?: return
                    add(start, end, LiveKind.CODE_BLOCK)
                    codeBlocks.add(start until end)
                }

                override fun visit(rule: ThematicBreak) {
                    add(rule.start ?: return, rule.end ?: return, LiveKind.RULE)
                }
            }
        )
    BLANK_LINE.findAll(source).forEach { line ->
        if (codeBlocks.none { line.range.first in it }) {
            add(line.range.first, line.range.last + 1, LiveKind.BLANK)
        }
    }
    return ranges
}

/** Also the blank lines of a quote. */
private val BLANK_LINE = Regex("""^[ \t>]*\n""", RegexOption.MULTILINE)

private val LIST_NUMBER = Regex("""[ \t]*\d+[.)]""")

private val TASK = Regex("""^[-*+] \[([ xX])] """)

/** Marks the spans of the live preview, so they can be replaced and are never saved. */
interface MarkdownLiveSpan

internal open class LiveHideSpan : ReplacementSpan(), MarkdownLiveSpan {
    override fun getSize(
        paint: Paint,
        text: CharSequence?,
        start: Int,
        end: Int,
        fm: Paint.FontMetricsInt?,
    ): Int {
        // Keeps the line height, else a line of only hidden syntax collapses and overlaps others
        fm?.let { paint.getFontMetricsInt(it) }
        return 0
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence?,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {}
}

/** Shows [symbol] in place of the source, such as a bullet for "-". */
private class LiveSymbolSpan(private val symbol: String, private val color: Int? = null) :
    ReplacementSpan(), MarkdownLiveSpan {
    override fun getSize(
        paint: Paint,
        text: CharSequence?,
        start: Int,
        end: Int,
        fm: Paint.FontMetricsInt?,
    ): Int {
        fm?.let {
            paint.getFontMetricsInt(it)
            // The symbol can come from another, taller font, which the preview makes room for
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                val line =
                    StaticLayout.Builder.obtain(symbol, 0, symbol.length, TextPaint(paint), 9999)
                        .setUseLineSpacingFromFallbacks(true)
                        .setIncludePad(false)
                        .build()
                it.ascent = minOf(it.ascent, line.getLineAscent(0))
                it.descent = maxOf(it.descent, line.getLineDescent(0))
            }
        }
        return paint.measureText(symbol).toInt()
    }

    override fun draw(
        canvas: Canvas,
        text: CharSequence?,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {
        val textColor = paint.color
        color?.let { paint.color = it }
        canvas.drawText(symbol, x, y.toFloat(), paint)
        paint.color = textColor
    }
}

private class LiveTypefaceSpan(
    private val style: Int,
    private val size: Float = 1f,
    private val color: Int? = null,
    private val font: Typeface? = null,
) : MetricAffectingSpan(), MarkdownLiveSpan {
    override fun updateDrawState(paint: TextPaint) {
        apply(paint)
        color?.let { paint.color = it }
    }

    override fun updateMeasureState(paint: TextPaint) = apply(paint)

    private fun apply(paint: TextPaint) {
        val current = paint.typeface ?: Typeface.DEFAULT
        paint.typeface = Typeface.create(font ?: current, current.style or style)
        paint.textSize *= size
    }
}

private class LiveMonospaceSpan : MetricAffectingSpan(), MarkdownLiveSpan {
    override fun updateDrawState(paint: TextPaint) = apply(paint)

    override fun updateMeasureState(paint: TextPaint) = apply(paint)

    private fun apply(paint: TextPaint) {
        paint.typeface = Typeface.MONOSPACE
    }
}

private class LiveStrikeSpan : CharacterStyle(), MarkdownLiveSpan {
    override fun updateDrawState(paint: TextPaint) {
        paint.isStrikeThruText = true
    }
}

private class LiveLinkSpan : CharacterStyle(), MarkdownLiveSpan {
    override fun updateDrawState(paint: TextPaint) {
        paint.color = paint.linkColor
        paint.isUnderlineText = true
    }
}

/**
 * The margins of a list item in the rendered preview, so that its text wraps at the same places.
 */
private class LiveListItemSpan(depth: Int) :
    LeadingMarginSpan.Standard(depth * 16.dp, (depth + 1) * 16.dp), UpdateLayout, MarkdownLiveSpan

private const val MIN_BLANK_LINE_SCALE = 0.25f

/**
 * Replaces the live preview spans of [text]. Syntax on the lines from [revealStart] to [revealEnd],
 * usually those with the cursor, stays visible so it can be edited.
 *
 * @param blankLineScale height of blank lines as in [renderMarkdown]. They never vanish here, the
 *   cursor has to fit in.
 * @param headingNumbers shown in front of the heading whose text starts at the key
 */
fun applyMarkdownLiveStyle(
    text: Editable,
    ranges: List<LiveRange>,
    revealStart: Int,
    revealEnd: Int,
    blankLineScale: Float = 1f,
    headingNumbers: Map<Int, String> = emptyMap(),
    look: MarkdownLook = MarkdownLook(),
) {
    fun headingSpan(level: Int) =
        LiveTypefaceSpan(
            Typeface.BOLD,
            look.style.headingSize(level),
            look.headingColor,
            look.headingFont,
        )
    text.getSpans(0, text.length, MarkdownLiveSpan::class.java).forEach { text.removeSpan(it) }
    val source = text.toString()
    val from = source.lastIndexOf('\n', (revealStart - 1).coerceAtLeast(-1)).let { it + 1 }
    val to =
        source.indexOf('\n', revealEnd.coerceIn(0, source.length)).let {
            if (it < 0) source.length else it
        }
    val headings = ranges.filter { it.kind == LiveKind.HEADING }.associateBy { it.start }
    ranges.forEach { range ->
        if (range.end > text.length) return@forEach
        val revealed = range.replacesSource && range.start <= to && range.end >= from
        val number = headingNumbers[range.end].takeIf { range.kind == LiveKind.HIDE }
        if (number != null) {
            // The number takes the place of the "#", or stands before it on the cursor line
            val symbol = LiveSymbolSpan(if (revealed) number + source[range.start] else number)
            val end = if (revealed) range.start + 1 else range.end
            text.setSpan(symbol, range.start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(
                headingSpan(headings[range.end]?.level ?: 0),
                range.start,
                range.end,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            return@forEach
        }
        if (revealed) return@forEach
        val accent = look.accent
        val span: Any =
            when (range.kind) {
                LiveKind.HIDE -> LiveHideSpan()
                LiveKind.HEADING -> headingSpan(range.level)
                LiveKind.BOLD -> LiveTypefaceSpan(Typeface.BOLD)
                LiveKind.ITALIC -> LiveTypefaceSpan(Typeface.ITALIC)
                LiveKind.STRIKE -> LiveStrikeSpan()
                LiveKind.CODE,
                LiveKind.CODE_BLOCK -> LiveMonospaceSpan()
                LiveKind.RULE -> MarkdownRuleSpan()
                LiveKind.LINK -> LiveLinkSpan()
                LiveKind.QUOTE -> quoteBox(look)
                LiveKind.BULLET -> LiveSymbolSpan(if (range.level == 0) "•" else "–", accent)
                LiveKind.LIST_ITEM -> LiveListItemSpan(range.level)
                LiveKind.TASK_OPEN -> LiveSymbolSpan("☐ ", accent)
                LiveKind.TASK_DONE -> LiveSymbolSpan("☑ ", accent)
                LiveKind.BLANK ->
                    LiveTypefaceSpan(Typeface.NORMAL, maxOf(blankLineScale, MIN_BLANK_LINE_SCALE))
            }
        text.setSpan(span, range.start, range.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        // The same look as in the rendered preview
        when (range.kind) {
            LiveKind.CODE -> text.setInlineCodeBox(range.start, range.end)
            LiveKind.CODE_BLOCK ->
                text.setSpan(
                    codeBox(look),
                    range.start,
                    range.end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            LiveKind.HEADING ->
                text.setSpan(
                    HeadingSpan(range.level, look),
                    source.lastIndexOf('\n', range.start - 1) + 1,
                    range.end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            LiveKind.QUOTE ->
                text.setSpan(
                    LiveTypefaceSpan(Typeface.ITALIC),
                    range.start,
                    range.end,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            LiveKind.LIST_ITEM -> {
                val number = LIST_NUMBER.matchAt(source, range.start)
                if (accent != null && number != null)
                    text.setSpan(
                        LiveTypefaceSpan(Typeface.NORMAL, color = accent),
                        range.start,
                        number.range.last + 1,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
            }
            else -> Unit
        }
    }
}

/** The headings of [source] by their position, as [markdownHeadings] has them of the rendering. */
fun List<LiveRange>.headings(source: String): List<MarkdownHeading> {
    val syntax = filter { it.kind == LiveKind.HIDE }.sortedByDescending { it.start }
    return filter { it.kind == LiveKind.HEADING }
        .map { heading ->
            val title = StringBuilder(source.substring(heading.start, heading.end))
            syntax
                .filter { it.start >= heading.start && it.end <= heading.end }
                .forEach { title.delete(it.start - heading.start, it.end - heading.start) }
            MarkdownHeading(heading.level, title.trim().toString(), heading.start)
        }
        .filter { it.title.isNotEmpty() }
}

/** Removes the live preview, for showing the plain Markdown source. */
fun removeMarkdownLiveStyle(text: Editable) {
    text.getSpans(0, text.length, MarkdownLiveSpan::class.java).forEach { text.removeSpan(it) }
}
