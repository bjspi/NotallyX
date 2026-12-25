package com.philkes.notallyx.presentation.activity.note

import android.content.Intent
import android.graphics.Typeface
import android.os.SystemClock
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.MotionEvent
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.graphics.ColorUtils
import androidx.core.view.isVisible
import androidx.preference.PreferenceManager
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.RobolectricDeviceQualifiers
import com.github.takahirom.roborazzi.captureRoboImage
import com.philkes.notallyx.data.ShadowContextImplMedia
import com.philkes.notallyx.data.imports.google.GoogleKeepImporterTest.Companion.createBaseNote
import com.philkes.notallyx.data.model.NoteFormat
import com.philkes.notallyx.presentation.activity.note.EditActivity.Companion.EXTRA_SELECTED_BASE_NOTE
import com.philkes.notallyx.presentation.dp
import com.philkes.notallyx.presentation.view.note.NoteStyle
import com.philkes.notallyx.test.FakeAndroidKeyStore
import com.philkes.notallyx.test.context
import com.philkes.notallyx.test.database
import com.philkes.notallyx.test.preferences
import com.philkes.notallyx.test.waitUntil
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowLooper

@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    shadows = [ShadowContextImplMedia::class],
    qualifiers = RobolectricDeviceQualifiers.Pixel5,
)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class NoteStyleTest {

    companion object {
        @JvmStatic
        @BeforeClass
        fun beforeClass() {
            FakeAndroidKeyStore.setup
        }

        private val BODY =
            """
            Der Zug geht um **8:14 Uhr** ab Gleis 7. Plätze sind *reserviert*, der Wagen steht ganz vorne am Bahnsteig.

            # Anreise mit dem Nachtzug über die Alpen bis ans Meer
            Vom Bahnhof sind es zehn Minuten zu Fuß bis zum Hotel am Fluss.

            ## Gepäck
            - Reisepass und Tickets
            - Ladegerät **unbedingt** mit `USB-C` und ein langes Kabel für den Tisch am Fenster
              - Adapter
            - [ ] Regenjacke
            - [x] Buch

            1. Einchecken
            2. Zimmer mit **Blick aufs Wasser** nehmen

            > Wer langsam reist, sieht mehr.
            > Und kommt trotzdem an.

            ---

            ### Skript
            ```
            adb devices
            adb install -r app.apk
            ```
            Danach ist alles bereit, siehe [Anleitung](https://example.com).
            """
                .trimIndent()
    }

    @Test
    fun `each style shows a note while reading and editing`() {
        for (night in listOf(false, true)) {
            RuntimeEnvironment.setQualifiers(if (night) "+night" else "+notnight")
            for (style in NoteStyle.entries) {
                val id = insert(BODY)
                preferences.setNoteStyle(id, style)
                launch(id).use { scenario ->
                    waitFor(scenario) { it.binding.MarkdownPreview.text.isNotEmpty() }
                    scenario.onActivity { activity ->
                        val preview = activity.binding.MarkdownPreview
                        assertEquals(style.lineSpacing, preview.lineSpacingMultiplier)
                        assertEquals(style.margin.dp, activity.binding.EnterTitle.paddingStart)
                        assertEquals(style == NoteStyle.BOOK, preview.typeface == Typeface.SERIF)
                        assertReadableHeadings(preview, activity.colorInt, style)
                        val name = if (night) "${style}_night" else "$style"
                        activity.window.decorView.captureRoboImage("NoteStyleTest/$name.png")
                        activity.notallyModel.showSource = false
                        preview.performClick()
                    }
                    waitFor(scenario) { it.binding.EnterBody.isVisible }
                    ShadowLooper.idleMainLooper()
                    scenario.onActivity { activity ->
                        assertEquals(
                            activity.binding.MarkdownPreview.textSize,
                            activity.binding.EnterBody.textSize,
                        )
                        assertEquals(BODY, activity.binding.EnterBody.text.toString())
                        assertEquals(
                            style.lineSpacing,
                            activity.binding.EnterBody.lineSpacingMultiplier,
                        )
                    }
                }
            }
        }
    }

    private fun assertReadableHeadings(preview: TextView, background: Int, style: NoteStyle) {
        val text = preview.text as Spanned
        val colors = text.getSpans(0, text.length, ForegroundColorSpan::class.java)
        val plain = setOf(NoteStyle.STANDARD, NoteStyle.COMPACT, NoteStyle.BOOK)
        assertEquals(style !in plain, colors.isNotEmpty())
        colors.forEach {
            assertTrue(ColorUtils.calculateContrast(it.foregroundColor, background) >= 4.5)
        }
    }

    @Test
    fun `tapping the arrow folds a chapter in each style`() {
        val (closed, open) = listOf("▸", "▾")
        for (style in NoteStyle.entries) {
            val id = insert(BODY)
            preferences.setNoteStyle(id, style)
            preferences.setChapterOptions(id, folding = true, floating = false)
            launch(id).use { scenario ->
                waitFor(scenario) { open in it.binding.MarkdownPreview.text }
                scenario.onActivity {
                    assertTrue("USB-C" in it.binding.MarkdownPreview.text)
                    tap(it.binding.MarkdownPreview, open)
                }
                waitFor(scenario) { closed in it.binding.MarkdownPreview.text }
                scenario.onActivity {
                    assertFalse("$style", "USB-C" in it.binding.MarkdownPreview.text)
                    tap(it.binding.MarkdownPreview, closed)
                }
                waitFor(scenario) { "USB-C" in it.binding.MarkdownPreview.text }
            }
        }
    }

    private fun tap(view: TextView, symbol: String) {
        val layout = view.layout
        val offset = view.text.indexOf(symbol)
        val line = layout.getLineForOffset(offset)
        val x = view.totalPaddingLeft + layout.getPrimaryHorizontal(offset) + 8.dp
        val y = view.totalPaddingTop + layout.getLineBaseline(line) - 4.dp.toFloat()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val time = SystemClock.uptimeMillis()
            val event = MotionEvent.obtain(time, time, action, x, y, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    @Test
    fun `a style applies to the open note only and otherwise follows the setting`() {
        val id = insert(BODY)
        val other = insert(BODY)
        launch(id).use { scenario ->
            waitFor(scenario) { it.binding.MarkdownPreview.text.isNotEmpty() }
            val rendered = mutableListOf<String>()
            scenario.onActivity { activity ->
                rendered += activity.binding.MarkdownPreview.text.toString()
                preferences.setNoteStyle(id, NoteStyle.MODERN)
                activity.setColor()
            }
            waitFor(scenario) { activity ->
                val text = activity.binding.MarkdownPreview.text as Spanned
                text.getSpans(0, text.length, ForegroundColorSpan::class.java).isNotEmpty()
            }
            // Widget rows and saved folds refer to offsets in this text
            scenario.onActivity {
                assertEquals(rendered.single(), it.binding.MarkdownPreview.text.toString())
            }
        }
        assertEquals(NoteStyle.STANDARD, preferences.getNoteStyle(other))
        try {
            preferences.noteStyle.save(NoteStyle.BOOK)
            assertEquals(NoteStyle.BOOK, preferences.getNoteStyle(other))
            assertEquals(NoteStyle.MODERN, preferences.getNoteStyle(id))
            preferences.setNoteStyle(id, NoteStyle.BOOK)
        } finally {
            preferences.noteStyle.save(NoteStyle.STANDARD)
        }
        assertEquals(NoteStyle.STANDARD, preferences.getNoteStyle(id))
        // A style of another version
        PreferenceManager.getDefaultSharedPreferences(context).edit(commit = true) {
            putString("noteStyle:$id", "REMOVED")
        }
        assertEquals(NoteStyle.STANDARD, preferences.getNoteStyle(id))
    }

    @Test
    fun `text notes keep the look of the app`() {
        val id = insert("Text", NoteFormat.TEXT)
        preferences.setNoteStyle(id, NoteStyle.BOOK)
        launch(id).use { scenario ->
            waitFor(scenario) { it.binding.EnterBody.text.toString() == "Text" }
            scenario.onActivity {
                assertEquals(1f, it.binding.EnterBody.lineSpacingMultiplier)
                assertTrue(it.binding.EnterBody.typeface != Typeface.SERIF)
            }
        }
    }

    private fun insert(body: String, format: NoteFormat = NoteFormat.MARKDOWN) =
        runBlocking(Dispatchers.IO) {
            database
                .getBaseNoteDao()
                .insert(
                    createBaseNote(title = "Wochenende am Meer", body = body, timestamp = 0)
                        .copy(format = format)
                )
        }

    private fun launch(id: Long): ActivityScenario<EditNoteActivity> =
        ActivityScenario.launch(
            Intent(context, EditNoteActivity::class.java).putExtra(EXTRA_SELECTED_BASE_NOTE, id)
        )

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
