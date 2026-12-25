package com.philkes.notallyx.utils

import android.app.AlarmManager
import android.content.Context
import com.philkes.notallyx.data.ShadowContextImplMedia
import com.philkes.notallyx.data.dao.duplicateNotes
import com.philkes.notallyx.data.model.BaseNote
import com.philkes.notallyx.data.model.FileAttachment
import com.philkes.notallyx.data.model.Folder
import com.philkes.notallyx.data.model.ListItem
import com.philkes.notallyx.data.model.NoteViewMode
import com.philkes.notallyx.data.model.Reminder
import com.philkes.notallyx.data.model.Type
import com.philkes.notallyx.data.model.toHtml
import com.philkes.notallyx.data.model.toTxt
import com.philkes.notallyx.presentation.view.note.InlineImages
import com.philkes.notallyx.test.app
import com.philkes.notallyx.test.database
import java.io.File
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlarmManager

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AttachmentsAndCopiesTest {

    @Test
    fun `attachment files are deleted with the last note using them`() =
        runBlocking(Dispatchers.IO) {
            val file = File(app.getCurrentImagesDirectory(), "photo.png").apply { writeText("x") }
            val dao = database.getBaseNoteDao()
            val id = dao.insert(note(images = listOf(image("photo.png"))))
            val original = checkNotNull(dao.get(id))
            val copyId = app.duplicateNotes(dao, listOf(original)).single()

            dao.delete(id)
            app.deleteAttachments(listOf(original))
            assertTrue(file.exists())

            dao.delete(copyId)
            app.deleteAttachments(listOf(original))
            assertFalse(file.exists())
        }

    @Test
    fun `an image whose marker was moved to another note is kept`() =
        runBlocking(Dispatchers.IO) {
            val names = listOf("inline-text.png", "inline-item.png", "inline-unused.png")
            val files = names.map { File(app.getCurrentImagesDirectory(), it) }
            files.forEach { it.writeText("x") }
            val dao = database.getBaseNoteDao()
            val deleted = note(images = names.map(::image))
            dao.insert(note(InlineImages.marker("inline-text.png", 50)))
            val item =
                ListItem(InlineImages.marker("inline-item.png"), false, false, 0, mutableListOf())
            dao.insert(note(body = "").copy(type = Type.LIST, items = listOf(item)))

            app.deleteAttachments(listOf(deleted))

            assertEquals(listOf(true, true, false), files.map { it.exists() })
        }

    @Test
    fun `attachment names cannot leave their folder`() {
        val other = File(app.getCurrentImagesDirectory(), "../other.txt").apply { writeText("x") }

        listOf("../other.txt", "..\\other.txt", "..", ".", "").forEach {
            assertNull(it, app.resolveAttachmentFile(SUBFOLDER_IMAGES, it))
        }
        app.deleteAttachments(listOf(note(images = listOf(image("../other.txt")))))

        assertTrue(other.exists())
    }

    @Test
    @Config(sdk = [34], shadows = [ShadowContextImplMedia::class])
    fun `attachments are found in the other storage location`() {
        val file = File(app.getAlternateImagesDirectory(), "public.png").apply { writeText("x") }

        assertEquals(file, app.resolveAttachmentFile(SUBFOLDER_IMAGES, "public.png"))
    }

    @Test
    fun `reminders of copies are scheduled unless archived`() =
        runBlocking(Dispatchers.IO) {
            ShadowAlarmManager.setCanScheduleExactAlarms(true)
            val alarms = shadowOf(app.getSystemService(Context.ALARM_SERVICE) as AlarmManager)
            val dao = database.getBaseNoteDao()
            val before = alarms.scheduledAlarms.size
            val reminder = Reminder(0, Date(System.currentTimeMillis() + 3_600_000), null)
            val note = note().copy(reminders = listOf(reminder), isPinnedToStatus = true)

            val id = app.duplicateNotes(dao, listOf(note)).single()
            app.duplicateNotes(dao, listOf(note.copy(folder = Folder.ARCHIVED)))

            assertEquals(before + 1, alarms.scheduledAlarms.size)
            assertFalse(checkNotNull(dao.get(id)).isPinnedToStatus)
        }

    @Test
    fun `text exports hide image markers and survive missing images`() {
        val note =
            note("Before\n${InlineImages.marker("inline-gone.png")}\nAfter")
                .copy(images = listOf(image("inline-gone.png")))

        assertEquals("Before\nAfter", note.toTxt(includeTitle = false, includeCreationDate = false))
        val html = note.toHtml(false, app.getCurrentImagesDirectory())
        assertFalse(html.contains("img:"))
        assertTrue(html.contains("After"))
    }

    private fun image(name: String) = FileAttachment(name, name, "image/png")

    private fun note(body: String = "Body", images: List<FileAttachment> = emptyList()) =
        BaseNote(
            id = 0,
            type = Type.NOTE,
            folder = Folder.NOTES,
            color = BaseNote.COLOR_DEFAULT,
            title = "Note",
            pinned = false,
            timestamp = 10,
            modifiedTimestamp = 10,
            labels = emptyList(),
            body = body,
            spans = emptyList(),
            items = emptyList(),
            images = images,
            files = emptyList(),
            audios = emptyList(),
            reminders = emptyList(),
            viewMode = NoteViewMode.EDIT,
            isPinnedToStatus = false,
        )
}
