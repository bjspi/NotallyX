package com.philkes.notallyx.presentation.widget

import android.text.Spanned
import android.text.style.URLSpan
import com.philkes.notallyx.presentation.view.note.MarkdownHeading
import com.philkes.notallyx.presentation.view.note.markdownHeadings
import com.philkes.notallyx.presentation.view.note.tableOfContents

/**
 * A row of a text note in the widget. A widget list cannot make single words tappable or scroll a
 * row to its top, so lines with links and chapters become rows of their own.
 */
sealed interface WidgetNoteRow {
    data object TocTitle : WidgetNoteRow

    /** @param section index of the entry, passed back when it is tapped */
    data class TocEntry(val heading: MarkdownHeading, val section: Int, val indented: Boolean) :
        WidgetNoteRow

    /** Leads from a chapter back to the whole note with its table of contents. */
    data object BackToContents : WidgetNoteRow

    /** @param links URLs in [text], a tap opens the link if there is exactly one */
    data class Text(val text: CharSequence, val links: List<String>) : WidgetNoteRow
}

/**
 * @param rendered the note's rendered body
 * @param showToc whether the note shows a table of contents
 * @param section index of the table of contents entry to start at, any other value shows the whole
 *   note
 */
fun widgetNoteRows(rendered: CharSequence, showToc: Boolean, section: Int): List<WidgetNoteRow> {
    if (rendered.isEmpty()) return emptyList()
    val entries = if (showToc) rendered.markdownHeadings().tableOfContents() else emptyList()
    val chunks = splitIntoChunks(rendered, entries.map { it.start })
    val start =
        entries.getOrNull(section)?.let { entry -> chunks.indexOfFirst { it.first == entry.start } }
    val textRows = chunks.map { (from, to) -> textRow(rendered, from, to) }
    if (start != null && start >= 0) {
        return listOf(WidgetNoteRow.BackToContents) + textRows.drop(start)
    }
    if (entries.isEmpty()) return textRows
    val topLevel = entries.minOf { it.level }
    val toc = entries.mapIndexed { index, heading ->
        WidgetNoteRow.TocEntry(heading, index, heading.level > topLevel)
    }
    return listOf(WidgetNoteRow.TocTitle) + toc + textRows
}

/**
 * Splits [text] at line starts into ranges as large as possible: a new range starts at each of
 * [chapterStarts] and each line containing a link is a range of its own.
 */
private fun splitIntoChunks(text: CharSequence, chapterStarts: List<Int>): List<Pair<Int, Int>> {
    val boundaries = sortedSetOf(0)
    chapterStarts.filterTo(boundaries) { it in 1 until text.length }
    if (text is Spanned) {
        var lineStart = 0
        while (lineStart < text.length) {
            val lineEnd = text.indexOf('\n', lineStart).let { if (it < 0) text.length else it }
            if (text.getSpans(lineStart, lineEnd, URLSpan::class.java).isNotEmpty()) {
                boundaries.add(lineStart)
                if (lineEnd + 1 < text.length) boundaries.add(lineEnd + 1)
            }
            lineStart = lineEnd + 1
        }
    }
    val starts = boundaries.toList()
    return starts.mapIndexed { index, from -> from to (starts.getOrNull(index + 1) ?: text.length) }
}

private fun textRow(rendered: CharSequence, from: Int, to: Int): WidgetNoteRow.Text {
    // The line break before the next row is replaced by the row boundary itself
    val end = if (to < rendered.length && rendered[to - 1] == '\n') to - 1 else to
    val text = rendered.subSequence(from, end)
    val links =
        (text as? Spanned)
            ?.getSpans(0, text.length, URLSpan::class.java)
            ?.mapNotNull { it.url }
            ?.distinct()
            .orEmpty()
    return WidgetNoteRow.Text(text, links)
}
