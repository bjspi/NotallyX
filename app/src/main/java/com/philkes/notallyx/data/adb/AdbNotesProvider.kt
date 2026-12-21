package com.philkes.notallyx.data.adb

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.room.withTransaction
import com.philkes.notallyx.NotallyXApplication
import com.philkes.notallyx.data.NotallyDatabase
import com.philkes.notallyx.data.model.BaseNote
import com.philkes.notallyx.data.model.Converters
import com.philkes.notallyx.data.model.FileAttachment
import com.philkes.notallyx.data.model.NoteFormat
import com.philkes.notallyx.data.model.Type
import com.philkes.notallyx.data.model.toMarkdown
import com.philkes.notallyx.presentation.view.note.InlineImages
import com.philkes.notallyx.presentation.viewmodel.preference.NotallyXPreferences
import com.philkes.notallyx.presentation.widget.WidgetProvider
import com.philkes.notallyx.utils.SUBFOLDER_AUDIOS
import com.philkes.notallyx.utils.SUBFOLDER_FILES
import com.philkes.notallyx.utils.SUBFOLDER_IMAGES
import com.philkes.notallyx.utils.backup.exportAsZip
import com.philkes.notallyx.utils.getCurrentImagesDirectory
import com.philkes.notallyx.utils.mimeTypeToFileExtension
import com.philkes.notallyx.utils.onNoteSaved
import com.philkes.notallyx.utils.resolveAttachmentFile
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking

