package com.philkes.notallyx.presentation.widget

import com.philkes.notallyx.presentation.view.note.renderMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
    fun keepsTextTogetherWithoutTableOfContents() {
        val rows = widgetNoteRows(renderMarkdown("Just\ntext"), showToc = false, section = -1)

        assertEquals(listOf("Just\ntext"), rows.map { (it as WidgetNoteRow.Text).text.toString() })
    }

    @Test
    fun putsLinkLinesIntoTheirOwnRow() {
        val rows = widgetNoteRows(rendered, showToc = false, section = -1)

        val texts = rows.map { (it as WidgetNoteRow.Text).text.toString() }
        assertEquals(listOf("One\nFirst", "https://a.com", "After\nTwo\nSecond\nDeep\nEnd"), texts)
        assertEquals(listOf("https://a.com"), (rows[1] as WidgetNoteRow.Text).links)
    }

    @Test
    fun startsWithTableOfContentsAndSplitsAtChapters() {
        val rows = widgetNoteRows(rendered, showToc = true, section = -1)

        assertEquals(WidgetNoteRow.TocTitle, rows[0])
        val entries = rows.filterIsInstance<WidgetNoteRow.TocEntry>()
        assertEquals(listOf("One", "Two"), entries.map { it.heading.title })
        assertEquals(listOf(false, true), entries.map { it.indented })
        val texts = rows.filterIsInstance<WidgetNoteRow.Text>().map { it.text.toString() }
        assertEquals(
            listOf("One\nFirst", "https://a.com", "After", "Two\nSecond\nDeep\nEnd"),
            texts,
        )
    }

    @Test
    fun startsAtTheChosenChapter() {
        val rows = widgetNoteRows(rendered, showToc = true, section = 1)

        assertEquals(WidgetNoteRow.BackToContents, rows[0])
        assertTrue((rows[1] as WidgetNoteRow.Text).text.startsWith("Two"))
        assertEquals(2, rows.size)
    }

    @Test
    fun showsTheWholeNoteForAnUnknownChapter() {
        val rows = widgetNoteRows(rendered, showToc = true, section = 9)

        assertEquals(WidgetNoteRow.TocTitle, rows[0])
    }
}
