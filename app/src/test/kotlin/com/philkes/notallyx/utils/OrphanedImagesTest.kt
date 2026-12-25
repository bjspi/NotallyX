package com.philkes.notallyx.utils

import com.philkes.notallyx.data.imports.google.GoogleKeepImporterTest.Companion.createBaseNote
import com.philkes.notallyx.data.model.BaseNote
import com.philkes.notallyx.data.model.FileAttachment
import com.philkes.notallyx.data.model.Folder
import com.philkes.notallyx.data.model.ListItem
import com.philkes.notallyx.data.model.Type
import com.philkes.notallyx.presentation.view.note.InlineImages
import com.philkes.notallyx.test.app
import com.philkes.notallyx.test.database
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.entry
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class OrphanedImagesTest {

    private fun imageFile(name: String) =
        File(app.getCurrentImagesDirectory(), name).apply { writeText(name) }

    private fun attached(vararg names: String) = names.map { FileAttachment(it, it, "image/jpeg") }

    private fun names(vararg notes: BaseNote) =
        app.findOrphanedImages(notes.toList()).map { it.file.name }

    @Test
    fun `images shown in any note are not orphaned`() {
        listOf(
                "strip.jpg",
                "inline-own.jpg",
                "inline-moved.jpg",
                "inline-list.jpg",
                "inline-bin.jpg",
            )
            .forEach { imageFile(it) }
        val owner =
            createBaseNote(
                body = "Text ${InlineImages.marker("inline-own.jpg", 50)}",
                images =
                    attached("strip.jpg", "inline-own.jpg", "inline-moved.jpg", "inline-list.jpg"),
            )
        val moved = createBaseNote(body = InlineImages.marker("inline-moved.jpg"))
        val item =
            ListItem(InlineImages.marker("inline-list.jpg"), false, false, 0, mutableListOf())
        val list = createBaseNote(type = Type.LIST, items = listOf(item))
        val deleted =
            createBaseNote(
                folder = Folder.DELETED,
                body = InlineImages.marker("inline-bin.jpg"),
                images = attached("inline-bin.jpg"),
            )

        assertThat(names(owner, moved, list, deleted)).isEmpty()
    }

    @Test
    fun `images without a place in a note are found with their notes`() {
        imageFile("inline-removed.jpg")
        imageFile("leftover.jpg")
        val note =
            createBaseNote(title = "Trip", body = "Text", images = attached("inline-removed.jpg"))

        val images = app.findOrphanedImages(listOf(note)).associate { it.file.name to it.noteNames }

        assertThat(images)
            .containsOnly(
                entry("inline-removed.jpg", listOf("Trip")),
                entry("leftover.jpg", emptyList()),
            )
    }

    @Test
    fun `only selected images are deleted and detached`() =
        runBlocking<Unit>(Dispatchers.IO) {
            val selected = imageFile("inline-selected.jpg")
            val kept = imageFile("inline-kept.jpg")
            val dao = database.getBaseNoteDao()
            val images = attached("inline-selected.jpg", "inline-kept.jpg")
            val id = dao.insert(createBaseNote(body = "Text", images = images))

            val count = app.deleteOrphanedImages(database, setOf(selected))

            assertThat(count).isEqualTo(1)
            assertThat(selected).doesNotExist()
            assertThat(kept).exists()
            assertThat(dao.get(id)!!.images).isEqualTo(attached("inline-kept.jpg"))
        }

    @Test
    fun `an image that is used again in the meantime is kept`() =
        runBlocking<Unit>(Dispatchers.IO) {
            val file = imageFile("inline-again.jpg")
            val dao = database.getBaseNoteDao()
            val images = attached("inline-again.jpg")
            val body = InlineImages.marker("inline-again.jpg")
            val id = dao.insert(createBaseNote(body = body, images = images))

            assertThat(app.deleteOrphanedImages(database, setOf(file))).isEqualTo(0)

            assertThat(file).exists()
            assertThat(dao.get(id)!!.images).isEqualTo(images)
        }
}
