package com.philkes.notallyx.presentation.activity.note

import android.app.Application
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Rect
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.philkes.notallyx.R
import com.philkes.notallyx.data.ShadowContextImplMedia
import com.philkes.notallyx.data.imports.google.GoogleKeepImporterTest.Companion.createBaseNote
import com.philkes.notallyx.data.model.BaseNote
import com.philkes.notallyx.data.model.FileAttachment
import com.philkes.notallyx.data.model.Folder
import com.philkes.notallyx.data.model.NoteFormat
import com.philkes.notallyx.data.model.Type
import com.philkes.notallyx.databinding.ActivityEditBinding
import com.philkes.notallyx.presentation.activity.note.EditActivity.Companion.EXTRA_SELECTED_BASE_NOTE
import com.philkes.notallyx.presentation.hideKeyboard
import com.philkes.notallyx.presentation.view.note.InlineImages
import com.philkes.notallyx.presentation.viewmodel.edit.NoteModel
import com.philkes.notallyx.presentation.viewmodel.preference.EditAction
import com.philkes.notallyx.presentation.widget.WidgetProvider
import com.philkes.notallyx.test.FakeAndroidKeyStore
import com.philkes.notallyx.test.app
import com.philkes.notallyx.test.context
import com.philkes.notallyx.test.createListItem
import com.philkes.notallyx.test.database
import com.philkes.notallyx.test.waitUntil
import com.philkes.notallyx.utils.getCurrentImagesDirectory
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowLooper

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35], shadows = [ShadowContextImplMedia::class])
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class EditActivitiesTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun beforeClass() {
            FakeAndroidKeyStore.setup
        }
    }

    @Test
    fun `pasting lines into a list item keeps the text behind the cursor`() {
        val id = insert(list("Start end"))
        launch<EditListActivity>(id).use { scenario ->
            waitFor(scenario) { it.itemField() != null }
            scenario.onActivity { it.itemField()!!.text.insert(6, "one\ntwo ") }
            ShadowLooper.idleMainLooper()
            scenario.onActivity { activity ->
                activity.updateModel()
                assertEquals(
                    listOf("Start one", "two end"),
                    activity.notallyModel.items.map { it.body },
                )
            }
        }
    }

    @Test
    fun `converting a list to a text note leaves no hidden items`() {
        val id = insert(list("Milk"))
        launch<EditListActivity>(id).use { scenario ->
            waitFor(scenario) { it.itemField() != null }
            scenario.onActivity {
                NoteActionHandler(it, it.notallyModel).handleAction(EditAction.CONVERT)
            }
            waitUntil {
                ShadowLooper.idleMainLooper()
                scenario.state == Lifecycle.State.DESTROYED || note(id)?.type == Type.NOTE
            }
            scenario.onActivity { it.finish() }
            repeat(10) {
                ShadowLooper.idleMainLooper()
                Thread.sleep(50)
            }
        }
        val saved = checkNotNull(note(id))
        assertEquals(Type.NOTE, saved.type)
        assertEquals("Milk", saved.body)
        assertEquals(emptyList<String>(), saved.items.map { it.body })
    }

    @Test
    fun `an old note deleted in the editor stays in the bin for the full time`() {
        val id = insert(list("Milk").copy(modifiedTimestamp = 1_000))
        val before = System.currentTimeMillis()
        launch<EditListActivity>(id).use { scenario ->
            waitFor(scenario) { it.itemField() != null }
            scenario.onActivity {
                NoteActionHandler(it, it.notallyModel).handleAction(EditAction.DELETE)
            }
            waitUntil {
                ShadowLooper.idleMainLooper()
                note(id)?.folder == Folder.DELETED
            }
        }
        assertTrue(note(id)!!.modifiedTimestamp >= before)
    }

    @Test
    fun `an image moved here from another note is attached on saving`() {
        val name = "inline-moved.png"
        File(app.getCurrentImagesDirectory(), name).writeText("x")
        val id = insert(createBaseNote(title = "Text", body = "Body"))
        launch<EditNoteActivity>(id).use { scenario ->
            waitFor(scenario) { it.notallyModel.body.isNotEmpty() }
            scenario.onActivity { it.notallyModel.body.append("\n${InlineImages.marker(name)}") }
            scenario.onActivity { activity ->
                activity.lifecycleScope.launch { activity.notallyModel.saveNote(false) }
            }
            waitUntil {
                ShadowLooper.idleMainLooper()
                note(id)?.images.orEmpty().isNotEmpty()
            }
            assertTrue(name in NoteModel.getOpenImageNames())
        }
        assertEquals(listOf(FileAttachment(name, name, "image/png")), note(id)!!.images)
    }

    @Test
    fun `search keeps its buttons after returning to the app`() {
        val id = insert(createBaseNote(title = "Title", body = "aab ab"))
        launch<EditNoteActivity>(id).use { scenario ->
            waitFor(scenario) { it.binding.EnterBody.text.toString() == "aab ab" }
            scenario.onActivity { it.startSearch() }
            scenario.moveToState(Lifecycle.State.CREATED)
            scenario.moveToState(Lifecycle.State.RESUMED)
            ShadowLooper.idleMainLooper()
            scenario.onActivity { activity ->
                val menu = activity.binding.Toolbar.menu
                assertEquals(
                    listOf(R.string.previous, R.string.next).map { activity.getString(it) },
                    (0 until menu.size()).map { menu.getItem(it).title.toString() },
                )
            }
        }
    }

    @Test
    fun `one button switches Markdown between reading, editing and source`() {
        val id =
            insert(
                createBaseNote(title = "T", body = "# A\n**b**").copy(format = NoteFormat.MARKDOWN)
            )
        launch<EditNoteActivity>(id).use { scenario ->
            waitFor(scenario) { it.binding.MarkdownPreview.text.isNotEmpty() }
            assertToggle(scenario, R.string.edit)
            scenario.onActivity { assertFalse(it.binding.EnterBody.isVisible) }

            assertToggle(scenario, R.string.markdown_source) { it.binding.EnterBody.isVisible }
            assertToggle(scenario, R.string.read_only) { !it.binding.EnterBody.isVisible }
            assertToggle(scenario, R.string.edit) { it.binding.MarkdownPreview.isVisible }
            scenario.onActivity { assertEquals("# A\n**b**", it.notallyModel.body.toString()) }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the current chapter stays on top while scrolling and leads back to its heading`() {
        val text = List(60) { "Line" }.joinToString("\n")
        val body = "# One\n$text\n## **Two**\n$text\n# Three\n$text"
        val id = insert(createBaseNote(title = "T", body = body).copy(format = NoteFormat.MARKDOWN))
        launch<EditNoteActivity>(id).use { scenario ->
            waitFor(scenario) { it.binding.MarkdownPreview.text.contains("Three") }
            assertStickyChapter(scenario) { it.MarkdownPreview }
            // The same in the editor
            assertToggle(scenario, R.string.markdown_source) { it.binding.EnterBody.isVisible }
            // Switching holds the text in place for a moment
            ShadowLooper.idleMainLooper(2, TimeUnit.SECONDS)
            assertStickyChapter(scenario) { it.EnterBody }
        }
    }

    private fun assertStickyChapter(
        scenario: ActivityScenario<EditNoteActivity>,
        body: (ActivityEditBinding) -> TextView,
    ) {
        fun scrollTo(y: (ActivityEditBinding) -> Int) {
            scenario.onActivity { it.binding.apply { ScrollView.scrollTo(0, y(this)) } }
            ShadowLooper.idleMainLooper()
        }
        fun ActivityEditBinding.headingY(title: String): Int {
            val view = body(this)
            val line = view.layout.getLineForOffset(view.text.indexOf(title))
            return view.top + view.totalPaddingTop + view.layout.getLineTop(line)
        }
        scrollTo { 0 }
        scenario.onActivity { assertFalse(it.binding.StickyChapter.isVisible) }

        scrollTo { it.headingY("Three") - 300 }
        scenario.onActivity {
            assertTrue(it.binding.StickyChapter.isVisible)
            assertEquals("1.1) Two", it.binding.StickyChapterTitle.text.toString())
            assertEquals(0f, it.binding.StickyChapter.translationY)
        }

        // The next heading pushes it out
        scrollTo { it.headingY("Three") - 10 }
        scenario.onActivity {
            assertEquals(
                10f - it.binding.StickyChapter.height,
                it.binding.StickyChapter.translationY,
            )
            it.binding.StickyChapter.performClick()
        }
        waitFor(scenario) {
            // Robolectric draws no frames, which would move the animated scroll on
            it.binding.ScrollView.computeScroll()
            it.binding.run { ScrollView.scrollY == headingY("Two") }
        }
        ShadowLooper.idleMainLooper()
        // At its heading there is nothing to repeat
        scenario.onActivity { assertFalse(it.binding.StickyChapter.isVisible) }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a note opens scrolled like the widget it was tapped in`() {
        val rendered = "Chapter\n" + (1..120).joinToString("\n") { "Line $it" }
        val id = insert(createBaseNote(body = "# $rendered").copy(format = NoteFormat.MARKDOWN))
        // Where the tapped row was on screen, and the lines the widget showed above it. In the last
        // widget these are more than fit above the row in the larger text of the app.
        for ((tappedY, linesAbove) in listOf(0 to 0, 120 to 4, 200 to 8, 5000 to null)) {
            val tap =
                WidgetProvider.getWidgetOpenNoteIntent(Type.NOTE, id, rendered.indexOf("Line 80"))
            tap.sourceBounds = Rect(0, tappedY, 320, tappedY + 20)
            WidgetProvider().onReceive(context, tap)
            val intent = shadowOf(context as Application).nextStartedActivity
            ActivityScenario.launch<EditNoteActivity>(intent).use { scenario ->
                waitFor(scenario) { it.binding.ScrollView.scrollY > 0 }
                scenario.onActivity { activity ->
                    val preview = activity.binding.MarkdownPreview
                    val scroll = activity.binding.ScrollView
                    fun y(line: Int): Int {
                        val offset = preview.text.indexOf("Line $line")
                        val top = preview.layout.getLineTop(preview.layout.getLineForOffset(offset))
                        return preview.top + preview.totalPaddingTop + top - scroll.scrollY
                    }
                    val location = IntArray(2).also { scroll.getLocationOnScreen(it) }
                    val top = location[1]
                    activity.binding.BottomAppBarLayout.getLocationOnScreen(location)
                    val bottom = location[1] - top - preview.lineHeight
                    assertTrue("Tapped row at ${y(80)}", y(80) in 0..bottom)
                    if (linesAbove == null) {
                        assertTrue(y(80) > bottom - 3 * preview.lineHeight)
                    } else {
                        // Right below the chapter, not covered by it
                        assertTrue(activity.binding.StickyChapter.isVisible)
                        val covered = activity.binding.StickyChapter.height
                        val first = y(80 - linesAbove)
                        assertTrue("Top at $first", first in covered..covered + 48)
                    }
                }
            }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `a note tapped in a widget that is not scrolled opens at its start`() {
        val body = (1..120).joinToString("\n") { "Line $it" }
        val id = insert(createBaseNote(body = body).copy(format = NoteFormat.MARKDOWN))
        val tap = WidgetProvider.getWidgetOpenNoteIntent(Type.NOTE, id, body.indexOf("Line 3"))
        tap.sourceBounds = Rect(0, 100, 320, 120)
        WidgetProvider().onReceive(context, tap)
        val intent = shadowOf(context as Application).nextStartedActivity
        ActivityScenario.launch<EditNoteActivity>(intent).use { scenario ->
            waitFor(scenario) { it.binding.MarkdownPreview.text.isNotEmpty() }
            ShadowLooper.idleMainLooper()
            scenario.onActivity { assertEquals(0, it.binding.ScrollView.scrollY) }
        }
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the paragraph tapped in a widget is colored for a moment`() {
        val long = "Long " + "word ".repeat(60)
        val body = "First\n$long\nLast"
        for (format in NoteFormat.entries) {
            val id = insert(createBaseNote(body = body).copy(format = format))
            val tap = WidgetProvider.getWidgetOpenNoteIntent(Type.NOTE, id, body.indexOf(long))
            WidgetProvider().onReceive(context, tap)
            val intent = shadowOf(context as Application).nextStartedActivity
            ActivityScenario.launch<EditNoteActivity>(intent).use { scenario ->
                waitFor(scenario) { it.binding.ContentLayout.background != null }
                scenario.onActivity { activity ->
                    val content = activity.binding.ContentLayout
                    val view =
                        activity.binding.run {
                            if (format == NoteFormat.MARKDOWN) MarkdownPreview else EnterBody
                        }
                    val bitmap = createBitmap(content.width, content.height)
                    content.background.draw(Canvas(bitmap))
                    val colored =
                        (0 until view.lineCount).map { line ->
                            val y =
                                (view.layout.getLineTop(line) + view.layout.getLineBottom(line)) / 2
                            bitmap[content.width / 2, view.top + view.totalPaddingTop + y] != 0
                        }
                    assertTrue(view.lineCount > 4)
                    assertEquals(List(view.lineCount) { it in 1..view.lineCount - 2 }, colored)
                }
                ShadowLooper.idleMainLooper(3, TimeUnit.SECONDS)
                scenario.onActivity { assertNull(it.binding.ContentLayout.background) }
            }
        }
    }

    @Test
    fun `text notes switch only between reading and editing`() {
        val id = insert(createBaseNote(title = "T", body = "text"))
        launch<EditNoteActivity>(id).use { scenario ->
            waitFor(scenario) { it.binding.EnterBody.text.toString() == "text" }
            assertToggle(scenario, R.string.edit)
            assertToggle(scenario, R.string.read_only) { true }
            assertToggle(scenario, R.string.edit) { true }
        }
    }

    /** Taps the toggle if [shown] is given, then expects it to show the mode [current]. */
    private fun assertToggle(
        scenario: ActivityScenario<EditNoteActivity>,
        current: Int,
        shown: ((EditNoteActivity) -> Boolean)? = null,
    ) {
        if (shown != null) {
            scenario.onActivity {
                // Only a tap into the text may open the keyboard again
                it.hideKeyboard(it.binding.EnterBody)
                it.binding.BottomAppBarRight.getChildAt(0).performClick()
            }
            waitFor(scenario, shown)
        }
        ShadowLooper.idleMainLooper()
        scenario.onActivity {
            if (shown != null) assertFalse(it.keyboard().isSoftInputVisible)
            val buttons = it.binding.BottomAppBarRight
            // The toggle and the menu, no second mode button
            assertEquals(2, buttons.childCount)
            assertEquals(it.getString(current), buttons.getChildAt(0).contentDescription)
        }
    }

    private fun EditActivity.keyboard() = shadowOf(getSystemService(InputMethodManager::class.java))

    private fun EditListActivity.itemField(): EditText? =
        binding.MainListView.findViewHolderForAdapterPosition(0)
            ?.itemView
            ?.findViewById(R.id.EditText)

    private fun list(vararg items: String) =
        createBaseNote(title = "List", type = Type.LIST)
            .copy(items = items.mapIndexed { i, body -> createListItem(body, order = i, id = i) })

    private fun insert(note: BaseNote): Long =
        runBlocking(Dispatchers.IO) { database.getBaseNoteDao().insert(note) }

    private fun note(id: Long): BaseNote? =
        runBlocking(Dispatchers.IO) { database.getBaseNoteDao().get(id) }

    private inline fun <reified T : EditActivity> launch(id: Long): ActivityScenario<T> =
        ActivityScenario.launch(
            Intent(context, T::class.java).putExtra(EXTRA_SELECTED_BASE_NOTE, id)
        )

    private fun <T : EditActivity> waitFor(
        scenario: ActivityScenario<T>,
        condition: (T) -> Boolean,
    ) = waitUntil {
        ShadowLooper.idleMainLooper()
        var met = false
        scenario.onActivity { met = condition(it) }
        met
    }
}
