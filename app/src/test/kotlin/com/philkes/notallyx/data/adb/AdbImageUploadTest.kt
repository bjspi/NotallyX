package com.philkes.notallyx.data.adb

import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.philkes.notallyx.data.model.BaseNote
import com.philkes.notallyx.data.model.Folder
import com.philkes.notallyx.data.model.NoteViewMode
import com.philkes.notallyx.data.model.Type
import com.philkes.notallyx.presentation.view.note.InlineImages
import com.philkes.notallyx.presentation.viewmodel.preference.BiometricLock
import com.philkes.notallyx.test.app
import com.philkes.notallyx.test.database
import com.philkes.notallyx.test.preferences
import com.philkes.notallyx.utils.getCurrentImagesDirectory
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowBinder

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AdbImageUploadTest {
    private val provider =
        Robolectric.buildContentProvider(AdbNotesProvider::class.java)
            .create("${app.packageName}.adb")
            .get()

    @Test
    fun uploadedImagesGoInsideTheTextOrAboveTheTitleButNeverBoth() =
        runBlocking(Dispatchers.IO) {
            val dao = database.getBaseNoteDao()
            val id = dao.insert(note("# Title\nBody"))

            provider.importImage(app, id, upload(), "photo.png", inlineWidth = 50)
            provider.importImage(app, id, upload(), "header.png", inlineWidth = null)

            val note = checkNotNull(dao.get(id))
            val (inline, attached) = note.images.partition { InlineImages.isInline(it.localName) }
            assertEquals(listOf("photo.png"), inline.map { it.originalName })
            assertEquals(listOf("header.png"), attached.map { it.originalName })
            assertEquals(attached, InlineImages.attachedOnly(note.images))
            assertEquals("image/png", inline.single().mimeType)
            // Only the inline image gets a marker, on a line of its own at the end
            assertEquals(
                "# Title\nBody\n${InlineImages.marker(inline.single().localName, 50)}",
                note.body,
            )
            assertTrue(File(app.getCurrentImagesDirectory(), inline.single().localName).isFile)
        }

    @Test
    fun rejectsUploadsThatAreNoImage() =
        runBlocking(Dispatchers.IO) {
            val dao = database.getBaseNoteDao()
            val id = dao.insert(note("Body"))
            val temp =
                File(app.getCurrentImagesDirectory(), "Temp-adb-test").apply {
                    writeText("no image")
                }

            provider.importImage(app, id, temp, "notes.txt", inlineWidth = 100)

            val note = checkNotNull(dao.get(id))
            assertTrue(note.images.isEmpty())
            assertEquals("Body", note.body)
            assertFalse(temp.exists())
        }

    @Test
    fun uploadThroughTheProviderIsImportedByTheNextQuery() =
        runBlocking(Dispatchers.IO) {
            preferences.adbAccess.save(true)
            preferences.biometricLock.save(BiometricLock.DISABLED)
            ShadowBinder.setCallingUid(2000)
            val dao = database.getBaseNoteDao()
            val id = dao.insert(note("Body"))
            val noteUri = Uri.parse("content://${app.packageName}.adb/notes/$id")
            val uploadUri = Uri.parse("$noteUri/attachments/images/photo.png?inline=true&w=40")

            ParcelFileDescriptor.AutoCloseOutputStream(provider.openFile(uploadUri, "w")).use {
                it.write(upload().readBytes())
            }
            provider.query(noteUri, arrayOf("body", "images"), null, null, null).use {
                assertTrue(it.moveToFirst())
                val name = checkNotNull(dao.get(id)).images.single().localName
                assertTrue(InlineImages.isInline(name))
                assertEquals("Body\n${InlineImages.marker(name, 40)}", it.getString(0))
            }
        }

    private fun upload(): File {
        val file = File(app.getCurrentImagesDirectory(), "Temp-adb-${System.nanoTime()}")
        file.parentFile!!.mkdirs()
        file.outputStream().use {
            Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888)
                .compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        return file
    }

    private fun note(body: String) =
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
            images = emptyList(),
            files = emptyList(),
            audios = emptyList(),
            reminders = emptyList(),
            viewMode = NoteViewMode.EDIT,
            isPinnedToStatus = false,
        )
}
