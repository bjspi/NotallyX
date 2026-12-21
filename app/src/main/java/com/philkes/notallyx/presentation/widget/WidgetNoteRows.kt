package com.philkes.notallyx.presentation.widget

import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.URLSpan
import com.philkes.notallyx.presentation.view.note.InlineImage
import com.philkes.notallyx.presentation.view.note.InlineImages
import com.philkes.notallyx.presentation.view.note.MarkdownTocEntry
import com.philkes.notallyx.presentation.view.note.markdownChapters
import com.philkes.notallyx.presentation.view.note.markdownHeadings
import com.philkes.notallyx.presentation.view.note.tableOfContents

/**
 * The launcher reports the tapped row, without touch coordinates. Give each line its own row so a
 * tap can open the same passage even when the editor wraps text at a different width.
 */
sealed interface WidgetNoteRow {
    data object TocTitle : WidgetNoteRow

    /** @param section index of the entry, passed back when it is tapped */
    data class TocEntry(val entry: MarkdownTocEntry, val section: Int) : WidgetNoteRow

    /** Leads from a chapter back to the whole note with its table of contents. */
    data object BackToContents : WidgetNoteRow

    /**
     * @param start offset in the full rendered body, even when showing a single chapter
     * @param links URLs in [text], a tap opens the link if there is exactly one
     */
    data class Text(
        val text: CharSequence,
        val start: Int,
        val links: List<String>,
        val collapsed: Boolean? = null,
        val entry: MarkdownTocEntry? = null,
    ) : WidgetNoteRow

    /** A line holding nothing but an image, [start] as in [Text]. */
    data class Image(val image: InlineImage, val start: Int) : WidgetNoteRow
}

/**
 * @param rendered the note's rendered body
 * @param tocDepth number of heading levels to display, zero hides the contents
 * @param section index of the table of contents entry to start at, any other value shows the whole
 *   note
 */
fun widgetNoteRows(
    rendered: CharSequence,
    tocDepth: Int,
    section: Int,
    folded: Set<Int>? = null,
): List<WidgetNoteRow> {
    if (rendered.isEmpty()) return emptyList()
    val headings = if (tocDepth > 0 || folded != null) rendered.markdownHeadings() else emptyList()
    val entries = headings.tableOfContents(tocDepth)
    val numbered = entries.associateBy { it.heading.start }
    val chapters =
        if (folded != null) rendered.markdownChapters(headings).associateBy { it.start }
        else emptyMap()
    val chapter = entries.getOrNull(section)
    return buildList {
        if (chapter != null) {
            add(WidgetNoteRow.BackToContents)
        } else if (entries.isNotEmpty()) {
            add(WidgetNoteRow.TocTitle)
            entries.forEachIndexed { index, entry -> add(WidgetNoteRow.TocEntry(entry, index)) }
        }
        var start = chapter?.heading?.start ?: 0
        while (true) {
            val end = rendered.indexOf('\n', start)
            val current = chapters[start]
            val collapsed = current?.let { start in folded.orEmpty() }
            val lineEnd = if (end < 0) rendered.length else end
            val image = InlineImages.lineImage(rendered, start, lineEnd)
            add(
                if (image != null) WidgetNoteRow.Image(image, start)
                else textRow(rendered, start, lineEnd, collapsed, numbered[start])
            )
            if (end < 0) break
            start =
                if (collapsed == true) {
                    if (current.end == rendered.length) break
                    current.end
                } else end + 1
        }
    }
}

private fun textRow(
    rendered: CharSequence,
    from: Int,
    end: Int,
    collapsed: Boolean?,
    entry: MarkdownTocEntry?,
): WidgetNoteRow.Text {
    // Markdown stores blank-line height on the newline. Keep its spans on an invisible character
    // since an empty TextView would always occupy a full line.
    val text =
        if (from == end && end < rendered.length && rendered is Spanned) {
            SpannableStringBuilder(rendered, from, end + 1).replace(0, 1, "\u200B")
        } else rendered.subSequence(from, end)
    val links =
        (text as? Spanned)
            ?.getSpans(0, text.length, URLSpan::class.java)
            ?.mapNotNull { it.url }
            ?.distinct()
            .orEmpty()
    return WidgetNoteRow.Text(text, from, links, collapsed, entry)
}
