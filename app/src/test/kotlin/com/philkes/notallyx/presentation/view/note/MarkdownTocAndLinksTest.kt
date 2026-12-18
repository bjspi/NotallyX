package com.philkes.notallyx.presentation.view.note

import android.text.Spanned
import android.text.style.URLSpan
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

        assertEquals(listOf("A", "B", "D"), headings.tableOfContents().map { it.title })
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
