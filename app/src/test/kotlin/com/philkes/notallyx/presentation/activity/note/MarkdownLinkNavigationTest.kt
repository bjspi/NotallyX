package com.philkes.notallyx.presentation.activity.note

import android.app.Activity.RESULT_OK
import android.app.Application
import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.philkes.notallyx.R
import com.philkes.notallyx.data.ShadowContextImplMedia
import com.philkes.notallyx.data.imports.google.GoogleKeepImporterTest.Companion.createBaseNote
import com.philkes.notallyx.data.model.NoteFormat
import com.philkes.notallyx.data.model.Type
import com.philkes.notallyx.presentation.activity.note.EditActivity.Companion.EXTRA_SELECTED_BASE_NOTE
import com.philkes.notallyx.presentation.view.note.action.ActionBottomSheet
import com.philkes.notallyx.presentation.view.note.action.AddNoteBottomSheet
import com.philkes.notallyx.presentation.widget.WidgetProvider
import com.philkes.notallyx.test.FakeAndroidKeyStore
import com.philkes.notallyx.test.context
import com.philkes.notallyx.test.database
import com.philkes.notallyx.test.preferences
import com.philkes.notallyx.test.waitUntil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowDialog
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowToast

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    shadows = [ShadowContextImplMedia::class],
    qualifiers = RobolectricDeviceQualifiers.Pixel5,
)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class MarkdownLinkNavigationTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun beforeClass() {
            FakeAndroidKeyStore.setup
        }

        private val FILLER = List(80) { "Zeile $it" }.joinToString("\n\n")
        private val CHAPTERS =
            "Siehe [unten](#gepäck) oder [nirgends](#weg).\n\n# Anreise\n$FILLER\n\n# Gepäck\nPass\n\n$FILLER"
    }

    @Test
    fun `tapping a link to another note opens it`() {
        val list = insert("", type = Type.LIST)
        val source = insert("[Packliste](note://$list/NOTE) und [weg](note://999999/NOTE)")
        launch(source) { scenario ->
            scenario.onActivity { tap(it.binding.MarkdownPreview, "Packliste") }
            var opened: Intent? = null
            waitFor(scenario) {
                opened = opened ?: shadowOf(it).nextStartedActivity
                opened != null
            }
            // The type comes from the note itself
            assertEquals(EditListActivity::class.java.name, opened?.component?.className)
            assertEquals(list, opened?.getLongExtra(EXTRA_SELECTED_BASE_NOTE, 0))

            scenario.onActivity { tap(it.binding.MarkdownPreview, "weg") }
            waitFor(scenario) {
                ShadowToast.getTextOfLatestToast() == it.getString(R.string.cant_find_note)
            }
            scenario.onActivity {
                assertEquals(null, shadowOf(it).nextStartedActivity)
                assertTrue(it.binding.MarkdownPreview.isVisible)
            }
        }
    }

    @Test
    fun `tapping a link to a chapter unfolds it and scrolls there`() {
        val id = insert(CHAPTERS)
        preferences.setChapterOptions(id, folding = true, floating = false)
        launch(id) { scenario ->
            scenario.onActivity { it.binding.CollapseChapters.performClick() }
            waitFor(scenario) { "Pass" !in it.binding.MarkdownPreview.text }
            scenario.onActivity { tap(it.binding.MarkdownPreview, "nirgends") }
            waitFor(scenario) {
                ShadowToast.getTextOfLatestToast() == it.getString(R.string.cant_find_chapter)
            }
            scenario.onActivity {
                assertEquals(0, it.binding.ScrollView.scrollY)
                tap(it.binding.MarkdownPreview, "unten")
            }
            waitFor(scenario) { isAtTop(it, "Gepäck") }
            scenario.onActivity {
                val text = it.binding.MarkdownPreview.text
                assertTrue("Pass" in text)
                // The other chapter stays folded
                assertEquals(text.indexOf("Zeile 1\n"), text.lastIndexOf("Zeile 1\n"))
                assertTrue(it.binding.MarkdownPreview.isVisible)
            }
        }
    }

    @Test
    fun `a chapter link tapped in the widget opens the note at the chapter`() {
        val id = insert(CHAPTERS)
        val tap =
            WidgetProvider.getWidgetOpenNoteIntent(Type.NOTE, id, 0)
                .putExtra(WidgetProvider.EXTRA_CHAPTER_LINK, "#gepäck")
        WidgetProvider().onReceive(context, tap)
        val intent = shadowOf(context as Application).nextStartedActivity
        launch(id, intent) { scenario -> waitFor(scenario) { isAtTop(it, "Gepäck") } }
    }

    @Test
    fun `links are added as Markdown and work at once`() {
        val target = insert("Ziel")
        val id = insert("Start\n\n# Mein Kapitel\nText")
        launch(id) { scenario ->
            scenario.onActivity { it.insertMarkdownLink("Ziel [neu]", "note://$target/NOTE") }
            waitFor(scenario) { "Ziel [neu]" in it.binding.MarkdownPreview.text }
            scenario.onActivity {
                assertEquals(
                    "Start\n\n# Mein Kapitel\nText\n\n[Ziel \\[neu\\]](note://$target/NOTE)",
                    it.notallyModel.body.toString(),
                )
            }
            chooseInAddMenu(scenario, R.string.link_chapter)
            waitFor(scenario) { ShadowDialog.getLatestDialog() is AlertDialog }
            scenario.onActivity {
                val choices = (ShadowDialog.getLatestDialog() as AlertDialog).listView
                assertEquals(1, choices.count)
                choices.performItemClick(null, 0, 0)
            }
            waitFor(scenario) {
                it.notallyModel.body.endsWith("(note://$target/NOTE) [Mein Kapitel](#mein-kapitel)")
            }
        }
    }

    @Test
    fun `the picked note is linked in Markdown and in text notes`() {
        val target = insert("Ziel")
        for (format in NoteFormat.entries) {
            val id = insert("Start", format)
            launch(id) { scenario ->
                val labels = chooseInAddMenu(scenario, R.string.link_note)
                assertEquals(
                    format == NoteFormat.MARKDOWN,
                    context.getString(R.string.link_chapter) in labels,
                )
                scenario.onActivity {
                    val request = shadowOf(it).nextStartedActivityForResult
                    val picked =
                        Intent()
                            .putExtra(PickNoteActivity.EXTRA_PICKED_NOTE_ID, target)
                            .putExtra(PickNoteActivity.EXTRA_PICKED_NOTE_TITLE, "Ziel")
                            .putExtra(PickNoteActivity.EXTRA_PICKED_NOTE_TYPE, "NOTE")
                    shadowOf(it).receiveResult(request.intent, RESULT_OK, picked)
                }
                val expected =
                    if (format == NoteFormat.MARKDOWN) "Start\n\n[Ziel](note://$target/NOTE)"
                    else "StartZiel"
                waitFor(scenario) { it.notallyModel.body.toString() == expected }
                scenario.onActivity {
                    val links = it.notallyModel.getBaseNote().spans.filter { span -> span.link }
                    assertEquals(format == NoteFormat.TEXT, links.isNotEmpty())
                }
            }
        }
    }

    /** @return all entries of the menu */
    private fun chooseInAddMenu(
        scenario: ActivityScenario<EditNoteActivity>,
        labelResId: Int,
    ): List<String> {
        fun ActionBottomSheet.entries() = layout.children.filterIsInstance<TextView>().toList()
        fun EditNoteActivity.menu() =
            supportFragmentManager.findFragmentByTag(AddNoteBottomSheet.TAG) as? ActionBottomSheet
        scenario.onActivity { it.binding.BottomAppBarLeft.getChildAt(0).performClick() }
        waitFor(scenario) { it.menu()?.view != null }
        val labels = mutableListOf<String>()
        scenario.onActivity { activity ->
            val entries = checkNotNull(activity.menu()).entries()
            entries.mapTo(labels) { it.text.toString() }
            entries.single { it.text == activity.getString(labelResId) }.performClick()
        }
        waitFor(scenario) { it.menu() == null }
        return labels
    }

    private fun isAtTop(activity: EditNoteActivity, heading: String): Boolean {
        val preview = activity.binding.MarkdownPreview
        val offset = preview.text.lastIndexOf("$heading\n")
        val layout = preview.layout ?: return false
        if (offset < 0 || layout.text.length != preview.text.length) return false
        val top = preview.top + layout.getLineTop(layout.getLineForOffset(offset))
        val scrollY = activity.binding.ScrollView.scrollY
        return top > 0 && scrollY in top..top + preview.totalPaddingTop
    }

    private fun tap(view: TextView, text: String) {
        val layout = view.layout
        val offset = view.text.indexOf(text) + 1
        val line = layout.getLineForOffset(offset)
        val x = view.totalPaddingLeft + layout.getPrimaryHorizontal(offset)
        val y = view.totalPaddingTop + layout.getLineBaseline(line) - 4f
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val time = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(time, time, action, x, y, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    private fun insert(
        body: String,
        format: NoteFormat = NoteFormat.MARKDOWN,
        type: Type = Type.NOTE,
    ) =
        runBlocking(Dispatchers.IO) {
            database
                .getBaseNoteDao()
                .insert(
                    createBaseNote(title = "Reise", body = body, timestamp = 0)
                        .copy(format = format, type = type)
                )
        }

    private fun intent(id: Long) =
        Intent(context, EditNoteActivity::class.java).putExtra(EXTRA_SELECTED_BASE_NOTE, id)

    private fun launch(
        id: Long,
        intent: Intent = intent(id),
        test: (ActivityScenario<EditNoteActivity>) -> Unit,
    ) =
        ActivityScenario.launch<EditNoteActivity>(intent).use { scenario ->
            waitFor(scenario) {
                it.binding.MarkdownPreview.text.isNotEmpty() ||
                    it.binding.EnterBody.text?.toString() == "Start"
            }
            test(scenario)
        }

    private fun waitFor(
        scenario: ActivityScenario<EditNoteActivity>,
        condition: (EditNoteActivity) -> Boolean,
    ) = waitUntil {
        ShadowLooper.idleMainLooper()
        var met = false
        scenario.onActivity { met = condition(it) }
        met
    }
}
