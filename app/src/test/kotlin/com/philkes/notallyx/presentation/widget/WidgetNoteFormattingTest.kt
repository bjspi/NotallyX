package com.philkes.notallyx.presentation.widget

import android.app.Activity
import android.appwidget.AppWidgetHostView
import android.content.Intent
import android.graphics.Typeface
import android.os.Parcel
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.LeadingMarginSpan
import android.text.style.LineHeightSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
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
import com.philkes.notallyx.presentation.activity.note.EditActivity.Companion.EXTRA_SELECTED_BASE_NOTE
import com.philkes.notallyx.presentation.view.note.NoteStyle
import com.philkes.notallyx.test.app
import com.philkes.notallyx.test.database
import com.philkes.notallyx.test.preferences
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import org.robolectric.util.ReflectionHelpers
import org.robolectric.util.ReflectionHelpers.ClassParameter

/** Hidden in [RemoteViews]. */
private const val FLAG_WIDGET_IS_COLLECTION_CHILD = 2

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
    fun aRowWithOneLinkLeadsToTheLinkedNoteOrChapter() {
        val body = "[A](note://7/LIST)\n[B](#ziel)\nText\n\n# Ziel"
        val note = createBaseNote(body = body).copy(format = NoteFormat.MARKDOWN)
        val id = runBlocking { database.getBaseNoteDao().insert(note) }
        preferences.setMarkdownTocDepth(id, 0)
        val factory = WidgetFactory(app, id).apply { onDataSetChanged() }
        val fillInIntent = app.resources.getIdentifier("fillInIntent", "id", "android")
        val parent = FrameLayout(hostActivity())
        val taps =
            List(3) {
                val row = roundTrip(factory.getViewAt(it))
                // As the launcher does for rows of a list, only these can fill in an intent
                ReflectionHelpers.callInstanceMethod<Unit>(
                    row,
                    "addFlags",
                    ClassParameter.from(Int::class.java, FLAG_WIDGET_IS_COLLECTION_CHILD),
                )
                val response = row.apply(parent.context, parent).getTag(fillInIntent)
                ReflectionHelpers.getField<Intent>(response, "mFillIntent")
            }
        val (list, chapter, text) = taps
        assertEquals(WidgetProvider.ACTION_OPEN_LIST, list.action)
        assertEquals(7L, list.getLongExtra(EXTRA_SELECTED_BASE_NOTE, 0))
        assertEquals(WidgetProvider.ACTION_OPEN_NOTE, chapter.action)
        assertEquals(id, chapter.getLongExtra(EXTRA_SELECTED_BASE_NOTE, 0))
        assertEquals("#ziel", chapter.getStringExtra(WidgetProvider.EXTRA_CHAPTER_LINK))
        assertNull(text.getStringExtra(WidgetProvider.EXTRA_CHAPTER_LINK))
    }

    @Test
    fun wrappedTextUsesTheSpaceBelowTheHeaderWhenRemoteRowsArriveLate() {
        val activity = hostActivity()
        val widget =
            RemoteViews(app.packageName, R.layout.widget)
                .apply {
                    setViewVisibility(R.id.WidgetControls, View.VISIBLE)
                    setViewVisibility(R.id.Empty, View.GONE)
                    setViewVisibility(R.id.ListView, View.VISIBLE)
                    setTextViewText(R.id.WidgetTitle, "Trip")
                }
                .apply(activity, FrameLayout(activity))
        val list = widget.findViewById<ListView>(R.id.ListView)
        val body =
            "Remember to collect the train tickets at the station before boarding. The meeting point is beside the main entrance."
        val content = render(activity, createBaseNote(body = body))
        val row = content.getChildAt(0)
        content.removeView(row)
        var loaded = false
        list.adapter =
            object : BaseAdapter() {
                override fun getCount() = 1

                override fun getItem(position: Int) = body

                override fun getItemId(position: Int) = position.toLong()

                override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                    if (loaded) row else TextView(activity).apply { text = "Loading" }
            }

        // The launcher can measure a short placeholder before the real RemoteViews arrive.
        fun exact(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)
        widget.measure(exact(240), exact(232))
        loaded = true
        widget.layout(0, 0, 240, 232)
        val text = list.getChildAt(0).findViewById<TextView>(R.id.Note)
        assertTrue(text.lineCount >= 3)
        assertEquals(
            widget.height - widget.findViewById<View>(R.id.WidgetControls).height,
            list.height,
        )
        assertTrue(text.bottom <= list.height)
        assertFalse(list.canScrollVertically(1))
        val root = FrameLayout(activity)
        root.addView(widget, FrameLayout.LayoutParams(240, 232))
        activity.setContentView(root)
        ShadowLooper.idleMainLooper()
        widget.captureRoboImage("WidgetNoteFormattingTest/wrappedBody.png")

        // A smaller widget should still scroll all the way to the last line.
        widget.measure(exact(240), exact(112))
        widget.layout(0, 0, 240, 112)
        assertTrue(list.canScrollVertically(1))
        list.scrollListBy(text.height)
        assertFalse(list.canScrollVertically(1))
        assertTrue(list.getChildAt(0).bottom <= list.height)
    }

    @Test
    fun scrollingMixedHeightRowsKeepsTextAndHeightWhenViewsAreReused() {
        val activity = hostActivity()
        val body =
            (1..16).joinToString("\n") {
                "# Chapter $it\n\nParagraph $it wraps across several lines at this width.\nEnd $it"
            }
        val note = createBaseNote(body = body).copy(id = 42L, format = NoteFormat.MARKDOWN)
        val views =
            checkNotNull(WidgetFactory(app, note.id).inlineWidget(note)).apply {
                setViewVisibility(R.id.Empty, View.GONE)
                setViewVisibility(R.id.ListView, View.VISIBLE)
            }
        val host = AppWidgetHostView(activity)
        val widget = roundTrip(views).apply(activity, host)
        host.addView(widget, FrameLayout.LayoutParams(240, 190))
        activity.setContentView(host)
        ShadowLooper.idleMainLooper()
        val list = widget.findViewById<ListView>(R.id.ListView)
        val rows = mutableMapOf<Int, Pair<String, Int>>()
        fun checkRows() {
            assertTrue(list.childCount > 0)
            list.children.forEachIndexed { index, row ->
                val position = list.firstVisiblePosition + index
                val text = row.findViewById<TextView>(R.id.Note).text.toString()
                val value = text to row.height
                assertEquals(value, rows.getOrPut(position) { value })
                if (index > 0) assertEquals(list.getChildAt(index - 1).bottom, row.top)
            }
        }

        for (direction in listOf(1, -1)) {
            var steps = 0
            checkRows()
            while (list.canScrollVertically(direction)) {
                assertTrue(++steps < 200)
                list.scrollListBy(direction * 90)
                checkRows()
                if (steps == 10 && direction == 1) {
                    val first = list.firstVisiblePosition
                    val top = list.getChildAt(0).top
                    assertTrue(first > 0)
                    roundTrip(views).reapply(activity, widget)
                    ShadowLooper.idleMainLooper()
                    assertEquals(first, list.firstVisiblePosition)
                    assertEquals(top, list.getChildAt(0).top)
                    checkRows()
                }
            }
        }
        assertEquals(list.count, rows.size)
        assertEquals("Table of contents", rows.getValue(0).first)
        assertEquals("End 16", rows.getValue(list.count - 1).first)
        assertEquals(0, list.firstVisiblePosition)
        assertTrue(rows.values.map { it.second }.distinct().size >= 3)
    }

    @Test
    fun oversizedNotesUseTheServiceWithoutTruncatingRows() {
        val note = createBaseNote(body = (1..500).joinToString("\n") { "Line $it" })
        val id = runBlocking { database.getBaseNoteDao().insert(note) }
        try {
            val factory = WidgetFactory(app, id)
            assertNull(factory.inlineWidget(note.copy(id = id)))
            factory.onDataSetChanged()
            assertEquals(500, factory.count)
            val activity = hostActivity()
            val last = roundTrip(factory.getViewAt(499)).apply(activity, FrameLayout(activity))
            assertEquals("Line 500", last.findViewById<TextView>(R.id.Note).text.toString())
        } finally {
            runBlocking { database.getBaseNoteDao().delete(id) }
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

    @Test
    fun noteStylesReachTheWidgetWithoutTheirDrawnSpans() {
        RuntimeEnvironment.setQualifiers("w800dp-h560dp")
        val activity = hostActivity()
        val note =
            createBaseNote(
                    body =
                        "Text and **bold**\n# Title with several words\n> Quote\n\n---\n\n```\ncode\n```"
                )
                .copy(format = NoteFormat.MARKDOWN)
        val root = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        val colored = listOf(NoteStyle.MODERN, NoteStyle.TERMINAL)
        for ((index, style) in NoteStyle.entries.withIndex()) {
            val widget = render(activity, note, style = style)
            val row = widget.getChildAt(1)
            val title = row.findViewById<TextView>(R.id.Note)
            assertEquals(style.widgetLineSpacing, title.lineSpacingMultiplier)
            assertEquals(style == NoteStyle.BOOK, title.typeface == Typeface.SERIF)
            assertEquals(style.headingSpace(1), row.paddingTop)
            assertEquals(
                "Text and bold\nTitle with several words\nQuote\n\n────\n\ncode",
                widget.body().toString(),
            )
            val colors = widget.body().run { getSpans(0, length, ForegroundColorSpan::class.java) }
            assertEquals(if (style in colored) 1 else 0, colors.size)
            assertEquals(
                1,
                (title.text as Spanned)
                    .run { getSpans(0, length, LineHeightSpan::class.java) }
                    .size,
            )
            if (index % 3 == 0) root.addView(LinearLayout(activity))
            (root.children.last() as LinearLayout).addView(
                widget,
                LinearLayout.LayoutParams(200, 280),
            )
        }
        activity.setContentView(root)
        ShadowLooper.idleMainLooper()
        root.captureRoboImage("WidgetNoteFormattingTest/styles.png")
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

    private fun render(
        activity: Activity,
        note: BaseNote,
        folded: Set<Int>? = null,
        style: NoteStyle = NoteStyle.STANDARD,
    ): LinearLayout {
        val id = runBlocking { database.getBaseNoteDao().insert(note) }
        try {
            preferences.setNoteStyle(id, style)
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
            preferences.setNoteStyle(id, NoteStyle.STANDARD)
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
