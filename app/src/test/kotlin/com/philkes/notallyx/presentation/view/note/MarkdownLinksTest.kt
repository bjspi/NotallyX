package com.philkes.notallyx.presentation.view.note

import android.text.Spanned
import android.text.style.URLSpan
import com.philkes.notallyx.data.model.isNoteUrl
import com.philkes.notallyx.data.model.remapMarkdownNoteLinks
import com.philkes.notallyx.data.model.withoutNoteLinkIds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MarkdownLinksTest {

    private fun links(source: String): List<Pair<String, String>> {
        val text = renderMarkdown(source) as Spanned
        return text.getSpans(0, text.length, URLSpan::class.java).map {
            text.substring(text.getSpanStart(it), text.getSpanEnd(it)) to it.url
        }
    }

    @Test
    fun `links to notes and chapters stay in the rendered note`() {
        assertEquals(
            listOf("Trip" to "note://12/NOTE", "Bag" to "#gepäck", "Web" to "https://a.com"),
            links("[Trip](note://12/NOTE) [Bag](#gepäck) [Web](https://a.com)"),
        )
        assertEquals(listOf("x" to ""), links("[x](javascript:alert)"))
    }

    @Test
    fun `only complete links lead to a note`() {
        assertTrue("note://12/NOTE".isNoteUrl())
        assertTrue("note://12/LIST".isNoteUrl())
        for (url in listOf("note://x/NOTE", "note://12", "note://12/", "note://12/OTHER", null)) {
            assertFalse("$url", url.isNoteUrl())
        }
    }

    @Test
    fun `chapters are named as on GitHub`() {
        val source =
            """
            # Gepäck & Co.
            ## 1) `adb install` *now*
            ## Same
            ## Same
            ## Same 1
            ## 🙂
            ## snake_case und Bindestrich-Wort
            """
                .trimIndent()
        val headings = renderMarkdown(source).markdownHeadings()
        val links = headings.chapterLinks()
        assertEquals(
            listOf(
                "#gepäck--co",
                "#1-adb-install-now",
                "#same",
                "#same-1",
                "#same-1-1",
                "#section",
                "#snake_case-und-bindestrich-wort",
            ),
            links,
        )
        links.forEachIndexed { index, link ->
            assertEquals(headings[index], headings.linkedBy(link))
        }
        assertEquals(headings[0], headings.linkedBy("#Gep%C3%A4ck--Co"))
        assertNull(headings.linkedBy("#100%"))
        assertNull(headings.linkedBy("#missing"))
    }

    @Test
    fun `a link is inserted at the cursor or in its own paragraph`() {
        fun insert(source: String, cursor: Int?, text: String = "T"): String {
            val (position, insertion) = markdownLinkInsertion(source, cursor, text, "#t")
            return StringBuilder(source).insert(position, insertion).toString()
        }
        assertEquals("[T](#t)", insert("", null))
        assertEquals("One\n\n[T](#t)", insert("One", null))
        assertEquals("One\n[T](#t)", insert("One\n", null))
        assertEquals("One [T](#t) two", insert("One two", 3))
        assertEquals("See [T](#t)", insert("See ", 4))
        assertEquals("([T](#t))", insert("()", 1))
        // An exclamation mark in front would make it an image
        assertEquals("Yes! [T](#t)", insert("Yes!", 4))
        val title = "a [b `c\\ *d*\n<e>"
        assertEquals("a [b `c\\ *d* <e>", links(insert("", 0, title)).single().first)
    }

    @Test
    fun `links to notes get the new IDs of an import`() {
        val source = "[A](note://1/NOTE) [B](note://2/LIST) [C](note://3/NOTE) note://1/NOTE"
        assertEquals(
            "[A](note://2/NOTE) [B](note://1/LIST) [C](note://3/NOTE) note://1/NOTE",
            source.remapMarkdownNoteLinks(mapOf(1L to 2L, 2L to 1L)),
        )
        assertEquals("[A](note://) x", "[A](note://1/NOTE) x".withoutNoteLinkIds())
    }
}