class AdbNotesProvider : ContentProvider() {

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val app = requireAccess()
        require(method == "markdownNavigation" && (arg == null || arg == "defaults"))
        return runBlocking(Dispatchers.IO) {
            val prefs = NotallyXPreferences.getInstance(app)
            val ids =
                getDatabase(app)
                    .getBaseNoteDao()
                    .getNoteIndex()
                    .filter { it.type == Type.NOTE && it.format == NoteFormat.MARKDOWN }
                    .map { it.id }
            if (arg == "defaults") {
                prefs.resetMarkdownNavigation(ids)
                prefs.newNotesUseMarkdown.save(true)
                WidgetProvider.sendBroadcast(app, ids.toLongArray())
            }
            Bundle().apply {
                putBoolean("newNotesUseMarkdown", prefs.newNotesUseMarkdown.value)
                putInt("markdownNotes", ids.size)
                putInt("twoLevels", ids.count { prefs.getMarkdownTocDepth(it) == 2 })
                putInt("folding", ids.count { prefs.chaptersEnabled(it) })
                putInt("floating", ids.count { prefs.floatingTocEnabled(it) })
            }
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor {
        val app = requireAccess()
        require(selection == null && selectionArgs == null && sortOrder == null)
        val path = uri.pathSegments
        require(path.firstOrNull() == "notes" && path.size in 1..2)
        return runBlocking(Dispatchers.IO) {
            val dao = getDatabase(app).getBaseNoteDao()
            if (path.size == 1) {
                val cursor = cursor(projection, INDEX_COLUMNS)
                dao.getNoteIndex().forEach { note ->
                    cursor.addValues(
                        INDEX_COLUMNS,
                        listOf(
                            note.id,
                            note.type.name,
                            note.folder.name,
                            note.title,
                            note.format.value,
                        ),
                    )
                }
                cursor
            } else {
                val cursor = cursor(projection, NOTE_COLUMNS)
                dao.get(noteId(path))?.let { cursor.addValues(NOTE_COLUMNS, it.adbValues()) }
                cursor
            }
        }
    }

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int {
        val app = requireAccess()
        require(selection == null && selectionArgs == null)
        val path = uri.pathSegments
        require(path.size == 2 && path[0] == "notes")
        val id = noteId(path)
        val changes = AdbNoteChanges(requireNotNull(values))
        return runBlocking(Dispatchers.IO) {
            val database = getDatabase(app)
            val dao = database.getBaseNoteDao()
            val (original, updated) =
                database.withTransaction {
                    val original = dao.get(id) ?: return@withTransaction null
                    val updated = changes.applyTo(original)
                    if (updated != original) {
                        dao.updateAll(listOf(updated))
                    }
                    original to updated
                } ?: return@runBlocking 0
            if (updated != original) {
                WidgetProvider.sendBroadcast(app, longArrayOf(id))
                app.onNoteSaved(NotallyXPreferences.getInstance(app), updated, original)
            }
            1
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val app = requireAccess()
        val path = uri.pathSegments
        if (mode in WRITE_MODES) return openImageForWriting(app, uri)
        if (mode != "r") {
            throw FileNotFoundException()
        }
        if (path.size == 1 && path[0] == "backup.zip") {
            return runBlocking(Dispatchers.IO) {
                getDatabase(app)
                val snapshot = File.createTempFile("adb-backup-", ".zip", app.cacheDir)
                try {
                    val password = NotallyXPreferences.getInstance(app).backupPassword.value
                    app.exportAsZip(
                        Uri.fromFile(snapshot),
                        password = password,
                        includeMarkdownFiles = true,
                    )
                    ParcelFileDescriptor.open(snapshot, ParcelFileDescriptor.MODE_READ_ONLY)
                } finally {
                    // The open descriptor keeps the snapshot readable after unlinking.
                    snapshot.delete()
                }
            }
        }
        if (path.firstOrNull() != "notes") {
            throw FileNotFoundException()
        }
        if (path.size == 3 && path[2] == "markdown") {
            val bytes =
                runBlocking(Dispatchers.IO) {
                    val note =
                        getDatabase(app).getBaseNoteDao().get(noteId(path))
                            ?: throw FileNotFoundException()
                    note.toMarkdown().toByteArray(Charsets.UTF_8)
                }
            val snapshot = File.createTempFile("adb-note-", ".md", app.cacheDir)
            try {
                snapshot.writeBytes(bytes)
                return ParcelFileDescriptor.open(snapshot, ParcelFileDescriptor.MODE_READ_ONLY)
            } finally {
                // The open descriptor keeps the snapshot readable after unlinking.
                snapshot.delete()
            }
        }
        if (path.size != 5 || path[2] != "attachments") {
            throw FileNotFoundException()
        }
        val name = path[4]
        if (name == "." || name == ".." || name.any { it == '/' || it == '\\' || it == '\u0000' }) {
            throw FileNotFoundException()
        }
        return runBlocking(Dispatchers.IO) {
            val note =
                getDatabase(app).getBaseNoteDao().get(noteId(path)) ?: throw FileNotFoundException()
            val directory =
                when (path[3]) {
                    "images" -> SUBFOLDER_IMAGES.takeIf { note.images.any { it.localName == name } }
                    "files" -> SUBFOLDER_FILES.takeIf { note.files.any { it.localName == name } }
                    "audios" -> SUBFOLDER_AUDIOS.takeIf { note.audios.any { it.name == name } }
                    else -> null
                } ?: throw FileNotFoundException()
            val file = app.resolveAttachmentFile(directory, name) ?: throw FileNotFoundException()
            if (!file.isFile || file.canonicalFile != File(file.parentFile!!.canonicalFile, name)) {
                throw FileNotFoundException()
            }
            ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }
    }

    /**
     * Receives an image for `notes/<id>/attachments/images/<original name>`. With `inline=true` the
     * image goes inside the text at its end, `w` sets its width in percent.
     *
     * The upload is only stored here. It is imported once the writer closes the file, or at the
     * latest with the next access to this provider: Android may freeze the app's process right
     * after this call, so the close notification alone is not reliable.
     */
    private fun openImageForWriting(app: NotallyXApplication, uri: Uri): ParcelFileDescriptor {
        val path = uri.pathSegments
        if (path.size != 5 || path[0] != "notes" || path[2] != "attachments") {
            throw FileNotFoundException()
        }
        if (path[3] != "images") throw FileNotFoundException("Only images can be uploaded")
        val id = noteId(path)
        val originalName = path[4]
        if (
            originalName.isBlank() ||
                originalName == "." ||
                originalName == ".." ||
                originalName.any { it == '/' || it == '\\' || it == '\u0000' }
        ) {
            throw FileNotFoundException()
        }
        val inline = uri.getBooleanQueryParameter("inline", false)
        val width = uri.getQueryParameter("w")?.toIntOrNull() ?: InlineImages.DEFAULT_WIDTH_PERCENT
        val note =
            runBlocking(Dispatchers.IO) { getDatabase(app).getBaseNoteDao().get(id) }
                ?: throw FileNotFoundException("Unknown note")
        require(!inline || note.type == Type.NOTE) { "Only text notes show images in the text" }
        val directory =
            File(
                uploadsRoot(app),
                "$id/${if (inline) width.toString() else ATTACH_ONLY}/${UUID.randomUUID()}",
            )
        check(directory.mkdirs()) { "Cannot store the upload" }
        return ParcelFileDescriptor.open(
            File(directory, originalName),
            ParcelFileDescriptor.MODE_WRITE_ONLY or
                ParcelFileDescriptor.MODE_CREATE or
                ParcelFileDescriptor.MODE_TRUNCATE,
            importHandler,
        ) {
            importUploads(app)
        }
    }

    private fun uploadsRoot(app: NotallyXApplication) = File(app.filesDir, "adb-uploads")

    /** Imports every finished upload, see [openImageForWriting]. */
    internal fun importUploads(app: NotallyXApplication) {
        synchronized(uploadLock) {
            val root = uploadsRoot(app)
            root.listFiles()?.forEach { noteDirectory ->
                val id = noteDirectory.name.toLongOrNull()
                noteDirectory.listFiles()?.forEach { widthDirectory ->
                    val width = widthDirectory.name.takeIf { it != ATTACH_ONLY }?.toIntOrNull()
                    widthDirectory.listFiles()?.forEach { upload ->
                        upload.listFiles()?.forEach { file ->
                            if (id != null) importImage(app, id, file, file.name, width)
                        }
                        upload.deleteRecursively()
                    }
                }
                noteDirectory.deleteRecursively()
            }
        }
    }

    /** @param inlineWidth width of the image in the text, `null` to only attach it */
    internal fun importImage(
        app: NotallyXApplication,
        id: Long,
        temp: File,
        originalName: String,
        inlineWidth: Int?,
    ) {
        try {
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(temp.path, options)
            val mimeType = options.outMimeType
            val extension = mimeType?.mimeTypeToFileExtension()
            if (mimeType == null || extension == null) {
                Log.w(TAG, "Upload '$originalName' is no supported image")
                temp.delete()
                return
            }
            val prefix = if (inlineWidth != null) InlineImages.FILE_PREFIX else ""
            val name = "$prefix${UUID.randomUUID()}.$extension"
            val file = File(app.getCurrentImagesDirectory(), name)
            // Uploads wait in private storage, images may live in the public folder
            if (!temp.renameTo(file)) {
                temp.copyTo(file)
                temp.delete()
            }
            runBlocking(Dispatchers.IO) {
                val database = getDatabase(app)
                val dao = database.getBaseNoteDao()
                val (original, updated) =
                    database.withTransaction {
                        val original = dao.get(id) ?: return@withTransaction null
                        val body =
                            inlineWidth?.let { width ->
                                val marker = InlineImages.marker(name, width)
                                when {
                                    original.body.isEmpty() -> marker
                                    original.body.endsWith('\n') -> original.body + marker
                                    else -> original.body + "\n" + marker
                                }
                            } ?: original.body
                        val updated =
                            original.copy(
                                body = body,
                                images =
                                    original.images + FileAttachment(name, originalName, mimeType),
                            )
                        dao.updateAll(listOf(updated))
                        original to updated
                    }
                        ?: run {
                            // The note was deleted meanwhile
                            file.delete()
                            return@runBlocking
                        }
                WidgetProvider.sendBroadcast(app, longArrayOf(id))
                app.onNoteSaved(NotallyXPreferences.getInstance(app), updated, original)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Could not import upload '$originalName'", e)
            temp.delete()
        }
    }

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri {
        val app = requireAccess()
        require(uri.pathSegments == listOf("notes")) { "Insert into the notes URI" }
        val note = AdbNoteChanges(requireNotNull(values)).createNote()
        return runBlocking(Dispatchers.IO) {
            val id = getDatabase(app).getBaseNoteDao().insert(note)
            val created = note.copy(id = id)
            // Refreshes widgets whose note list is open, so the new note shows up there
            WidgetProvider.sendBroadcast(app, longArrayOf(id))
            app.onNoteSaved(NotallyXPreferences.getInstance(app), created, null)
            Uri.withAppendedPath(uri, id.toString())
        }
    }

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int =
        throw UnsupportedOperationException()

    private fun requireAccess(): NotallyXApplication {
        if (Binder.getCallingUid() != SHELL_UID) {
            throw SecurityException("Only the ADB shell can access this provider")
        }
        val app = requireNotNull(context).applicationContext as NotallyXApplication
        val preferences = NotallyXPreferences.getInstance(app)
        if (!preferences.adbAccess.value || (preferences.isLockEnabled && app.locked.value)) {
            throw SecurityException("Enable ADB access and unlock NotallyX")
        }
        // Finish earlier uploads first, so every query already shows them
        importUploads(app)
        return app
    }

    private fun getDatabase(app: NotallyXApplication): NotallyDatabase {
        check(!NotallyDatabase.isBeingReplaced()) { "The notes database is being replaced" }
        return checkNotNull(NotallyDatabase.getDatabase(app).value) { "Notes database unavailable" }
    }

    private fun noteId(path: List<String>): Long =
        requireNotNull(path[1].toLongOrNull()?.takeIf { it > 0 }) { "Invalid note ID" }

    private fun cursor(projection: Array<out String>?, columns: List<String>): MatrixCursor {
        val requested = projection?.toList() ?: columns
        require(requested.all { it in columns }) { "Unknown column" }
        return MatrixCursor(requested.toTypedArray())
    }

    private fun MatrixCursor.addValues(columns: List<String>, values: List<Any>) {
        addRow(columnNames.map { values[columns.indexOf(it)] })
    }

    private fun BaseNote.adbValues(): List<Any> =
        listOf(
            id,
            type.name,
            folder.name,
            title,
            body,
            timestamp,
            modifiedTimestamp,
            color,
            if (pinned) 1 else 0,
            if (isPinnedToStatus) 1 else 0,
            viewMode.name,
            Converters.labelsToJson(labels),
            Converters.spansToJson(spans),
            Converters.itemsToJson(items),
            Converters.remindersToJson(reminders),
            Converters.filesToJson(images),
            Converters.filesToJson(files),
            Converters.audiosToJson(audios),
            format.value,
        )

    companion object {
        // Android's reserved UID for processes launched by adb shell.
        private const val SHELL_UID = 2000
        private const val TAG = "AdbNotesProvider"
        private val WRITE_MODES = setOf("w", "wt", "rwt")
        private const val ATTACH_ONLY = "attach"
        private val uploadLock = Any()
        /** Imports uploads off the main thread once the ADB shell closes them. */
        private val importHandler by lazy {
            Handler(HandlerThread("AdbImageImport").apply { start() }.looper)
        }
        private val NOTE_ID_COLUMNS = listOf("id", "type", "folder", "title")
        private val INDEX_COLUMNS = NOTE_ID_COLUMNS + "format"
        private val NOTE_COLUMNS =
            NOTE_ID_COLUMNS +
                listOf(
                    "body",
                    "timestamp",
                    "modifiedTimestamp",
                    "color",
                    "pinned",
                    "isPinnedToStatus",
                    "viewMode",
                    "labels",
                    "spans",
                    "items",
                    "reminders",
                    "images",
                    "files",
                    "audios",
                    "format",
                )
    }
}
