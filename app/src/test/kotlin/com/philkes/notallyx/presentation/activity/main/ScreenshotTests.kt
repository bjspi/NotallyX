package com.philkes.notallyx.presentation.activity.main

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import androidx.annotation.IdRes
import androidx.annotation.StringRes
import androidx.appcompat.widget.Toolbar
import androidx.core.view.GravityCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.core.widget.NestedScrollView
import androidx.drawerlayout.widget.DrawerLayout
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.click
import androidx.test.espresso.action.ViewActions.closeSoftKeyboard
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.action.ViewActions.scrollTo
import androidx.test.espresso.action.ViewActions.typeText
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.RootMatchers.isDialog
import androidx.test.espresso.matcher.ViewMatchers.Visibility
import androidx.test.espresso.matcher.ViewMatchers.isChecked
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.isEnabled
import androidx.test.espresso.matcher.ViewMatchers.isRoot
import androidx.test.espresso.matcher.ViewMatchers.withEffectiveVisibility
import androidx.test.espresso.matcher.ViewMatchers.withId
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.RoborazziOptions
import com.github.takahirom.roborazzi.RoborazziRule
import com.github.takahirom.roborazzi.captureRoboImage
import com.philkes.notallyx.R
import com.philkes.notallyx.data.ShadowContextImplMedia
import com.philkes.notallyx.data.imports.google.GoogleKeepImporterTest.Companion.createBaseNote
import com.philkes.notallyx.data.model.Label
import com.philkes.notallyx.data.model.NoteFormat
import com.philkes.notallyx.data.model.Reminder
import com.philkes.notallyx.data.model.Type
import com.philkes.notallyx.presentation.activity.main.MainActivity.Companion.EXTRA_FRAGMENT_TO_OPEN
import com.philkes.notallyx.presentation.activity.note.EditActivity.Companion.EXTRA_SELECTED_BASE_NOTE
import com.philkes.notallyx.presentation.activity.note.EditNoteActivity
import com.philkes.notallyx.presentation.view.note.NoteLinesDrawable
import com.philkes.notallyx.presentation.view.note.action.MoreNoteBottomSheet
import com.philkes.notallyx.presentation.view.note.renderedBody
import com.philkes.notallyx.presentation.viewmodel.preference.NotesView
import com.philkes.notallyx.presentation.widget.WidgetFactory
import com.philkes.notallyx.presentation.widget.WidgetNoteRow
import com.philkes.notallyx.presentation.widget.WidgetProvider
import com.philkes.notallyx.presentation.widget.widgetNoteRows
import com.philkes.notallyx.test.FakeAndroidKeyStore
import com.philkes.notallyx.test.app
import com.philkes.notallyx.test.byContentDescription
import com.philkes.notallyx.test.byId
import com.philkes.notallyx.test.byText
import com.philkes.notallyx.test.context
import com.philkes.notallyx.test.database
import com.philkes.notallyx.test.generateNotes
import com.philkes.notallyx.test.onPositionView
import com.philkes.notallyx.test.preferences
import com.philkes.notallyx.test.toMillis
import com.philkes.notallyx.test.waitUntilSucceeds
import io.mockk.clearStaticMockk
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.hamcrest.Matchers.not
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowLooper

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    manifest = Config.NONE,
    sdk = [35],
    shadows = [ShadowContextImplMedia::class],
    qualifiers = RobolectricDeviceQualifiers.Pixel5,
)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ScreenshotTests {
    @get:Rule
    val roborazziRule =
        RoborazziRule(
            options =
                RoborazziRule.Options(
                    roborazziOptions =
                        RoborazziOptions(
                            compareOptions =
                                RoborazziOptions.CompareOptions(
                                    changeThreshold = 0.05f // For 1% accepted difference
                                    //                    imageComparator = SimpleImageComparator(
                                    //                        maxDistance = 0.007F, // 0.001F is
                                    // default value from Differ
                                    //                        vShift = 2, // Increasing the shift
                                    // can help resolve antialiasing issues
                                    //                        hShift = 2 // Increasing the shift can
                                    // help resolve antialiasing issues
                                    //                    )
                                )
                        )
                )
        )

    private val fixedTime = Date("2026-01-02 12:00".toMillis())

    companion object {
        @JvmStatic
        @BeforeClass
        fun beforeClass() {
            FakeAndroidKeyStore.setup
        }
    }

    @After
    fun tearDown() {
        // Clean up static mocks after each test
        clearStaticMockk(EncryptedSharedPreferences::class)
    }

    @Test
    fun editNote() = runTest {
        val noteId =
            withContext(Dispatchers.IO) {
                    database.getBaseNoteDao().insert(generateNotes(1, fixedTime))
                }
                .first()
        val intent =
            Intent(context, EditNoteActivity::class.java).apply {
                putExtra(EXTRA_SELECTED_BASE_NOTE, noteId)
            }
        ActivityScenario.launch<EditNoteActivity>(intent).use { scenario ->
            onView(isRoot())
                .captureRoboImage(
                    "${ScreenshotTests::class.java.simpleName}/editNote/00_initial.png"
                )
            onView(withId(R.id.EnterTitle)).perform(typeText("Test Title"))
            onView(withId(R.id.EnterBody)).perform(typeText("Test Body"))
            onView(isRoot())
                .captureRoboImage(
                    "${ScreenshotTests::class.java.simpleName}/editNote/01_title_and_body.png"
                )
        }
    }

    @Test
    fun enterAfterSmileyKeepsBothHalvesTogether() = runTest {
        val source = "Hello 🙂 there"
        val noteId =
            withContext(Dispatchers.IO) {
                database.getBaseNoteDao().insert(createBaseNote(body = source))
            }
        try {
            val intent =
                Intent(context, EditNoteActivity::class.java)
                    .putExtra(EXTRA_SELECTED_BASE_NOTE, noteId)
            ActivityScenario.launch<EditNoteActivity>(intent).use { scenario ->
                waitUntilSucceeds { R.id.EnterBody.byId().check(matches(withText(source))) }
                scenario.onActivity { activity ->
                    val body = activity.findViewById<EditText>(R.id.EnterBody)
                    body.requestFocus()
                    val input = checkNotNull(body.onCreateInputConnection(EditorInfo()))
                    // A preview tap can estimate a cursor inside the UTF-16 pair.
                    body.setSelection(source.indexOf("🙂") + 1)
                    input.commitText("\n", 1)
                    assertEquals("Hello 🙂\n there", body.text.toString())
                    assertEquals("Hello 🙂\n there", activity.notallyModel.body.toString())
                }
            }
        } finally {
            withContext(Dispatchers.IO) { database.getBaseNoteDao().delete(noteId) }
        }
    }

    @Test
    fun widgetOpensTappedLineInTextAndMarkdownPreview() = runTest {
        for (format in listOf(NoteFormat.TEXT, NoteFormat.MARKDOWN)) {
            val markdown = format == NoteFormat.MARKDOWN
            val source =
                (1..120).joinToString("\n") { if (markdown) "**Line $it**" else "Line $it" }
            val note =
                createBaseNote(body = source, timestamp = fixedTime.time).copy(format = format)
            val noteId = withContext(Dispatchers.IO) { database.getBaseNoteDao().insert(note) }
            try {
                val rows = widgetNoteRows(note.renderedBody(), tocDepth = 0, section = -1)
                val target = rows[79] as WidgetNoteRow.Text
                val click = WidgetProvider.getWidgetOpenNoteIntent(Type.NOTE, noteId, target.start)
                WidgetProvider().onReceive(app, click)
                val intent = shadowOf(app).nextStartedActivity
                ActivityScenario.launch<EditNoteActivity>(intent).use {
                    val bodyId = if (markdown) R.id.MarkdownPreview else R.id.EnterBody
                    waitUntilSucceeds {
                        bodyId.byId().check { view, error ->
                            error?.let { throw it }
                            val body = view as TextView
                            val scroll =
                                body.rootView.findViewById<NestedScrollView>(R.id.ScrollView)
                            val offset = body.text.indexOf("Line 80")
                            assertTrue(offset > 0)
                            val line = body.layout.getLineForOffset(offset)
                            assertEquals(
                                body.top + body.totalPaddingTop + body.layout.getLineTop(line),
                                scroll.scrollY,
                            )
                        }
                    }
                    if (markdown)
                        onView(isRoot()).captureRoboImage("ScreenshotTests/widget/markdownLine.png")
                }
            } finally {
                withContext(Dispatchers.IO) { database.getBaseNoteDao().delete(noteId) }
            }
        }
    }

    @Test
    @Config(qualifiers = "+de-rDE")
    fun chapterButtonsFoldNestedHeadingsWithoutContentsAndRespectDisabledMarkers() = runTest {
        val source = "# Reise\n## Zug\nPlatz 42\n# Hotel\nZimmer 1"
        val note =
            createBaseNote(body = source, timestamp = fixedTime.time)
                .copy(format = NoteFormat.MARKDOWN)
        val id = withContext(Dispatchers.IO) { database.getBaseNoteDao().insert(note) }
        val intent =
            Intent(context, EditNoteActivity::class.java).putExtra(EXTRA_SELECTED_BASE_NOTE, id)
        try {
            preferences.setMarkdownTocDepth(id, 0)
            preferences.setChapterOptions(id, true, false)
            ActivityScenario.launch<EditNoteActivity>(intent).use { scenario ->
                waitUntilSucceeds { R.id.ExpandChapters.byId().check(matches(not(isEnabled()))) }
                R.id.CollapseChapters.byId().perform(click())
                waitUntilSucceeds {
                    R.id.MarkdownPreview.byId().check(matches(withText("▸Reise\n▸Hotel")))
                    R.id.CollapseChapters.byId().check(matches(not(isEnabled())))
                }
                assertEquals(3, preferences.foldedChapters(id, source.hashCode()).size)
                onView(isRoot()).captureRoboImage("ScreenshotTests/markdownNote/allCollapsed.png")
                R.id.ExpandChapters.byId().perform(click())
                waitUntilSucceeds {
                    R.id.MarkdownPreview.byId()
                        .check(matches(withText("▾Reise\n▾Zug\nPlatz 42\n▾Hotel\nZimmer 1")))
                }
                assertTrue(preferences.foldedChapters(id, source.hashCode()).isEmpty())
                scenario.onActivity { clickNoteAction(it, R.string.tap_for_more_options) }
                onView(withText(R.string.table_of_contents_settings))
                    .inRoot(isDialog())
                    .perform(click())
                onView(withId(R.id.folding)).inRoot(isDialog()).perform(click())
                onView(withText(R.string.save)).inRoot(isDialog()).perform(click())
                waitUntilSucceeds {
                    R.id.ChapterControls.byId(checkDisplayed = false)
                        .check(matches(withEffectiveVisibility(Visibility.GONE)))
                    R.id.MarkdownPreview.byId()
                        .check(matches(withText("Reise\nZug\nPlatz 42\nHotel\nZimmer 1")))
                }
                scenario.onActivity { assertEquals(source, it.notallyModel.body.toString()) }
            }
        } finally {
            preferences.resetMarkdownNavigation(listOf(id))
            withContext(Dispatchers.IO) { database.getBaseNoteDao().delete(id) }
        }
    }

    @Test
    fun foldChaptersAndJumpFromFloatingContents() = runTest {
        val source = "# Trip\nTickets\n## Train\nSeat 42\n# Hotel\nCheck in at 3 pm"
        val note =
            createBaseNote(body = source, timestamp = fixedTime.time)
                .copy(format = NoteFormat.MARKDOWN)
        val id = withContext(Dispatchers.IO) { database.getBaseNoteDao().insert(note) }
        try {
            val intent =
                Intent(context, EditNoteActivity::class.java).putExtra(EXTRA_SELECTED_BASE_NOTE, id)
            ActivityScenario.launch<EditNoteActivity>(intent).use { scenario ->
                waitUntilSucceeds { R.id.MarkdownPreview.byId().check(matches(isDisplayed())) }
                scenario.onActivity { clickNoteAction(it, R.string.tap_for_more_options) }
                onView(withText(R.string.table_of_contents_settings))
                    .inRoot(isDialog())
                    .perform(click())
                onView(withId(R.id.folding)).inRoot(isDialog()).check(matches(isChecked()))
                onView(withId(R.id.floating)).inRoot(isDialog()).check(matches(isChecked()))
                onView(isRoot())
                    .inRoot(isDialog())
                    .captureRoboImage("ScreenshotTests/markdownNote/chapterOptions.png")
                onView(withText(R.string.save)).inRoot(isDialog()).perform(click())
                waitUntilSucceeds { R.id.FloatingContents.byId().check(matches(isDisplayed())) }
                scenario.onActivity { activity ->
                    val view = activity.findViewById<TextView>(R.id.MarkdownPreview)
                    val toolbar = activity.findViewById<Toolbar>(R.id.Toolbar)
                    val collapse = toolbar.findViewById<View>(R.id.CollapseChapters)
                    val search = toolbar.findViewById<View>(toolbar.menu.getItem(0).itemId)
                    assertEquals(
                        activity.getString(R.string.search),
                        search.contentDescription.toString(),
                    )
                    val collapsePosition = IntArray(2)
                    val searchPosition = IntArray(2)
                    collapse.getLocationOnScreen(collapsePosition)
                    search.getLocationOnScreen(searchPosition)
                    assertTrue(collapsePosition[0] + collapse.width <= searchPosition[0])
                    val body = view.layout.getPrimaryHorizontal(view.text.indexOf("Tickets"))
                    for (number in listOf("1) Trip", "1.1) Train", "2) Hotel")) {
                        assertEquals(
                            body,
                            view.layout.getPrimaryHorizontal(view.text.indexOf(number)),
                            1f,
                        )
                    }
                    val time = SystemClock.uptimeMillis()
                    val x = view.totalPaddingLeft + view.layout.getPrimaryHorizontal(1) / 2
                    val y = view.totalPaddingTop + view.layout.getLineBottom(0) / 2f
                    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        val event = MotionEvent.obtain(time, time, action, x, y, 0)
                        view.dispatchTouchEvent(event)
                        event.recycle()
                    }
                }
                val collapsed = "▸1) Trip\n▾2) Hotel\nCheck in at 3 pm"
                waitUntilSucceeds {
                    R.id.MarkdownPreview.byId().check(matches(withText(collapsed)))
                }
                onView(isRoot()).captureRoboImage("ScreenshotTests/markdownNote/foldedChapters.png")
                val factory =
                    withContext(Dispatchers.IO) {
                        WidgetFactory(app, id).apply { onDataSetChanged() }
                    }
                assertEquals(7, factory.count)
                scenario.onActivity { activity ->
                    val parent = activity.findViewById<ViewGroup>(R.id.ContentLayout)
                    val first = factory.getViewAt(4).apply(activity, parent)
                    assertEquals(
                        "▸",
                        first.findViewById<TextView>(R.id.ChapterArrow).text.toString(),
                    )
                    assertEquals("1) Trip", first.findViewById<TextView>(R.id.Note).text.toString())
                    activity.startSearch()
                    assertEquals(
                        View.GONE,
                        activity.findViewById<View>(R.id.ChapterControls).visibility,
                    )
                    assertTrue(
                        activity
                            .findViewById<TextView>(R.id.MarkdownPreview)
                            .text
                            .contains("Seat 42")
                    )
                }
                scenario.onActivity { activity ->
                    activity
                        .findViewById<ViewGroup>(R.id.Toolbar)
                        .children
                        .first { it is android.widget.ImageButton }
                        .performClick()
                }
                waitUntilSucceeds {
                    R.id.MarkdownPreview.byId().check(matches(withText(collapsed)))
                }
                R.id.FloatingContents.byId().perform(click())
                onView(withText("\u20031.1) Train")).inRoot(isDialog()).perform(click())
                scenario.onActivity { activity ->
                    assertTrue(
                        activity
                            .findViewById<TextView>(R.id.MarkdownPreview)
                            .text
                            .contains("Seat 42")
                    )
                    assertEquals(
                        source,
                        activity.findViewById<TextView>(R.id.EnterBody).text.toString(),
                    )
                }
                val provider = WidgetProvider()
                provider.applyChapterChange(app, WidgetProvider.getChapterIntent(id, 1, 0, true))
                assertTrue(preferences.foldedChapters(id, source.hashCode()).isEmpty())
                provider.applyChapterChange(
                    app,
                    WidgetProvider.getChapterIntent(id, source.hashCode(), 0, true),
                )
                assertEquals(setOf(0), preferences.foldedChapters(id, source.hashCode()))
                preferences.setMarkdownTocDepth(id, 2)
                provider.applyChapterChange(app, WidgetProvider.getWidgetShowSectionIntent(id, 1))
                assertTrue(preferences.foldedChapters(id, source.hashCode()).isEmpty())
            }
        } finally {
            preferences.setChapterOptions(id, false, false)
            preferences.resetMarkdownNavigation(listOf(id))
            withContext(Dispatchers.IO) { database.getBaseNoteDao().delete(id) }
        }
    }

    @Test
    fun numberedContentsMatchInPreviewAndWidget() = runTest {
        val source = "# Trip\n## Train\n### Seat\n# Hotel"
        val note =
            createBaseNote(body = source, timestamp = fixedTime.time)
                .copy(format = NoteFormat.MARKDOWN)
        val id = withContext(Dispatchers.IO) { database.getBaseNoteDao().insert(note) }
        val entries = listOf("1) Trip", "1.1) Train", "2) Hotel")
        try {
            val intent =
                Intent(context, EditNoteActivity::class.java).putExtra(EXTRA_SELECTED_BASE_NOTE, id)
            ActivityScenario.launch<EditNoteActivity>(intent).use { scenario ->
                val title = app.getString(R.string.table_of_contents)
                waitUntilSucceeds {
                    R.id.TableOfContents.byId()
                        .check(matches(withText((listOf(title) + entries).joinToString("\n"))))
                }
                val factory =
                    withContext(Dispatchers.IO) {
                        WidgetFactory(app, id).apply { onDataSetChanged() }
                    }
                scenario.onActivity { activity ->
                    val parent = activity.findViewById<ViewGroup>(R.id.ContentLayout)
                    val labels =
                        (1..3).map {
                            factory
                                .getViewAt(it)
                                .apply(activity, parent)
                                .findViewById<TextView>(R.id.Note)
                                .text
                                .toString()
                        }
                    assertEquals(entries, labels)
                    assertEquals(
                        "1) Trip",
                        factory
                            .getViewAt(4)
                            .apply(activity, parent)
                            .findViewById<TextView>(R.id.Note)
                            .text
                            .toString(),
                    )
                }
                onView(isRoot())
                    .captureRoboImage("ScreenshotTests/markdownNote/numberedContents.png")
                scenario.onActivity { activity ->
                    clickNoteAction(activity, R.string.tap_for_more_options)
                }
                onView(withText(R.string.table_of_contents_settings))
                    .inRoot(isDialog())
                    .perform(click())
                onView(withText(R.string.toc_main_headings)).inRoot(isDialog()).perform(click())
                onView(withText(R.string.save)).inRoot(isDialog()).perform(click())
                waitUntilSucceeds {
                    R.id.TableOfContents.byId()
                        .check(matches(withText("$title\n1) Trip\n2) Hotel")))
                }
                R.id.MarkdownPreview.byId()
                    .check(matches(withText("▾1) Trip\n▾Train\nSeat\n2) Hotel")))
                assertEquals(1, preferences.getMarkdownTocDepth(id))
                withContext(Dispatchers.IO) { factory.onDataSetChanged() }
                scenario.onActivity { activity ->
                    val parent = activity.findViewById<ViewGroup>(R.id.ContentLayout)
                    val second = factory.getViewAt(2).apply(activity, parent)
                    assertEquals(
                        "2) Hotel",
                        second.findViewById<TextView>(R.id.Note).text.toString(),
                    )
                }
                scenario.onActivity { clickNoteAction(it, R.string.tap_for_more_options) }
                onView(withText(R.string.table_of_contents_settings))
                    .inRoot(isDialog())
                    .perform(click())
                onView(withText(R.string.off)).inRoot(isDialog()).perform(click())
                onView(withText(R.string.save)).inRoot(isDialog()).perform(click())
                waitUntilSucceeds {
                    R.id.MarkdownPreview.byId()
                        .check(matches(withText("▾Trip\n▾Train\nSeat\nHotel")))
                    R.id.FloatingContents.byId().check(matches(isDisplayed()))
                }
                assertEquals(0, preferences.getMarkdownTocDepth(id))
                withContext(Dispatchers.IO) { factory.onDataSetChanged() }
                assertEquals(4, factory.count)
                scenario.onActivity { activity ->
                    val parent = activity.findViewById<ViewGroup>(R.id.ContentLayout)
                    val first = factory.getViewAt(0).apply(activity, parent)
                    assertEquals("Trip", first.findViewById<TextView>(R.id.Note).text.toString())
                }
            }
        } finally {
            preferences.resetMarkdownNavigation(listOf(id))
            withContext(Dispatchers.IO) { database.getBaseNoteDao().delete(id) }
        }
    }

    @Test
    fun markdownNoteUsesTheSavedFormatAndRendersUntilEditing() = runTest {
        val source = "# A heading\n**Body**"
        val noteId =
            withContext(Dispatchers.IO) {
                database
                    .getBaseNoteDao()
                    .insert(
                        createBaseNote(title = "Example", body = source, timestamp = fixedTime.time)
                    )
            }
        assertTrue(preferences.newNotesUseMarkdown.value)
        val initialNotesView = preferences.notesView.value
        try {
            val intent =
                Intent(context, EditNoteActivity::class.java)
                    .putExtra(EXTRA_SELECTED_BASE_NOTE, noteId)
            ActivityScenario.launch<EditNoteActivity>(intent).use { scenario ->
                waitUntilSucceeds { R.id.EnterBody.byId().check(matches(withText(source))) }
                scenario.onActivity { activity ->
                    clickNoteAction(activity, R.string.tap_for_more_options)
                    val manager = activity.supportFragmentManager
                    manager.executePendingTransactions()
                    val sheet =
                        manager.findFragmentByTag(MoreNoteBottomSheet.TAG) as MoreNoteBottomSheet
                    val formatAction = sheet.layout.getChildAt(0) as TextView
                    assertEquals("Note format: Text with formatting", formatAction.text.toString())
                    formatAction.performClick()
                }
                onView(withText(R.string.note_format_markdown)).inRoot(isDialog()).perform(click())
                scenario.onActivity { activity ->
                    assertEquals(NoteFormat.MARKDOWN, activity.notallyModel.format)
                }
                waitUntilSucceeds {
                    R.id.MarkdownPreview.byId().check(matches(isDisplayed()))
                    R.id.MarkdownPreview.byId().check(matches(withText("▾1) A heading\nBody")))
                }
                onView(isRoot()).captureRoboImage("ScreenshotTests/markdownNote/preview.png")
                scenario.onActivity { activity ->
                    // The layout handles clicks, but only a tap below the preview opens the editor.
                    assertTrue(activity.findViewById<View>(R.id.ContentLayout).performClick())
                    assertEquals(View.GONE, activity.findViewById<View>(R.id.EnterBody).visibility)
                    assertEquals(
                        View.VISIBLE,
                        activity.findViewById<View>(R.id.MarkdownPreview).visibility,
                    )
                    activity.findViewById<View>(R.id.MarkdownPreview).performClick()
                    val insetsTarget = activity.findViewById<View>(R.id.main_content_layout)
                    val ime = WindowInsetsCompat.Type.ime()
                    val insets = WindowInsetsCompat.Builder()
                    ViewCompat.dispatchApplyWindowInsets(
                        insetsTarget,
                        insets.setVisible(ime, true).build(),
                    )
                }
                R.id.EnterBody.byId().check(matches(isDisplayed()))
                R.id.EnterBody.byId().check(matches(withText(source)))
                R.id.ChapterControls.byId(checkDisplayed = false)
                    .check(matches(withEffectiveVisibility(Visibility.GONE)))
                scenario.onActivity { activity ->
                    val insetsTarget = activity.findViewById<View>(R.id.main_content_layout)
                    ViewCompat.dispatchApplyWindowInsets(
                        insetsTarget,
                        WindowInsetsCompat.Builder().build(),
                    )
                }
                waitUntilSucceeds {
                    R.id.MarkdownPreview.byId().check(matches(isDisplayed()))
                    R.id.MarkdownPreview.byId().check(matches(withText("▾1) A heading\nBody")))
                }
            }
            val saved = withContext(Dispatchers.IO) { database.getBaseNoteDao().get(noteId) }
            assertEquals(NoteFormat.MARKDOWN, saved?.format)
            assertEquals(source, saved?.body)

            for (view in listOf(NotesView.LIST, NotesView.GRID)) {
                preferences.notesView.save(view)
                var openNote: Intent? = null
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    waitUntilSucceeds {
                        R.id.Note.byId().check(matches(withText("1) A heading\nBody")))
                    }
                    val screenshot = if (view == NotesView.GRID) "grid" else "overview"
                    onView(isRoot())
                        .captureRoboImage("ScreenshotTests/markdownNote/$screenshot.png")
                    if (view == NotesView.GRID) {
                        scenario.onActivity { activity ->
                            activity
                                .findViewById<RecyclerView>(R.id.MainListView)
                                .children
                                .first {
                                    it.findViewById<TextView>(R.id.Title)?.text.toString() ==
                                        "Example"
                                }
                                .performClick()
                            openNote = shadowOf(activity).nextStartedActivityForResult.intent
                        }
                    }
                }
                if (view == NotesView.GRID) {
                    val intent = checkNotNull(openNote)
                    assertEquals(noteId, intent.getLongExtra(EXTRA_SELECTED_BASE_NOTE, -1))
                    ActivityScenario.launch<EditNoteActivity>(intent).use {
                        waitUntilSucceeds {
                            R.id.MarkdownPreview.byId()
                                .check(matches(withText("▾1) A heading\nBody")))
                            onView(withId(R.id.EnterBody))
                                .check(matches(withEffectiveVisibility(Visibility.GONE)))
                        }
                    }
                }
            }

            ActivityScenario.launch(EditNoteActivity::class.java).use { scenario ->
                waitUntilSucceeds { R.id.MarkdownPreview.byId().check(matches(isDisplayed())) }
                scenario.onActivity { assertEquals(NoteFormat.MARKDOWN, it.notallyModel.format) }
            }
        } finally {
            preferences.notesView.save(initialNotesView)
        }
    }

    private fun clickNoteAction(activity: EditNoteActivity, @StringRes label: Int) {
        val description = activity.getString(label)
        activity
            .findViewById<ViewGroup>(R.id.BottomAppBarRight)
            .children
            .first { it.contentDescription == description }
            .performClick()
    }

    @Test
    fun linedNotesFollowWrappedAndBlankLinesInPreviewAndEditor() = runTest {
        val paragraph =
            "Every visible line follows the size and wrapping of the text. ".repeat(3).trim()
        val source = "# A heading\n\n$paragraph\n\n- First item\n  - Nested item"
        val noteId =
            withContext(Dispatchers.IO) {
                database
                    .getBaseNoteDao()
                    .insert(
                        createBaseNote(
                                title = "Lined note",
                                body = source,
                                timestamp = fixedTime.time,
                            )
                            .copy(format = NoteFormat.MARKDOWN)
                    )
            }
        val originalPreference = preferences.linedNotes.value
        preferences.linedNotes.save(false)
        try {
            val intent =
                Intent(context, EditNoteActivity::class.java)
                    .putExtra(EXTRA_SELECTED_BASE_NOTE, noteId)
            ActivityScenario.launch<EditNoteActivity>(intent).use { scenario ->
                waitUntilSucceeds {
                    R.id.MarkdownPreview.byId()
                        .check(
                            matches(
                                withText(
                                    "▾1) A heading\n\n$paragraph\n\n• First item\n– Nested item"
                                )
                            )
                        )
                }
                scenario.onActivity {
                    assertNull(it.findViewById<View>(R.id.MarkdownPreview).background)
                }
                preferences.linedNotes.save(true)
                waitUntilSucceeds {
                    R.id.MarkdownPreview.byId().check { view, error ->
                        error?.let { throw it }
                        assertLinesAtTextBaselines(view as TextView)
                    }
                }
                onView(isRoot()).captureRoboImage("ScreenshotTests/linedNotes/preview.png")
                scenario.onActivity { it.findViewById<View>(R.id.MarkdownPreview).performClick() }
                waitUntilSucceeds {
                    R.id.EnterBody.byId().check { view, error ->
                        error?.let { throw it }
                        assertLinesAtTextBaselines(view as TextView)
                    }
                }
                onView(isRoot()).captureRoboImage("ScreenshotTests/linedNotes/editor.png")
            }
        } finally {
            preferences.linedNotes.save(originalPreference)
            withContext(Dispatchers.IO) { database.getBaseNoteDao().delete(noteId) }
        }
    }

    private fun assertLinesAtTextBaselines(view: TextView) {
        val lines = view.background
        assertTrue(lines is NoteLinesDrawable)
        val layout = checkNotNull(view.layout)
        assertTrue(layout.lineCount > view.text.count { it == '\n' } + 1)
        val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        try {
            lines.setBounds(0, 0, view.width, view.height)
            lines.draw(Canvas(bitmap))
            val x = view.compoundPaddingLeft + 2
            for (index in 0 until layout.lineCount) {
                val y =
                    view.totalPaddingTop - view.scrollY +
                        layout.getLineBaseline(index) +
                        view.resources.displayMetrics.density
                assertTrue(
                    "Missing line at text row $index",
                    (y.toInt() - 1..y.toInt() + 1).any {
                        it in 0 until bitmap.height && Color.alpha(bitmap.getPixel(x, it)) > 0
                    },
                )
            }
            assertEquals(0, Color.alpha(bitmap.getPixel(x, view.paddingTop)))
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun settings() = runTest {
        val intent =
            Intent(context, MainActivity::class.java).apply {
                putExtra(EXTRA_FRAGMENT_TO_OPEN, R.id.Settings)
            }
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            onView(isRoot())
                .captureRoboImage(
                    "${ScreenshotTests::class.java.simpleName}/settings/00_initial.png"
                )
            scenario.scrollAndScreenshotScrollView(
                R.id.NestedScrollView,
                {
                    "${ScreenshotTests::class.java.simpleName}/settings/${"%02d".format(it)}_settings_scroll.png"
                },
            )
        }
    }

    @Test
    fun navigationDrawer() = runTest {
        withContext(Dispatchers.IO) {
            database.getLabelDao().apply { insert((1..5).map { Label("Label$it", it) }) }
            preferences.labelsHidden.save(setOf("Label1", "Label4"))
        }
        val intent =
            Intent(context, MainActivity::class.java).apply {
                putExtra(EXTRA_FRAGMENT_TO_OPEN, R.id.Labels)
            }
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            scenario.onActivity { activity ->
                val drawerLayout = activity.findViewById<DrawerLayout>(R.id.DrawerLayout)
                drawerLayout.openDrawer(GravityCompat.START, false) // false = disable animation
            }
            onView(isRoot())
                .captureRoboImage(
                    "${ScreenshotTests::class.java.simpleName}/navigationDrawer/00_initial.png"
                )
        }
    }

    @Test
    fun labels() = runTest {
        withContext(Dispatchers.IO) {
            database.getLabelDao().apply { insert((1..5).map { Label("Label$it", it) }) }
            preferences.labelsHidden.save(setOf("Label1", "Label4"))
        }
        val intent =
            Intent(context, MainActivity::class.java).apply {
                putExtra(EXTRA_FRAGMENT_TO_OPEN, R.id.Labels)
            }
        ActivityScenario.launch<MainActivity>(intent).use { scenario ->
            onView(isRoot())
                .captureRoboImage("${ScreenshotTests::class.java.simpleName}/labels/00_initial.png")

            // Edit Label
            R.id.MainListView.byId().onPositionView(1, withId(R.id.EditButton)).perform(click())
            R.id.EditText.byId()
                .inRoot(isDialog())
                .perform(replaceText(""), typeText("Label Foo"), closeSoftKeyboard())
            onView(isRoot())
                .inRoot(isDialog())
                .captureRoboImage(
                    "${ScreenshotTests::class.java.simpleName}/labels/01_edit_label_dialog.png"
                )
            R.string.save
                .byText(withId(android.R.id.button1))
                .inRoot(isDialog())
                .perform(scrollTo(), click())
            waitUntilSucceeds {
                R.id.MainListView.byId()
                    .onPositionView(1, withId(R.id.LabelText))
                    .check(matches(withText("Label Foo")))
            }
            onView(isRoot())
                .captureRoboImage(
                    "${ScreenshotTests::class.java.simpleName}/labels/02_edit_label_saved.png"
                )

            // Toggle Visibilities
            R.id.MainListView.byId()
                .onPositionView(1, withId(R.id.VisibilityButton))
                .perform(click())
            R.id.MainListView.byId()
                .onPositionView(0, withId(R.id.VisibilityButton))
                .perform(click())
            onView(isRoot())
                .captureRoboImage(
                    "${ScreenshotTests::class.java.simpleName}/labels/03_label_visibility_toggled.png"
                )

            // Delete Label
            R.id.MainListView.byId().onPositionView(2, withId(R.id.DeleteButton)).perform(click())
            onView(isRoot())
                .inRoot(isDialog())
                .captureRoboImage(
                    "${ScreenshotTests::class.java.simpleName}/labels/04_delete_label_dialog.png"
                )
            R.string.delete
                .byText(withId(android.R.id.button1))
                .inRoot(isDialog())
                .perform(scrollTo(), click())
            waitUntilSucceeds {
                R.id.MainListView.byId()
                    .onPositionView(2, withId(R.id.LabelText))
                    .check(matches(withText("Label2")))
            }
            onView(isRoot())
                .captureRoboImage(
                    "${ScreenshotTests::class.java.simpleName}/labels/05_deleted_label.png"
                )

            // Add Label
            R.string.add_label.byContentDescription().perform(click())
            R.id.EditText.byId()
                .inRoot(isDialog())
                .perform(typeText("Label New"), closeSoftKeyboard())
            onView(isRoot())
                .inRoot(isDialog())
                .captureRoboImage(
                    "${ScreenshotTests::class.java.simpleName}/labels/06_new_label_dialog.png"
                )
            R.string.save
                .byText(withId(android.R.id.button1))
                .inRoot(isDialog())
                .perform(scrollTo(), click())
            waitUntilSucceeds {
                R.id.MainListView.byId()
                    .onPositionView(0, withId(R.id.LabelText))
                    .check(matches(withText("Label New")))
            }
            onView(isRoot())
                .captureRoboImage(
                    "${ScreenshotTests::class.java.simpleName}/labels/07_label_added.png"
                )
        }
    }

    @Test
    fun reminders() {
        SystemClock.setCurrentTimeMillis(fixedTime.time)
        // 1. Insert notes with reminders: one elapsed (past, no repetition), one upcoming (future)
        runBlocking {
            val now = fixedTime.time
            database
                .getBaseNoteDao()
                .insert(
                    listOf(
                        createBaseNote(
                            title = "ElapsedNote",
                            body = "Body",
                            reminders =
                                listOf(
                                    Reminder(
                                        id = 1L,
                                        dateTime = Date(now - 24 * 60 * 60 * 1000),
                                        repetition = null,
                                    )
                                ),
                        ),
                        createBaseNote(
                            title = "FutureNote",
                            body = "Body",
                            reminders =
                                listOf(
                                    Reminder(
                                        id = 2L,
                                        dateTime = Date(now + 24 * 60 * 60 * 1000),
                                        repetition = null,
                                    )
                                ),
                        ),
                    )
                )
        }
        val intent =
            Intent(context, MainActivity::class.java).apply {
                putExtra(EXTRA_FRAGMENT_TO_OPEN, R.id.Reminders)
            }
        ActivityScenario.launch<MainActivity>(intent).use {
            onView(isRoot())
                .captureRoboImage(
                    "${ScreenshotTests::class.java.simpleName}/reminders/00_initial.png"
                )
            R.id.elapsed.byId().perform(click())
            onView(isRoot())
                .captureRoboImage(
                    "${ScreenshotTests::class.java.simpleName}/reminders/01_elapsed.png"
                )

            R.id.upcoming.byId().perform(click())
            onView(isRoot())
                .captureRoboImage(
                    "${ScreenshotTests::class.java.simpleName}/reminders/02_upcoming.png"
                )

            R.id.all.byId().perform(click())
            onView(isRoot())
                .captureRoboImage("${ScreenshotTests::class.java.simpleName}/reminders/03_all.png")
        }
    }

    @Test
    fun notesOverview() = runTest {
        withContext(Dispatchers.IO) {
            database.getBaseNoteDao().apply {
                insert(
                    (1..10).flatMap { idx ->
                        // TODO: add dummy images arbitrarly
                        generateNotes(idx, fixedTime)
                    }
                )
            }
        }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            // Get total count from adapter safely on the main thread
            scenario.scrollAndScreenshotRecyclerView(
                recyclerViewId = R.id.MainListView,
                {
                    "${ScreenshotTests::class.java.simpleName}/notesOverview/${"%02d".format(it)}_notes_overview_scroll.png"
                },
            )
        }
    }

    /**
     * Scrolls through a ScrollView or NestedScrollView in step increments equal to a fraction of
     * its visible height and captures a Roborazzi screenshot at each step.
     *
     * @param scrollViewId The resource ID of the ScrollView/NestedScrollView.
     * @param folderPath The directory/file prefix for saved screenshots (e.g.,
     *   "settings/overview").
     * @param stepRatio The percentage of visible height to scroll per step (default 0.8 = 80%).
     * @return The number of screenshots taken.
     */
    fun ActivityScenario<*>.scrollAndScreenshotScrollView(
        @IdRes scrollViewId: Int,
        screenshotNameFunction: (Int) -> String,
        stepRatio: Float = 0.8f,
    ): Int {
        var totalHeight = 0
        var viewportHeight = 0

        // Measure view dimensions on the main thread
        onActivity { activity ->
            val scrollView =
                activity.findViewById<View>(scrollViewId)
                    ?: throw IllegalArgumentException("View with ID $scrollViewId not found")

            val child =
                when (scrollView) {
                    is NestedScrollView -> scrollView.getChildAt(0)
                    is android.widget.ScrollView -> scrollView.getChildAt(0)
                    else ->
                        throw IllegalArgumentException(
                            "View with ID $scrollViewId must be a NestedScrollView or ScrollView"
                        )
                }

            totalHeight = child?.height ?: 0
            viewportHeight = scrollView.height
        }

        // Handle empty or zero-height views
        if (viewportHeight <= 0 || totalHeight <= viewportHeight) {
            onView(isRoot()).captureRoboImage(screenshotNameFunction(0))
            return 1
        }

        val stepPixels = (viewportHeight * stepRatio).toInt().coerceAtLeast(1)
        val maxScrollY = totalHeight - viewportHeight

        var currentY = 0
        var stepIndex = 0

        while (currentY < maxScrollY) {
            val scrollY = currentY
            onActivity { activity ->
                activity.findViewById<View>(scrollViewId)?.scrollTo(0, scrollY)
            }

            onView(isRoot()).captureRoboImage(screenshotNameFunction(stepIndex))

            currentY += stepPixels
            stepIndex++
        }

        // Capture the final bottom state if not reached exactly
        if ((currentY - stepPixels) < maxScrollY) {
            onActivity { activity ->
                activity.findViewById<View>(scrollViewId)?.scrollTo(0, maxScrollY)
            }
            onView(isRoot()).captureRoboImage(screenshotNameFunction(stepIndex))
        }
        return stepIndex + 1
    }

    private fun ActivityScenario<*>.scrollAndScreenshotRecyclerView(
        @IdRes recyclerViewId: Int = R.id.MainListView,
        screenshotNameFunction: (Int) -> String,
        step: Int = 4,
    ): Int {
        var totalItems = 0
        var screenshotCounter = 0

        onActivity { activity ->
            val recyclerView = activity.findViewById<RecyclerView>(recyclerViewId)
            totalItems = recyclerView.adapter?.itemCount ?: 0
        }

        // Process positions
        val positionsToCapture = (0 until totalItems step step).toMutableList()
        val lastIndex = totalItems - 1
        if (lastIndex > 0 && lastIndex % step != 0) {
            positionsToCapture.add(lastIndex)
        }

        for (position in positionsToCapture) {
            onActivity { activity ->
                val recyclerView = activity.findViewById<RecyclerView>(recyclerViewId)
                (recyclerView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(
                    position,
                    0,
                )
            }
            ShadowLooper.idleMainLooper()
            onView(isRoot()).captureRoboImage(screenshotNameFunction(screenshotCounter++))
        }

        return screenshotCounter
    }
}
