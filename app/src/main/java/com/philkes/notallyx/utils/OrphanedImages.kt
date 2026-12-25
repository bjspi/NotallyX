package com.philkes.notallyx.utils

import android.content.ContextWrapper
import androidx.room.withTransaction
import com.philkes.notallyx.data.NotallyDatabase
import com.philkes.notallyx.data.model.BaseNote
import com.philkes.notallyx.presentation.view.note.InlineImages
import com.philkes.notallyx.presentation.viewmodel.edit.NoteModel
import java.io.File

private const val MAX_NOTE_NAME_LENGTH = 60

/**
 * A stored image that no note shows anymore.
 *
 * @param noteNames the notes it is still attached to, which puts it into every backup
 */
data class OrphanedImage(
    val file: File,
    val size: Long,
    val modifiedAt: Long,
    val noteNames: List<String>,
)

/**
 * An image inside the text stays attached to its note when only its marker is deleted. The text of
 * all [notes] counts, since a marker can be moved to another note. Images of notes that are open
 * are left out, undo can bring them back. Blocks, call it off the main thread.
 */
fun ContextWrapper.findOrphanedImages(notes: List<BaseNote>): List<OrphanedImage> {
    val shownAboveTitle =
        notes.flatMapTo(HashSet()) { note ->
            InlineImages.attachedOnly(note.images).map { it.localName }
        }
    val textsWithImages =
        notes
            .flatMap { note -> note.items.map { it.body } + note.body }
            .filter { InlineImages.FILE_PREFIX in it }
    val noteNames =
        notes
            .flatMap { note -> note.images.map { it.localName to note.displayName() } }
            .groupBy({ it.first }, { it.second })
    val openImages = NoteModel.getOpenImageNames()
    return getImageFiles()
        .filter { file ->
            file.name !in shownAboveTitle &&
                file.name !in openImages &&
                textsWithImages.none { file.name in it }
        }
        .map { OrphanedImage(it, it.length(), it.lastModified(), noteNames[it.name].orEmpty()) }
        .sortedByDescending { it.size }
}

/**
 * Deletes [files] and detaches them from their notes. Images that are in use again are kept.
 *
 * @return amount of deleted images
 */
suspend fun ContextWrapper.deleteOrphanedImages(database: NotallyDatabase, files: Set<File>): Int {
    val dao = database.getBaseNoteDao()
    val images = database.withTransaction {
        val notes = dao.getAll()
        val images = findOrphanedImages(notes).filter { it.file in files }
        val names = images.mapTo(HashSet()) { it.file.name }
        notes.forEach { note ->
            val remaining = note.images.filter { it.localName !in names }
            if (remaining.size < note.images.size) dao.updateImages(note.id, remaining)
        }
        images
    }
    return images.count { it.file.delete() }
}

private fun ContextWrapper.getImageFiles(): List<File> {
    val alternateDirectory =
        try {
            getAlternateImagesDirectory()
        } catch (_: IllegalArgumentException) {
            null
        }
    return listOfNotNull(getCurrentImagesDirectory(), alternateDirectory)
        .flatMap { it.listFiles().orEmpty().asList() }
        .filter { it.isFile && !it.isHidden }
}

private fun BaseNote.displayName() =
    title
        .ifBlank { InlineImages.withoutMarkers(body).trim().lineSequence().first() }
        .take(MAX_NOTE_NAME_LENGTH)
