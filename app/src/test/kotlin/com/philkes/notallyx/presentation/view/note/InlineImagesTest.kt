package com.philkes.notallyx.presentation.view.note

import android.graphics.RectF
import com.philkes.notallyx.presentation.widget.WidgetNoteRow
import com.philkes.notallyx.presentation.widget.widgetNoteRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class InlineImagesTest {

    @Test
    fun findsMarkersWithWidthCropAndOccurrence() {
        val crop = RectF(0.1f, 0.2f, 0.9f, 0.8f)
        val text =
            "Before\n${InlineImages.marker("a.jpg", 50, crop)}\n" +
                "![](img:b.png)\n${InlineImages.marker("a.jpg", 5)}"

        val images = InlineImages.find(text)

        assertEquals(listOf("a.jpg", "b.png", "a.jpg"), images.map { it.name })
        assertEquals(
            listOf(50, 100, InlineImages.MIN_WIDTH_PERCENT),
            images.map { it.widthPercent },
        )
        assertEquals(listOf(0, 0, 1), images.map { it.occurrence })
        assertEquals(crop, images[0].crop)
        assertNull(images[1].crop)
        assertEquals(text.indexOf("![](img:b.png)"), images[1].start)
    }

    @Test
    fun ignoresFullImageCropAndOrdinaryImages() {
        val text = "![](img:a.jpg?w=40&crop=0,0,1,1)\n![photo](https://example.com/a.jpg)"

        val image = InlineImages.find(text).single()

        assertNull(image.crop)
        assertEquals(40, image.widthPercent)
    }

    @Test
    fun removesMarkersTogetherWithTheirLine() {
        val text = "One\n![](img:a.jpg?w=50)\nTwo\n![](img:b.jpg)\nThree"

        assertEquals(
            "One\nTwo\n![](img:b.jpg)\nThree",
            InlineImages.removeMarkers(text, setOf("a.jpg")).toString(),
        )
        assertEquals("One\nTwo\nThree", InlineImages.withoutMarkers(text).toString())
        assertNull(InlineImages.removeMarkers(text, setOf("c.jpg")))
    }

    @Test
    fun renamedImagesKeepTheirSizeAndCrop() {
        val crop = RectF(0f, 0.25f, 1f, 0.75f)
        val text = "One\n${InlineImages.marker("a.jpg", 50, crop)}\n![](img:b.jpg)"

        assertEquals(
            "One\n${InlineImages.marker("c.jpg", 50, crop)}\n![](img:b.jpg)",
            InlineImages.renameImages(text, mapOf("a.jpg" to "c.jpg")),
        )
    }

    @Test
    fun markdownKeepsTheMarkerForRendering() {
        val crop = RectF(0f, 0.25f, 1f, 0.75f)
        val marker = InlineImages.marker("a.jpg", 30, crop)

        val rendered = renderMarkdown("# Title\n$marker\n![alt](https://example.com/x.png)")

        val image = InlineImages.find(rendered).single()
        assertEquals("a.jpg", image.name)
        assertEquals(30, image.widthPercent)
        assertEquals(crop, image.crop)
        assertEquals("Title\n$marker\nalt", rendered.toString())
    }

    @Test
    fun widgetShowsImageLinesAsImageRows() {
        val text = "First\n![](img:a.jpg?w=60)\nLast ![](img:b.jpg) inline"

        val rows = widgetNoteRows(text, tocDepth = 0, section = -1)

        val image = rows[1] as WidgetNoteRow.Image
        assertEquals("a.jpg", image.image.name)
        assertEquals(60, image.image.widthPercent)
        assertEquals(text.indexOf("![]"), image.start)
        // Only images on a line of their own become rows, others stay text
        assertEquals(WidgetNoteRow.Text::class, rows[2]::class)
    }

    @Test
    fun insertsAfterTheCursorLineWithoutSplittingHeadings() {
        val text = "## Fokus für den Tag\nBody"
        val marker = InlineImages.marker("a.jpg")

        fun insert(cursor: Int?): String {
            val (position, insertion) = InlineImages.insertion(text, cursor, listOf(marker))
            return StringBuilder(text).insert(position, insertion).toString()
        }

        // Inside the heading: after the heading line
        assertEquals("## Fokus für den Tag\n$marker\nBody", insert(text.indexOf("für")))
        // At the start of a line: before it
        assertEquals("## Fokus für den Tag\n$marker\nBody", insert(text.indexOf("Body")))
        assertEquals("$marker\n$text", insert(0))
        // Without a cursor or at the end: appended on a new line
        assertEquals("$text\n$marker", insert(null))
        assertEquals("$text\n$marker", insert(text.length))
        assertEquals(marker, InlineImages.insertion("", null, listOf(marker)).second)
    }
}
