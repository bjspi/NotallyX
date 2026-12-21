package com.philkes.notallyx.presentation.widget

import android.text.Spanned
import android.text.style.RelativeSizeSpan
import com.philkes.notallyx.presentation.view.note.renderMarkdown
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class WidgetNoteRowsTest {

    private val rendered =
        renderMarkdown("# One\nFirst\nhttps://a.com\nAfter\n## Two\nSecond\n### Deep\nEnd")

    @Test
    fun eachLineOpensAtItsUtf16OffsetIncludingBlankAndRepeatedLines() {
        val rows =
            widgetNoteRows("🙂\n\nsame\nsame\n", tocDepth = 0, section = -1)
                .filterIsInstance<WidgetNoteRow.Text>()
        assertEquals(listOf("🙂", "", "same", "same", ""), rows.map { it.text.toString() })
        assertEquals(listOf(0, 3, 4, 9, 14), rows.map { it.start })
    }

    @Test
    fun keepsMarkdownBlankLineHeightAndFollowingOffset() {
        val text = renderMarkdown("One\n\nTwo", blankLineScale = 0.5f)
        val rows =
            widgetNoteRows(text, tocDepth = 0, section = -1).filterIsInstance<WidgetNoteRow.Text>()
        val blank = rows[1].text as Spanned
        assertEquals(
            0.5f,
            blank.getSpans(0, blank.length, RelativeSizeSpan::class.java).single().sizeChange,
        )
        assertEquals(text.indexOf("Two"), rows[2].start)
    }

    @Test
    fun putsLinkLinesIntoTheirOwnRow() {
        val rows = widgetNoteRows(rendered, tocDepth = 0, section = -1)

        val texts = rows.map { (it as WidgetNoteRow.Text).text.toString() }
        assertEquals(rendered.toString().lines(), texts)
        assertEquals(listOf("https://a.com"), (rows[2] as WidgetNoteRow.Text).links)
    }

    @Test
    fun startsWithTableOfContentsAndSplitsAtChapters() {
        val rows = widgetNoteRows(rendered, tocDepth = 2, section = -1)

        assertEquals(WidgetNoteRow.TocTitle, rows[0])
        val entries = rows.filterIsInstance<WidgetNoteRow.TocEntry>()
        assertEquals(listOf("One", "Two"), entries.map { it.entry.heading.title })
        assertEquals(listOf("1", "1.1"), entries.map { it.entry.number })
        val texts = rows.filterIsInstance<WidgetNoteRow.Text>().map { it.text.toString() }
        assertEquals(
            rendered.toString().lines(),
            texts,
        )
    }

    @Test
    fun startsAtTheChosenChapter() {
        val rows = widgetNoteRows(rendered, tocDepth = 2, section = 1)

        assertEquals(WidgetNoteRow.BackToContents, rows[0])
        val texts = rows.filterIsInstance<WidgetNoteRow.Text>()
        assertEquals(listOf("Two", "Second", "Deep", "End"), texts.map { it.text.toString() })
        assertEquals(rendered.indexOf("Second"), texts[1].start)
    }

    @Test
    fun foldedChapterSkipsDescendantsAndKeepsLaterOffsets() {
        val text = renderMarkdown("# Trip\n🙂\n## Train\nSeat\n# Hotel\nBed\n# Empty")
        val train = text.indexOf("Train")
        fun rows(vararg starts: Int) =
            widgetNoteRows(text, 0, -1, starts.toSet()).filterIsInstance<WidgetNoteRow.Text>()
        val folded = rows(0, train)
        assertEquals(listOf("Trip", "Hotel", "Bed", "Empty"), folded.map { it.text.toString() })
        assertEquals(listOf(true, false, null, null), folded.map { it.collapsed })
        assertEquals(text.indexOf("Bed"), folded[2].start)
        assertEquals(
            listOf("Trip", "🙂", "Train", "Hotel", "Bed", "Empty"),
            rows(train).map { it.text.toString() },
        )
        assertEquals(
            listOf("One"),
            widgetNoteRows(rendered, 0, -1, setOf(0)).map {
                (it as WidgetNoteRow.Text).text.toString()
            },
        )
    }

    @Test
    fun showsTheWholeNoteForAnUnknownChapter() {
        val rows = widgetNoteRows(rendered, tocDepth = 2, section = 9)

        assertEquals(WidgetNoteRow.TocTitle, rows[0])
    }
}
