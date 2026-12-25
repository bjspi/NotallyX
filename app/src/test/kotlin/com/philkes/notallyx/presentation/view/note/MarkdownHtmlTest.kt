package com.philkes.notallyx.presentation.view.note

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownHtmlTest {

    private fun html(source: String) = markdownToHtml(source).replace("\n", "")

    @Test
    fun `chapters can be folded together with their subchapters`() {
        assertEquals(
            "<p>Start</p>" +
                "<details open=\"\"><summary><h1 id=\"a\">A</h1></summary><p>a</p>" +
                "<details open=\"\"><summary><h2 id=\"b\">B</h2></summary><p>b</p></details>" +
                "</details>" +
                "<details open=\"\"><summary><h1 id=\"c\">C</h1></summary><p>c</p></details>",
            html("Start\n# A\na\n## B\nb\n# C\nc"),
        )
    }

    @Test
    fun `headings without text below them stay plain`() {
        assertEquals(
            "<h1 id=\"a\">A</h1><details open=\"\"><summary><h1 id=\"b\">B</h1></summary>" +
                "<h2 id=\"c\">C</h2></details>",
            html("# A\n# B\n## C"),
        )
    }

    @Test
    fun `links lead to headings while linked notes are plain text`() {
        val source =
            "[Bag](#gepäck--co) [Note](note://12/NOTE)\n# *Gepäck* & `Co`\n## Gepäck & Co\nx\n# \n"
        val html = html(source)
        assertTrue(html, html.contains("<a rel=\"nofollow\" href=\"#gepäck--co\">Bag</a> Note</p>"))
        assertTrue(html, html.contains("<h1 id=\"gepäck--co\">"))
        assertTrue(html, html.contains("<h2 id=\"gepäck--co-1\">"))
        assertTrue(html, html.contains("<h1></h1>"))
        // Each file starts anew
        assertEquals(html, html(source))
    }

    @Test
    fun `tasks have checkboxes`() {
        assertEquals(
            "<ul><li class=\"task\"><input type=\"checkbox\" disabled=\"\" /> Open</li>" +
                "<li class=\"task\"><input type=\"checkbox\" disabled=\"\" checked=\"\" /> Done</li>" +
                "<li>Item</li></ul>",
            html("- [ ] Open\n- [x] Done\n- Item"),
        )
    }

    @Test
    fun `plain URLs become links once and HTML is shown as text`() {
        val html =
            html("https://a.example/x_y_z. [Text](https://b.example) <b>x</b> `https://c.example`")
        assertTrue(
            html.contains("<a href=\"https://a.example/x_y_z\">https://a.example/x_y_z</a>.")
        )
        assertTrue(html.contains(">Text</a>"))
        assertEquals(2, html.split("<a ").size - 1)
        assertTrue(html.contains("&lt;b&gt;x&lt;/b&gt;"))
        assertFalse(html("[x](javascript:alert)").contains("javascript"))
    }
}
