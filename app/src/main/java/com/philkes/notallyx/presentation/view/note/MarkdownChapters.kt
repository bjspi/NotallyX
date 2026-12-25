package com.philkes.notallyx.presentation.view.note

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.LeadingMarginSpan
import android.text.style.ReplacementSpan
import com.philkes.notallyx.presentation.dp

/** Center the tappable arrow in the margin beside the text, independently of heading size. */
internal class ChapterArrowSpan(private val width: Int) : ReplacementSpan() {
    override fun getSize(
        paint: Paint,
        text: CharSequence,
        start: Int,
        end: Int,
        fm: Paint.FontMetricsInt?,
    ) = width

    override fun draw(
        canvas: Canvas,
        text: CharSequence,
        start: Int,
        end: Int,
        x: Float,
        top: Int,
        y: Int,
        bottom: Int,
        paint: Paint,
    ) {
        val originalSize = paint.textSize
        paint.textSize = minOf(width, MAX_ARROW_DP.dp).toFloat()
        val left = x + (width - paint.measureText(text, start, end)) / 2
        canvas.drawText(text, start, end, left, y.toFloat(), paint)
        paint.textSize = originalSize
    }
}

private const val MAX_ARROW_DP = 18

/** Offsets in the unmodified rendering. A chapter includes all its subheadings. */
internal data class MarkdownChapter(
    val start: Int,
    val contentStart: Int,
    val end: Int,
    val title: String,
)

internal fun CharSequence.markdownChapters(headings: List<MarkdownHeading>): List<MarkdownChapter> {
    val ends = IntArray(MAX_TOC_DEPTH + 1) { length }
    return headings
        .asReversed()
        .mapNotNull { heading ->
            val end = ends[heading.level]
            ends.fill(heading.start, heading.level)
            val newline = indexOf('\n', heading.start)
            if (
                newline < 0 ||
                    newline + 1 >= end ||
                    (newline + 1 until end).all { this[it].isWhitespace() }
            )
                null
            else MarkdownChapter(heading.start, newline + 1, end, heading.title)
        }
        .asReversed()
}

internal fun List<MarkdownChapter>.revealedAt(
    offset: Int,
    folded: Set<Int>,
    includeHeading: Boolean,
): Set<Int> =
    folded -
        filter {
            offset < it.end && (offset >= it.contentStart || (includeHeading && offset == it.start))
        }
            .map { it.start }
            .toSet()

/**
 * The heading that stays at the top of the visible area while scrolling through its chapter.
 *
 * @param top where the heading itself is in the scrolled content
 * @param shift how far the next heading has pushed it out, 0 or negative
 */
internal data class StickyHeading(val index: Int, val top: Int, val shift: Int)

/**
 * @param headings from the top to the bottom of each heading in the scrolled content
 * @param end where the last chapter ends in the scrolled content
 * @param height of the view showing the sticky heading
 */
internal fun stickyHeading(
    headings: List<IntRange>,
    end: Int,
    scrollY: Int,
    height: Int,
): StickyHeading? {
    // A heading taller than the view scrolls on until the view covers the rest of it
    val index = headings.indexOfLast { scrollY > maxOf(it.first, it.last - height) }
    if (index < 0) return null
    val next = headings.getOrNull(index + 1)?.first ?: end
    val shift = minOf(0, next - scrollY - height)
    return StickyHeading(index, headings[index].first, shift).takeIf { shift > -height }
}

/** Source taps and widget jumps use offsets before numbers, arrows and folding are applied. */
internal class ChapterPreview(
    context: Context,
    rendered: CharSequence,
    entries: List<MarkdownTocEntry>,
    chapters: List<MarkdownChapter> = emptyList(),
    folded: Set<Int> = emptySet(),
    look: MarkdownLook = MarkdownLook(),
    arrow: ((chapter: MarkdownChapter, collapsed: Boolean) -> CharSequence)? = null,
    /** Makes the number of a foldable heading fold it too, like its arrow. */
    toggle: ((chapter: MarkdownChapter, collapsed: Boolean) -> Any)? = null,
) {
    private data class Segment(val original: Int, val visible: Int)

    private val segments = mutableListOf(Segment(0, 0))
    private val hidden = chapters.filter { it.start in folded }.map { it.contentStart until it.end }
    val text = SpannableStringBuilder()

    init {
        // Empty headings can be numbered, and deeper headings can fold without a number.
        val numbered = entries.associateBy { it.heading.start }
        val foldable = chapters.associateBy { it.start }
        var from = 0
        val headingLines = mutableListOf<Pair<Int, Int>>()
        for (start in (numbered.keys + foldable.keys).sorted()) {
            if (start < from) continue
            text.append(rendered, from, start)
            val chapter = foldable[start]
            val collapsed = start in folded
            val lineStart = text.length
            if (chapter != null && arrow != null) text.append(arrow(chapter, collapsed))
            numbered[start]?.let { entry ->
                val prefixStart = text.length
                text.append(entry.prefix(context, look))
                if (chapter != null && toggle != null) {
                    text.setSpan(
                        toggle(chapter, collapsed),
                        prefixStart,
                        text.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
            }
            val textStart = text.length
            segments.add(Segment(start, textStart))
            from = start
            if (chapter != null && collapsed) {
                // The newline separates two visible chapters. At the end it would leave a blank
                // line.
                val last = chapter.end == rendered.length
                text.append(
                    rendered,
                    from,
                    if (last) chapter.contentStart - 1 else chapter.contentStart,
                )
                from = chapter.end
                if (!last) segments.add(Segment(from, text.length))
            }
            headingLines.add(textStart to lineStart)
        }
        text.append(rendered, from, rendered.length)
        headingLines.forEach { (textStart, lineStart) -> text.stretchSpans(textStart, lineStart) }
    }

    /**
     * Android only draws the spans at the start of a paragraph, which is now the arrow or number.
     */
    private fun Editable.stretchSpans(from: Int, to: Int) {
        if (from == to) return
        getSpans(from, minOf(from + 1, length), LeadingMarginSpan::class.java)
            .filter { it is MarkdownLiveSpan && getSpanStart(it) == from }
            .forEach { setSpan(it, to, getSpanEnd(it), getSpanFlags(it)) }
    }

    /** Whether [offset] is inside a folded chapter, so it has no visible offset. */
    fun isFolded(offset: Int) = hidden.any { offset in it }

    fun visibleOffset(offset: Int): Int {
        val segment = segments.last { it.original <= offset }
        return (segment.visible + offset - segment.original).coerceAtMost(text.length)
    }

    fun originalOffset(offset: Int): Int {
        val index = segments.indexOfLast { it.visible <= offset }
        val segment = segments[index]
        val original = segment.original + offset - segment.visible
        return segments.getOrNull(index + 1)?.let { minOf(original, it.original) } ?: original
    }
}
