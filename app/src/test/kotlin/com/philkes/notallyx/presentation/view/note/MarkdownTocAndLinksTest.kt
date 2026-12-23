package com.philkes.notallyx.presentation.view.note

import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.text.style.URLSpan
import com.philkes.notallyx.test.app
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MarkdownTocAndLinksTest {
    @Test
    fun previewKeepsLinksAndTranslatesWidgetAndEditorOffsetsAcrossHiddenChapters() {
        val text =
            renderMarkdown("🙂\n# Trip\nMissing\n## Train\nSeat\n# Hotel\n[Room](https://a.com)")
        val chapters = text.markdownChapters(text.markdownHeadings())
        val trip = text.indexOf("Trip")
        val train = text.indexOf("Train")
        val folded = setOf(trip, train)
        val preview =
            ChapterPreview(
                app,
                text,
                text.markdownHeadings().tableOfContents(2),
                chapters,
                folded,
                arrow = { _, collapsed -> if (collapsed) "> " else "v " },
            )
        assertEquals("🙂\n> 1) Trip\nv 2) Hotel\nRoom", preview.text.toString())
        for (word in listOf("🙂", "Trip", "Hotel", "Room")) {
            val offset = text.indexOf(word)
            val visible = preview.text.indexOf(word)
            assertEquals(visible, preview.visibleOffset(offset))
            assertEquals(offset, preview.originalOffset(visible))
        }
        assertEquals(
            listOf(false, true, false),
            listOf(trip, train, text.indexOf("Hotel")).map(preview::isFolded),
        )
        assertEquals(
            "https://a.com",
            preview.text.getSpans(0, preview.text.length, URLSpan::class.java).single().url,
        )
        assertEquals(emptySet<Int>(), chapters.revealedAt(train, folded, includeHeading = true))
        assertEquals(setOf(train), chapters.revealedAt(train, folded, includeHeading = false))
    }

    @Test
    fun stickyHeadingIsPushedOutByTheNextOne() {
        // The first heading is taller than the view showing it, the second one lower
        val headings = listOf(100..160, 500..520)
        fun at(scrollY: Int) = stickyHeading(headings, end = 900, scrollY, height = 40)
        assertEquals(null, at(120))
        assertEquals(StickyHeading(0, 100, 0), at(121))
        assertEquals(StickyHeading(0, 100, 0), at(460))
        assertEquals(StickyHeading(0, 100, -30), at(490))
        assertEquals(null, at(500))
        assertEquals(StickyHeading(1, 500, 0), at(501))
        assertEquals(StickyHeading(1, 500, -10), at(870))
        assertEquals(null, at(900))
    }

    @Test
    fun headingNumbersOfFoldableChaptersToggleLikeTheirArrow() {
        class Toggle(val start: Int, val collapsed: Boolean)
        val text = renderMarkdown("# Trip\nSeat\n# Hotel\nRoom")
        val chapters = text.markdownChapters(text.markdownHeadings())
        val hotel = text.indexOf("Hotel")
        val preview =
            ChapterPreview(
                    app,
                    text,
                    text.markdownHeadings().tableOfContents(1),
                    chapters,
                    folded = setOf(hotel),
                    arrow = { _, collapsed -> if (collapsed) "> " else "v " },
                    toggle = { chapter, collapsed -> Toggle(chapter.start, collapsed) },
                )
                .text
        assertEquals("v 1) Trip\nSeat\n> 2) Hotel", preview.toString())
        val toggles = preview.getSpans(0, preview.length, Toggle::class.java)
        // Only the number carries the toggle, the title itself still starts editing
        assertEquals(
            listOf("1) ", "2) "),
            toggles.map { preview.substring(preview.getSpanStart(it), preview.getSpanEnd(it)) },
        )
        assertEquals(listOf(false, true), toggles.map { it.collapsed })
        assertEquals(hotel, toggles[1].start)
    }

    @Test
    fun onlyNumberVisibleTocLevelsEvenWithoutFoldingAndKeepHeadingSizesDistinct() {
        val text = renderMarkdown("# Trip\n## Train\n### Seat\n## Flight\n# Hotel")
        val headings = text.markdownHeadings()
        val preview = ChapterPreview(app, text, headings.tableOfContents(2)).text
        assertEquals("1) Trip\n1.1) Train\nSeat\n1.2) Flight\n2) Hotel", preview.toString())
        fun size(word: String): Float {
            val start = preview.indexOf(word)
            return preview
                .getSpans(start, start + word.length, RelativeSizeSpan::class.java)
                .single()
                .sizeChange
        }
        assertEquals(size("Trip"), size("1)"))
        assertEquals(size("Train"), size("1.1)"))
        assertTrue(size("Trip") >= 1.3f * size("Train"))
        assertEquals(
            text.toString(),
            ChapterPreview(app, text, headings.tableOfContents(0)).text.toString(),
        )
    }

    @Test
    fun marksHeadingsWithTheirRenderedPosition() {
        val rendered = renderMarkdown("Intro\n\n# One\nText\n## Two\n### Three")

        val headings = rendered.markdownHeadings()

        assertEquals(listOf("One", "Two", "Three"), headings.map { it.title })
        assertEquals(listOf(1, 2, 3), headings.map { it.level })
        headings.forEach { assertTrue(rendered.substring(it.start).startsWith(it.title)) }
    }

    @Test
    fun tableOfContentsKeepsTheTopTwoLevelsOfTheNote() {
        val headings = renderMarkdown("## A\n### B\n#### C\n## D").markdownHeadings()

        assertTrue(headings.tableOfContents(0).isEmpty())
        assertEquals(listOf("A", "D"), headings.tableOfContents(1).map { it.heading.title })
        assertEquals(listOf("A", "B", "D"), headings.tableOfContents(2).map { it.heading.title })
        assertEquals(
            listOf("1", "1.1", "1.1.1", "2"),
            headings.tableOfContents(3).map { it.number },
        )
    }

    @Test
    fun childNumbersRestartAfterEachChapterAndSkipMissingLevels() {
        val headings = renderMarkdown("# A\n## B\n## C\n# D\n### E\n## F").markdownHeadings()
        val entries = headings.tableOfContents(MAX_TOC_DEPTH)
        assertEquals(listOf("1", "1.1", "1.2", "2", "2.1", "2.2"), entries.map { it.number })
        assertEquals(listOf(0, 1, 1, 0, 1, 1), entries.map { it.indent })
        val all = renderMarkdown("# A\n## B\n### C\n#### D\n##### E\n###### F").markdownHeadings()
        assertEquals("1.1.1.1.1.1", all.tableOfContents(6).last().number)
    }

    @Test
    fun linksBareUrlsButNotCode() {
        val rendered =
            renderMarkdown("See https://example.com/a, and www.test.org.\n\n`https://code.io`")
                as Spanned

        val urls = rendered.getSpans(0, rendered.length, URLSpan::class.java).map { it.url }

        assertEquals(listOf("https://example.com/a", "https://www.test.org"), urls)
    }

    @Test
    fun keepsMarkdownLinksAsTheyAre() {
        val rendered = renderMarkdown("[Site](https://example.com)") as Spanned

        val span = rendered.getSpans(0, rendered.length, URLSpan::class.java).single()
        assertEquals("https://example.com", span.url)
        assertEquals("Site", rendered.toString())
    }
}
