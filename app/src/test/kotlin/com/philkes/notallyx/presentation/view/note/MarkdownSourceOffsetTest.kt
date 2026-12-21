package com.philkes.notallyx.presentation.view.note

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MarkdownSourceOffsetTest {
    private val source =
        "# Die Überschrift\n\n" +
            "- **die** erste Zeile mit die\n" +
            "- die zweite Zeile\n\n" +
            "## Kapitel\n\n" +
            "> Ein Zitat über die Sache\n\n" +
            "Normaler Text, und die Mitte und das Ende."

    private val rendered = renderMarkdown(source)

    /** Taps the [occurrence]th [word] in the rendering and returns where the cursor lands. */
    private fun tap(word: String, occurrence: Int, inWord: Int = 1): Int {
        var index = -1
        repeat(occurrence + 1) { index = rendered.indexOf(word, index + 1) }
        return markdownSourceOffset(rendered, source, index + inWord)
    }

    private fun sourceIndex(word: String, occurrence: Int): Int {
        var index = -1
        repeat(occurrence + 1) { index = source.indexOf(word, index + 1) }
        return index
    }

    @Test
    fun repeatedWordsMapIntoTheirOwnBlock() {
        // "die" appears in nearly every block, every tap must land on its own occurrence
        val renderedText = rendered.toString()
        val sourceOccurrences = Regex("\\bdie\\b").findAll(source).map { it.range.first }.toList()
        val renderedOccurrences =
            Regex("\\bdie\\b").findAll(renderedText).map { it.range.first }.toList()
        assertEquals(sourceOccurrences.size, renderedOccurrences.size)
        renderedOccurrences.zip(sourceOccurrences).forEach { (renderedIndex, sourceIndex) ->
            assertEquals(sourceIndex + 1, markdownSourceOffset(rendered, source, renderedIndex + 1))
        }
    }

    @Test
    fun headingsQuotesAndListsMapPastTheirSyntax() {
        assertEquals(sourceIndex("Überschrift", 0) + 1, tap("Überschrift", 0))
        assertEquals(sourceIndex("Kapitel", 0) + 1, tap("Kapitel", 0))
        assertEquals(sourceIndex("Zitat", 0) + 1, tap("Zitat", 0))
        assertEquals(sourceIndex("zweite", 0) + 1, tap("zweite", 0))
        assertEquals(sourceIndex("Ende", 0) + 1, tap("Ende", 0))
    }

    @Test
    fun sourcePositionsMapBackToTheSameWord() {
        for (word in listOf("Überschrift", "erste", "zweite", "Kapitel", "Zitat", "Mitte")) {
            val renderedIndex = markdownRenderedOffset(rendered, source, sourceIndex(word, 0) + 1)
            assertEquals(word, rendered.toString().indexOf(word) + 1, renderedIndex)
        }
    }
}
