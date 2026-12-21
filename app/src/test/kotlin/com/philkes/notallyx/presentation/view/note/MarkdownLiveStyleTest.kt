package com.philkes.notallyx.presentation.view.note

import android.text.SpannableStringBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MarkdownLiveStyleTest {

    private fun List<LiveRange>.of(source: String, kind: LiveKind) = filter {
        it.kind == kind
    }
        .map { source.substring(it.start, it.end) }

    @Test
    fun headingSyntaxIsHiddenAndTheTitleStyled() {
        val source = "## Kapitel\nText"
        val ranges = markdownLiveRanges(source)
        assertEquals(listOf("## "), ranges.of(source, LiveKind.HIDE))
        val heading = ranges.single { it.kind == LiveKind.HEADING }
        assertEquals(2, heading.level)
        assertTrue(source.substring(heading.start, heading.end).contains("Kapitel"))
    }

    @Test
    fun inlineDelimitersAreHidden() {
        val source = "a **fett** und *kursiv* und ~~weg~~ und `code`"
        val ranges = markdownLiveRanges(source)
        assertEquals(
            listOf("**", "**", "*", "*", "~~", "~~", "`", "`"),
            ranges.of(source, LiveKind.HIDE),
        )
        assertTrue(ranges.of(source, LiveKind.BOLD).single().contains("fett"))
        assertTrue(ranges.of(source, LiveKind.ITALIC).single().contains("kursiv"))
        assertTrue(ranges.of(source, LiveKind.STRIKE).single().contains("weg"))
        assertTrue(ranges.of(source, LiveKind.CODE).single().contains("code"))
    }

    @Test
    fun listsAndTasksShowSymbols() {
        val source = "- eins\n- [ ] offen\n- [x] fertig"
        val ranges = markdownLiveRanges(source)
        assertEquals(1, ranges.count { it.kind == LiveKind.BULLET })
        assertEquals(1, ranges.count { it.kind == LiveKind.TASK_OPEN })
        assertEquals(1, ranges.count { it.kind == LiveKind.TASK_DONE })
    }

    @Test
    fun syntaxOnTheCursorLineStaysVisible() {
        val source = "# Titel\n**fett**\nrest"
        val text = SpannableStringBuilder(source)
        val ranges = markdownLiveRanges(source)
        val hidden = { text.getSpans(0, text.length, MarkdownLiveSpan::class.java).size }

        applyMarkdownLiveStyle(text, ranges, 3, 3)
        val withCursorInHeading = hidden()
        applyMarkdownLiveStyle(text, ranges, source.length, source.length)
        val withCursorElsewhere = hidden()
        // The heading's "# " is only hidden when the cursor left its line
        assertEquals(withCursorElsewhere - 1, withCursorInHeading)
        assertEquals(source, text.toString())

        removeMarkdownLiveStyle(text)
        assertEquals(0, hidden())
    }
}
