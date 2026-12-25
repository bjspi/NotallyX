package com.philkes.notallyx.presentation.view.note

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ReplacementSpan
import com.philkes.notallyx.presentation.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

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
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun everyLineIsAsHighAsInThePreview() {
        // Without quotes and tasks: Robolectric uses another font for longer hidden syntax
        val source =
            "# Titel\n\nText **fett** `code`\nZeile\n\n\n## Kapitel\n\n- eins\n- zwei\n\nEnde"
        val editor = SpannableStringBuilder(source)
        applyMarkdownLiveStyle(
            editor,
            markdownLiveRanges(source),
            source.length,
            source.length,
            0.5f,
        )

        val preview = lineHeights(renderMarkdown(source, 0.5f))
        assertEquals(preview, lineHeights(editor).take(preview.size))
        assertTrue("Blank lines are lower", preview[1] < preview[2])
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun everyStyleHasTheSameLineHeightsInThePreview() {
        // Without quotes, see above
        val source = "# A\nText\n\n# B\nText\n\n---\n\n### C\n**Text**\n\nEnde"
        for (style in NoteStyle.entries) {
            val look = MarkdownLook(style, 0xFF336699.toInt(), drawn = true)
            val preview = lineHeights(renderMarkdown(source, 0.5f, look = look))
            assertEquals("$style", preview, lineHeights(edited(source, look)))
            // Widgets have another font there
            if (style.widgetHeadingFont != null) continue
            // Apart from the text above it, but not from the top of the note
            val plain = lineHeights(renderMarkdown(source, 0.5f, look = look.copy(drawn = false)))
            val decoration = style.decoration(1)
            val above = if (decoration == HeadingDecoration.BAR) style.headingSpace(1) else 0
            val below = decoration.spaceBelow.dp
            assertEquals("$style", plain[0] + above + below, preview[0])
            assertEquals("$style", plain[3] + style.headingSpace(1) + below, preview[3])
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun wrappedHeadingsKeepTheirLinesTogether() {
        val title = "Eine lange Überschrift die mehrmals umbricht"
        val source = "Text\n\n# $title\nText\n\n### $title $title\nText"
        for (style in NoteStyle.entries) {
            val look = MarkdownLook(style, 0xFF336699.toInt(), drawn = true)
            for (text in listOf(renderMarkdown(source, 0.5f, look = look), edited(source, look))) {
                val layout = layout(text, 500, style.lineSpacing)
                val starts = listOf(1 to text.indexOf(title), 3 to text.indexOf("$title $title"))
                for ((level, start) in starts) {
                    val first = layout.getLineForOffset(start)
                    val last = layout.getLineForOffset(text.indexOf('\n', start) - 1)
                    assertTrue("$style", last > first)
                    val expected = 40 * style.headingSize(level) * HEADING_LINE_HEIGHT
                    for (line in first until last) {
                        val distance =
                            layout.getLineBaseline(line + 1) - layout.getLineBaseline(line)
                        assertEquals("$style $level", expected, distance.toFloat(), 2f)
                    }
                }
            }
        }
    }

    private fun edited(source: String, look: MarkdownLook): CharSequence =
        SpannableStringBuilder(source).also {
            val end = source.length
            applyMarkdownLiveStyle(it, markdownLiveRanges(source), end, end, 0.5f, look = look)
        }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun listItemsWrapLikeInThePreview() {
        val words = "ein langer Punkt mit vielen Worten der mehrmals umbricht "
        val source =
            "- $words\n- $words$words\n  - $words\n    - $words\n\n1. $words\n2. kurz\n\nEnde"
        val editor = SpannableStringBuilder(source)
        applyMarkdownLiveStyle(editor, markdownLiveRanges(source), source.length, source.length)
        val rendered = renderMarkdown(source)
        for (width in 300..900 step 50) {
            assertEquals("Width $width", wrapped(rendered, width), wrapped(editor, width))
        }
    }

    /** The first word of each line, without markers and indentation. */
    private fun wrapped(text: CharSequence, width: Int): List<String> {
        val layout = layout(text, width)
        return (0 until layout.lineCount).map { line ->
            text
                .substring(layout.getLineStart(line), layout.getLineEnd(line))
                .trimStart(' ', '-', '•', '–')
                .trim()
        }
    }

    private fun lineHeights(text: CharSequence): List<Int> {
        val layout = layout(text, 2000)
        return (0 until layout.lineCount).map { layout.getLineBottom(it) - layout.getLineTop(it) }
    }

    private fun layout(text: CharSequence, width: Int, spacing: Float = 1f): StaticLayout {
        val paint =
            TextPaint().apply {
                textSize = 40f
                typeface = Typeface.SANS_SERIF
            }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, width)
            .setUseLineSpacingFromFallbacks(true)
            .setLineSpacing(0f, spacing)
            .build()
    }

    @Test
    fun chapterNumbersStayWithAndWithoutTheCursor() {
        val source = "# Eins\n## **Zwei**\nText\n# Drei"
        val ranges = markdownLiveRanges(source)
        val entries = ranges.headings(source).tableOfContents(2)
        val rendered = (renderMarkdown(source).markdownHeadings()).tableOfContents(2)
        assertEquals(rendered.map { it.number }, entries.map { it.number })
        assertEquals(listOf("Eins", "Zwei", "Drei"), entries.map { it.heading.title })

        val text = SpannableStringBuilder(source)
        val numbers = entries.associate { it.heading.start to "${it.number}) " }
        applyMarkdownLiveStyle(text, ranges, 3, 3, 1f, numbers)
        // In place of the whole syntax, on the cursor line only of its first character
        val shown =
            text.getSpans(0, text.length, ReplacementSpan::class.java).map {
                text.getSpanStart(it) to text.getSpanEnd(it)
            }
        assertTrue(
            shown.containsAll(
                listOf(0 to 1, 7 to 10, source.indexOf("# Drei") to source.length - 4)
            )
        )
        assertEquals(source, text.toString())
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
