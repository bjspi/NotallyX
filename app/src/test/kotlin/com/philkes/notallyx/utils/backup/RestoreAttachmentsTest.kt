package com.philkes.notallyx.utils.backup

import android.app.Application
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.philkes.notallyx.data.NotallyDatabase
import com.philkes.notallyx.data.ShadowContextImplMedia
import com.philkes.notallyx.data.dao.moveBaseNotes
import com.philkes.notallyx.data.imports.google.GoogleKeepImporterTest.Companion.createBaseNote
import com.philkes.notallyx.data.model.Audio
import com.philkes.notallyx.data.model.BaseNote
import com.philkes.notallyx.data.model.FileAttachment
import com.philkes.notallyx.data.model.Folder
import com.philkes.notallyx.data.model.ListItem
import com.philkes.notallyx.data.model.Type
import com.philkes.notallyx.presentation.view.note.InlineImages
import com.philkes.notallyx.test.FakeAndroidKeyStore
import com.philkes.notallyx.utils.SUBFOLDER_IMAGES
import com.philkes.notallyx.utils.getAlternateImagesDirectory
import com.philkes.notallyx.utils.getBackupDir
import com.philkes.notallyx.utils.getCurrentAudioDirectory
import com.philkes.notallyx.utils.getCurrentFilesDirectory
import com.philkes.notallyx.utils.getCurrentImagesDirectory
import com.philkes.notallyx.utils.resolveAttachmentFile
import java.io.File
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val INLINE = "inline-0b0f7a4e-50e5-4c0c-9a53-3f5a9a3c0001.jpg"
private const val STRIP = "0b0f7a4e-50e5-4c0c-9a53-3f5a9a3c0002.jpg"
private const val DOCUMENT = "0b0f7a4e-50e5-4c0c-9a53-3f5a9a3c0003.pdf"
private const val RECORDING = "0b0f7a4e-50e5-4c0c-9a53-3f5a9a3c0004.m4a"

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [35], shadows = [ShadowContextImplMedia::class])
class RestoreAttachmentsTest {

    private lateinit var app: Application
    private lateinit var database: NotallyDatabase
    private lateinit var backup: File
    private lateinit var inline: File
    private lateinit var others: List<File>

    private val dao
        get() = database.getBaseNoteDao()

    @Before
    fun setUp() =
        runBlocking<Unit> {
            FakeAndroidKeyStore.setup
            app = ApplicationProvider.getApplicationContext()
            NotallyDatabase.clearInstance()
            database =
                Room.databaseBuilder(
                        app,
                        NotallyDatabase::class.java,
                        NotallyDatabase.DATABASE_NAME,
                    )
                    .allowMainThreadQueries()
                    .build()
                    .also { NotallyDatabase.postInstance(it) }
            inline = File(app.getCurrentImagesDirectory(), INLINE)
            others =
                listOf(
                    File(app.getCurrentImagesDirectory(), STRIP),
                    File(app.getCurrentFilesDirectory(), DOCUMENT),
                    File(app.getCurrentAudioDirectory(), RECORDING),
                )
            (others + inline).forEach { it.writeText("Content of ${it.name}") }
            dao.insert(
                createBaseNote(
                    title = "Trip",
                    body = "Before\n${InlineImages.marker(INLINE, 50)}\nAfter",
                    images = listOf(image(INLINE), image(STRIP)),
                    files = listOf(FileAttachment(DOCUMENT, "Ticket.pdf", "application/pdf")),
                    audios = listOf(Audio(RECORDING, 1000L, 10L)),
                )
            )
            // The marker was moved here, the image is still attached to the other note.
            dao.insert(createBaseNote(title = "Moved", body = InlineImages.marker(INLINE)))
            val item = ListItem(InlineImages.marker(INLINE), false, false, 0, mutableListOf())
            dao.insert(createBaseNote(title = "List", type = Type.LIST, items = listOf(item)))
            backup = File(app.cacheDir, "backup.zip")
            app.exportAsZip(Uri.fromFile(backup))
        }

    @After
    fun tearDown() {
        NotallyDatabase.clearInstance()
        app.deleteDatabase(NotallyDatabase.DATABASE_NAME)
        (others + inline).forEach { it.delete() }
        backup.delete()
    }

