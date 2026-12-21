package com.philkes.notallyx.presentation.widget

import android.app.Activity
import android.graphics.Typeface
import android.os.Parcel
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.LeadingMarginSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.core.view.children
import com.github.takahirom.roborazzi.RoborazziRule
import com.github.takahirom.roborazzi.captureRoboImage
import com.philkes.notallyx.R
import com.philkes.notallyx.data.imports.google.GoogleKeepImporterTest.Companion.createBaseNote
import com.philkes.notallyx.data.model.BaseNote
import com.philkes.notallyx.data.model.NoteFormat
import com.philkes.notallyx.data.model.SpanRepresentation
import com.philkes.notallyx.test.app
import com.philkes.notallyx.test.database
import com.philkes.notallyx.test.preferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WidgetNoteFormattingTest {
    @get:Rule val roborazziRule = RoborazziRule()

    @Test
    fun existingTextNoteUsesItsOwnFormatRegardlessOfTheNewNoteDefault() {
        val note =
            createBaseNote(
                body = "**literal** bold italic code",
                spans =
                    listOf(
                        SpanRepresentation(12, 16, bold = true),
                        SpanRepresentation(17, 23, italic = true),
                        SpanRepresentation(24, 28, monospace = true),
                    ),
            )
        val activity = hostActivity()
        try {
            for (enabled in listOf(false, true)) {
                preferences.newNotesUseMarkdown.save(enabled)
                val body = render(activity, note).findViewById<TextView>(R.id.Note).text as Spanned
                assertEquals(note.body, body.toString())
                val styles = body.getSpans(0, body.length, StyleSpan::class.java)
                assertEquals(setOf(Typeface.BOLD, Typeface.ITALIC), styles.map { it.style }.toSet())
                assertEquals(
                    "monospace",
                    body.getSpans(0, body.length, TypefaceSpan::class.java).single().family,
                )
            }
        } finally {
            preferences.newNotesUseMarkdown.save(preferences.newNotesUseMarkdown.defaultValue)
        }
    }

    @Test
    fun showsChapterArrowsOnlyOnHeadingsWithContent() {
        val activity = hostActivity()
        val note =
            createBaseNote(body = "# Trip\n## Train\nSeat\n# Hotel\nRoom 14\n# Empty")
                .copy(format = NoteFormat.MARKDOWN)
        val widget = render(activity, note, folded = setOf(0))
        val root = FrameLayout(activity)
        root.addView(widget, FrameLayout.LayoutParams(240, 340))
        activity.setContentView(root)
        ShadowLooper.idleMainLooper()
        assertEquals(
            "Table of contents\n1) Trip\n1.1) Train\n2) Hotel\n3) Empty\n1) Trip\n2) Hotel\nRoom 14\n3) Empty",
            widget.body().toString(),
        )
        val heading = widget.getChildAt(5)
        val body = widget.getChildAt(7)
        assertEquals(
            body.findViewById<TextView>(R.id.Note).left,
            heading.findViewById<TextView>(R.id.Note).left,
        )
        assertTrue(
            heading.findViewById<TextView>(R.id.ChapterArrow).left >=
                heading.findViewById<TextView>(R.id.Note).right
        )
        widget.captureRoboImage("WidgetNoteFormattingTest/chapters.png")
    }

    @Test
    fun markdownNoteRendersHeadingsListsAndInlineStylesWithTheDefaultOff() {
        val activity = hostActivity()
        val note =
            createBaseNote(
                title = "Widget preview",
                body =
                    """
                    # Markdown

                    ## Details

                    **Bold**, *italic*, ~~old~~ and `code`.

                    - A bullet
                      - Nested item
                        - Deeper item

                    3. Third
                    4. Fourth

                    ```
                    x
                      y
                    ```

                    ![Image caption](https://example.com/image.png)
                    """
                        .trimIndent(),
            )
        try {
            preferences.newNotesUseMarkdown.save(false)
            assertEquals(
                note.body,
                render(activity, note).body().toString(),
            )

            val widget = render(activity, note.copy(format = NoteFormat.MARKDOWN))
            val body = widget.body()
            assertTrue(body.startsWith("Markdown\n\nDetails\n\nBold, italic, old and code."))
            assertTrue(body.contains("3. Third\n4. Fourth"))
            assertTrue(body.contains("x\n\u00a0\u00a0y"))
            assertTrue(body.endsWith("Image caption"))
            assertTrue(headingSize(body, "Markdown") > headingSize(body, "Details"))
            assertTrue(widget.indent("– Nested item") > widget.indent("• A bullet"))
            assertTrue(widget.indent("– Deeper item") > widget.indent("– Nested item"))
            assertTrue(body.getSpans(0, body.length, StrikethroughSpan::class.java).isNotEmpty())
            assertTrue(body.getSpans(0, body.length, TypefaceSpan::class.java).size == 3)

            val root = FrameLayout(activity)
            root.addView(widget, FrameLayout.LayoutParams(240, 280))
            activity.setContentView(root)
            ShadowLooper.idleMainLooper()
            widget.captureRoboImage("WidgetNoteFormattingTest/markdown.png")
        } finally {
            preferences.newNotesUseMarkdown.save(preferences.newNotesUseMarkdown.defaultValue)
        }
    }

    private fun headingSize(body: Spanned, heading: String): Float {
        val start = body.indexOf(heading)
        return body
            .getSpans(start, start + heading.length, RelativeSizeSpan::class.java)
            .single()
            .sizeChange
    }

    private fun LinearLayout.indent(item: String): Int {
        val body =
            children.map { it.findViewById<TextView>(R.id.Note).text }.single { it.contains(item) }
                as Spanned
        val start = body.indexOf(item)
        assertTrue("Missing list item: $item", start >= 0)
        return body
            .getSpans(start, start + item.length, LeadingMarginSpan.Standard::class.java)
            .sumOf { it.getLeadingMargin(true) }
    }

    private fun hostActivity(): Activity =
        Robolectric.buildActivity(Activity::class.java).setup().get().apply {
            setTheme(R.style.AppTheme)
        }

    private fun LinearLayout.body() =
        SpannableStringBuilder().also { result ->
            children.forEachIndexed { index, row ->
                if (index > 0) result.append('\n')
                val text = row.findViewById<TextView>(R.id.Note).text
                if (text.toString() != "\u200B") result.append(text)
            }
        }

    private fun render(activity: Activity, note: BaseNote, folded: Set<Int>? = null): LinearLayout {
        val id = runBlocking { database.getBaseNoteDao().insert(note) }
        try {
            if (folded == null) preferences.setMarkdownTocDepth(id, 0)
            if (folded != null) {
                preferences.setChapterOptions(id, true, false)
                preferences.setFoldedChapters(id, note.body.hashCode(), folded)
            }
            val factory = WidgetFactory(app, id).apply { onDataSetChanged() }
            return LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                repeat(factory.count) {
                    addView(roundTrip(factory.getViewAt(it)).apply(activity, this))
                }
            }
        } finally {
            if (folded != null) preferences.setChapterOptions(id, false, false)
            preferences.resetMarkdownNavigation(listOf(id))
            runBlocking { database.getBaseNoteDao().delete(id) }
        }
    }

    private fun roundTrip(views: RemoteViews): RemoteViews {
        val copy =
            Parcel.obtain().let { parcel ->
                try {
                    views.writeToParcel(parcel, 0)
                    parcel.setDataPosition(0)
                    RemoteViews.CREATOR.createFromParcel(parcel)
                } finally {
                    parcel.recycle()
                }
            }
        return copy
    }
}
