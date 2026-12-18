package com.philkes.notallyx.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class BareUrlTest {

    @Test
    fun findsUrlsWithoutTrailingPunctuation() {
        val text = "Go to https://a.com/x. Or (https://wiki.org/A_(b)) www.c.de!"

        assertEquals(
            listOf("https://a.com/x", "https://wiki.org/A_(b)", "https://www.c.de"),
            text.findBareUrls().map { it.url },
        )
    }

    @Test
    fun ignoresFileNamesAndBareSchemes() {
        assertEquals(emptyList<BareUrl>(), "notes.md and https:// and www.".findBareUrls())
    }

    @Test
    fun reportsPositionsWithinTheGivenRange() {
        val text = "ab https://x.io cd"

        val url = text.findBareUrls(3 until text.length).single()

        assertEquals("https://x.io", text.substring(url.start, url.end))
    }
}