    private fun image(name: String) = FileAttachment(name, name, "image/jpeg")

    private suspend fun restore(): Map<String, BaseNote> {
        val before = dao.getAll().map { it.id }
        app.importZip(Uri.fromFile(backup), app.getBackupDir(), "", checkDuplicates = true)
        return dao.getAll().filter { it.id !in before }.associateBy { it.title }
    }

    @Test
    fun `images in the text and other attachments are back after a restore`() =
        runBlocking<Unit> {
            val original = dao.getAll().associateBy { it.title }
            dao.deleteFrom(Folder.NOTES)
            (others + inline).forEach { it.delete() }

            val restored = restore()

            assertThat(restored.keys).containsExactlyInAnyOrder("Trip", "Moved", "List")
            restored.forEach { (title, note) ->
                assertThat(note.copy(id = 0, items = emptyList()))
                    .isEqualTo(original.getValue(title).copy(id = 0, items = emptyList()))
                assertThat(note.items.map { it.body })
                    .isEqualTo(original.getValue(title).items.map { it.body })
            }
            assertThat(others + inline).allSatisfy {
                assertThat(it).hasContent("Content of ${it.name}")
            }
        }

    @Test
    fun `restoring onto the same notes adds nothing`() =
        runBlocking<Unit> {
            assertThat(restore()).isEmpty()

            assertThat(app.getCurrentImagesDirectory().list()).containsOnly(INLINE, STRIP)
            assertThat(app.getCurrentFilesDirectory().list()).containsOnly(DOCUMENT)
            assertThat(app.getCurrentAudioDirectory().list()).containsOnly(RECORDING)
        }

    @Test
    fun `a file that has the same name but another content is not replaced`() =
        runBlocking<Unit> {
            dao.deleteFrom(Folder.NOTES)
            inline.writeText("Something else")

            val restored = restore()

            val name = restored.getValue("Trip").images.first().localName
            assertThat(name).isNotEqualTo(INLINE).hasSameSizeAs(INLINE)
            assertThat(InlineImages.isInline(name)).isTrue()
            assertThat(File(app.getCurrentImagesDirectory(), name)).hasContent("Content of $INLINE")
            assertThat(inline).hasContent("Something else")
            assertThat(restored.getValue("Trip").body)
                .isEqualTo("Before\n${InlineImages.marker(name, 50)}\nAfter")
            assertThat(restored.getValue("Moved").body).isEqualTo(InlineImages.marker(name))
            assertThat(restored.getValue("List").items.single().body)
                .isEqualTo(InlineImages.marker(name))
            assertThat(restore()).isEmpty()
            assertThat(app.getCurrentImagesDirectory().list()).containsOnly(INLINE, STRIP, name)
        }

    @Test
    fun `a file of the other storage location is not hidden by a restored one`() =
        runBlocking<Unit> {
            dao.deleteFrom(Folder.NOTES)
            inline.delete()
            val other = File(app.getAlternateImagesDirectory(), INLINE)
            other.writeText("Something else")

            val name = restore().getValue("Trip").images.first().localName

            assertThat(name).isNotEqualTo(INLINE)
            assertThat(app.resolveAttachmentFile(SUBFOLDER_IMAGES, INLINE)).isEqualTo(other)
            other.delete()
        }

    @Test
    fun `a note in the bin does not keep the same note from being restored`() =
        runBlocking<Unit> {
            app.moveBaseNotes(dao, dao.getAll().map { it.id }.toLongArray(), Folder.DELETED)

            assertThat(restore().values.map { it.folder }).hasSize(3).containsOnly(Folder.NOTES)
        }

    @Test
    fun `an attachment name cannot point out of the folder`() =
        runBlocking<Unit> {
            dao.deleteFrom(Folder.NOTES)
            val outside = image("../../databases/${NotallyDatabase.DATABASE_NAME}")
            dao.insert(createBaseNote(title = "Bad", images = listOf(outside)))
            app.exportAsZip(Uri.fromFile(backup))
            dao.deleteFrom(Folder.NOTES)

            val name = restore().getValue("Bad").images.single().localName

            assertThat(name).doesNotContain("/", "..")
        }
}
