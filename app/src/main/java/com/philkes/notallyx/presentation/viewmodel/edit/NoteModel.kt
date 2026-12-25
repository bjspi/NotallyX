package com.philkes.notallyx.presentation.viewmodel.edit

import android.app.Application
import android.graphics.Typeface
import android.net.Uri
import android.text.Editable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.CharacterStyle
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.URLSpan
import androidx.core.text.getSpans
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.withTransaction
import com.philkes.notallyx.R
import com.philkes.notallyx.data.NotallyDatabase
import com.philkes.notallyx.data.dao.BaseNoteDao
import com.philkes.notallyx.data.imports.markdown.createMarkdownFromBodyAndSpans
import com.philkes.notallyx.data.imports.txt.extractListItems
import com.philkes.notallyx.data.imports.txt.findListSyntaxRegex
import com.philkes.notallyx.data.model.Audio
import com.philkes.notallyx.data.model.BaseNote
import com.philkes.notallyx.data.model.FileAttachment
import com.philkes.notallyx.data.model.Folder
import com.philkes.notallyx.data.model.ListItem
import com.philkes.notallyx.data.model.NoteFormat
import com.philkes.notallyx.data.model.NoteViewMode
import com.philkes.notallyx.data.model.Reminder
import com.philkes.notallyx.data.model.SpanRepresentation
import com.philkes.notallyx.data.model.Type
import com.philkes.notallyx.data.model.attachmentsDifferFrom
import com.philkes.notallyx.data.model.deepCopy
import com.philkes.notallyx.data.model.mergeListItems
import com.philkes.notallyx.presentation.activity.note.reminders.RemindersActivity.Companion.NEW_REMINDER_ID
import com.philkes.notallyx.presentation.applySpans
import com.philkes.notallyx.presentation.showToast
import com.philkes.notallyx.presentation.view.misc.Progress
import com.philkes.notallyx.presentation.view.note.InlineImages
import com.philkes.notallyx.presentation.viewmodel.preference.NotallyXPreferences
import com.philkes.notallyx.presentation.viewmodel.preference.TextSizeSp
import com.philkes.notallyx.presentation.viewmodel.progress.AddFilesProgress
import com.philkes.notallyx.presentation.widget.WidgetProvider
import com.philkes.notallyx.utils.Cache
import com.philkes.notallyx.utils.DatabaseNotConnectedException
import com.philkes.notallyx.utils.Event
import com.philkes.notallyx.utils.FileError
import com.philkes.notallyx.utils.SUBFOLDER_IMAGES
import com.philkes.notallyx.utils.backup.checkBackupOnSave
import com.philkes.notallyx.utils.backup.importAudio
import com.philkes.notallyx.utils.backup.importFile
import com.philkes.notallyx.utils.cancelPinAndReminders
import com.philkes.notallyx.utils.cancelReminder
import com.philkes.notallyx.utils.deleteAttachments
import com.philkes.notallyx.utils.getCurrentAudioDirectory
import com.philkes.notallyx.utils.getCurrentFilesDirectory
import com.philkes.notallyx.utils.getCurrentImagesDirectory
import com.philkes.notallyx.utils.getMimeType
import com.philkes.notallyx.utils.getTempAudioFile
import com.philkes.notallyx.utils.onNoteSaved
import com.philkes.notallyx.utils.resolveAttachmentFile
import com.philkes.notallyx.utils.scheduleReminder
import java.io.File
import java.util.Collections
import java.util.WeakHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class BackupFile(val targetPath: String, val file: File)

/** Core ViewModel for note content editing, attachments, reminders, and auto-save logic. */
open class NoteModel(
    protected val app: Application,
    val preferences: NotallyXPreferences,
) : AndroidViewModel(app) {

    protected val database = NotallyDatabase.getDatabase(app)
    protected var baseNoteDao: BaseNoteDao? = null
    private val attachmentMutex = Mutex()
    val textSize: TextSizeSp = preferences.textSizeNoteEditor.value

    var isNewNote = true

    var type = Type.NOTE
    var format = NoteFormat.TEXT

    var id = 0L
    var folder = Folder.NOTES
    var color = preferences.defaultNoteColor.value

    var title = String()
    var pinned = false
    var isPinnedToStatus = false
    var timestamp = System.currentTimeMillis()
    var modifiedTimestamp = System.currentTimeMillis()

    val labels = ArrayList<String>()

    var body: Editable = SpannableStringBuilder()

    val items = ArrayList<ListItem>()

    val images: StateFlow<List<FileAttachment>>
        field = MutableStateFlow<List<FileAttachment>>(emptyList())
    val files: StateFlow<List<FileAttachment>>
        field = MutableStateFlow<List<FileAttachment>>(emptyList())
    val audios: StateFlow<List<Audio>>
        field = MutableStateFlow<List<Audio>>(emptyList())
    val reminders: StateFlow<List<Reminder>>
        field = MutableStateFlow<List<Reminder>>(emptyList())
    val viewMode: StateFlow<NoteViewMode>
        field = MutableStateFlow(NoteViewMode.EDIT)
    val addingFiles: StateFlow<Progress?>
        field = MutableStateFlow<Progress?>(null)
    val eventBus: StateFlow<Event<List<FileError>>?>
        field = MutableStateFlow<Event<List<FileError>>?>(null)

    init {
        openModels.add(this)
    }

    override fun onCleared() {
        openModels.remove(this)
        super.onCleared()
    }

    fun setViewMode(mode: NoteViewMode) {
        viewMode.value = mode
    }

    private val isEditingMarkdown: Boolean
        get() =
            type == Type.NOTE &&
                format == NoteFormat.MARKDOWN &&
                viewMode.value == NoteViewMode.EDIT

    /** Markdown opens in its rendered look, the source is shown only until the note is closed. */
    var showSource = false

    val isEditingSource: Boolean
        get() = isEditingMarkdown && showSource

    /** Whether the view mode toggle leads to the Markdown source next. */
    val sourceIsNext: Boolean
        get() = isEditingMarkdown && !showSource

    fun toggleViewMode(): NoteViewMode {
        val newMode =
            when (viewMode.value) {
                NoteViewMode.EDIT -> NoteViewMode.READ_ONLY
                NoteViewMode.READ_ONLY -> NoteViewMode.EDIT
            }
        setViewMode(newMode)
        return newMode
    }

    var imageRoot = app.getCurrentImagesDirectory()
    var audioRoot = app.getCurrentAudioDirectory()
    var filesRoot = app.getCurrentFilesDirectory()

    var originalNote: BaseNote? = null

    init {
        viewModelScope.launch {
            database.collect { db -> db?.let { baseNoteDao = it.getBaseNoteDao() } }
        }
    }

    fun addAudio() {
        val noteId = id
        viewModelScope.launch(Dispatchers.IO) {
            val audio = app.importAudio(app.getTempAudioFile(), true)
            attachmentMutex.withLock { updateAudios(noteId) { it + audio } }
        }
    }

    fun deleteAudio(audio: Audio) {
        val noteId = id
        viewModelScope.launch(Dispatchers.IO) {
            attachmentMutex.withLock { updateAudios(noteId) { it - audio } }
            app.deleteAttachments(arrayListOf(audio))
        }
    }

    /**
     * @param inline whether the images go inside the text instead of the strip above the title
     * @param onAdded called on the main thread with the imported images
     */
    fun addImages(
        uris: Array<Uri>,
        inline: Boolean = false,
        onAdded: ((List<FileAttachment>) -> Unit)? = null,
    ) {
        /*
        Regenerate because the directory may have been deleted between the time of activity creation
        and image addition
         */
        imageRoot = app.getCurrentImagesDirectory()
        requireNotNull(imageRoot) { "imageRoot is null" }
        addFiles(
            uris,
            imageRoot!!,
            FileType.IMAGE,
            if (inline) InlineImages.FILE_PREFIX else "",
            onAdded,
        )
    }

    fun addFiles(uris: Array<Uri>) {
        /*
        Regenerate because the directory may have been deleted between the time of activity creation
        and image addition
         */
        filesRoot = app.getCurrentFilesDirectory()
        requireNotNull(filesRoot) { "filesRoot is null" }
        addFiles(uris, filesRoot!!, FileType.ANY)
    }

    private fun addFiles(
        uris: Array<Uri>,
        directory: File,
        fileType: FileType,
        namePrefix: String = "",
        onAdded: ((List<FileAttachment>) -> Unit)? = null,
    ) {
        val errorWhileRenaming =
            if (fileType == FileType.IMAGE) {
                R.string.error_while_renaming_image
            } else {
                R.string.error_while_renaming_file
            }
        viewModelScope.launch(Dispatchers.IO) {
            addingFiles.value = AddFilesProgress(0, uris.size)

            val successes = ArrayList<FileAttachment>()
            val errors = ArrayList<FileError>()

            uris.forEachIndexed { index, uri ->
                val (fileAttachment, error) =
                    app.importFile(uri, directory, fileType, errorWhileRenaming, null, namePrefix)
                fileAttachment?.let { successes.add(it) }
                error?.let { errors.add(it) }
                addingFiles.value = AddFilesProgress(index + 1, uris.size)
            }

            addingFiles.value = AddFilesProgress(inProgress = false)

            if (successes.isNotEmpty()) {
                attachmentMutex.withLock {
                    val copy =
                        when (fileType) {
                            FileType.IMAGE -> ArrayList(images.value)
                            FileType.ANY -> ArrayList(files.value)
                        }
                    copy.addAll(successes)
                    when (fileType) {
                        FileType.IMAGE -> {
                            images.value = copy
                            updateImages()
                        }

                        FileType.ANY -> {
                            files.value = copy
                            updateFiles()
                        }
                    }
                }
                onAdded?.let { withContext(Dispatchers.Main) { it(successes) } }
            }

            if (errors.isNotEmpty()) {
                eventBus.value = Event(errors)
            }
        }
    }

    fun deleteImages(list: ArrayList<FileAttachment>) {
        viewModelScope.launch(Dispatchers.IO) {
            attachmentMutex.withLock {
                val copy = ArrayList(images.value)
                copy.removeAll(list)
                images.value = copy
                updateImages()
            }
            app.deleteAttachments(list)
        }
    }

    fun deleteFiles(list: ArrayList<FileAttachment>) {
        viewModelScope.launch(Dispatchers.IO) {
            attachmentMutex.withLock {
                val copy = ArrayList(files.value)
                copy.removeAll(list)
                files.value = copy
                updateFiles()
            }
            app.deleteAttachments(list)
        }
    }

    fun setLabels(list: List<String>) {
        labels.clear()
        labels.addAll(list)
    }

    suspend fun setState(id: Long, createInDb: Boolean = true) {
        if (id != 0L) {
            isNewNote = false

            val cachedNote = Cache.list.find { baseNote -> baseNote.id == id }
            val baseNote = cachedNote ?: withContext(Dispatchers.IO) { baseNoteDao?.get(id) }

            if (baseNote != null) {
                originalNote = baseNote.deepCopy()

                this.id = id
                folder = baseNote.folder
                color = baseNote.color

                title = baseNote.title
                pinned = baseNote.pinned
                timestamp = baseNote.timestamp
                modifiedTimestamp = baseNote.modifiedTimestamp

                setLabels(baseNote.labels)

                body = baseNote.body.applySpans(baseNote.spans)
                format = baseNote.format

                items.clear()
                items.addAll(baseNote.items)

                images.value = baseNote.images
                files.value = baseNote.files
                audios.value = baseNote.audios
                reminders.value = baseNote.reminders
                setViewMode(baseNote.viewMode)
                isPinnedToStatus = baseNote.isPinnedToStatus
            } else {
                originalNote = createBaseNote(createInDb)
                app.showToast(R.string.cant_find_note)
            }
        } else originalNote = createBaseNote(createInDb)
    }

    private suspend fun createBaseNote(createInDb: Boolean = true): BaseNote {
        format =
            if (type == Type.NOTE && preferences.newNotesUseMarkdown.value) NoteFormat.MARKDOWN
            else NoteFormat.TEXT
        val baseNote = getBaseNote()
        if (createInDb) {
            id =
                withContext(Dispatchers.IO) {
                    baseNoteDao?.insertSafe(app, baseNote) ?: throw DatabaseNotConnectedException()
                }
        }
        return baseNote.copy(id = id)
    }

    suspend fun deleteBaseNote(
        checkAutoSave: Boolean = true,
        preserveExternalChanges: Boolean = false,
    ) {
        val noteId = id
        val db = database.value ?: throw DatabaseNotConnectedException()
        val dao = db.getBaseNoteDao()
        val deleted = db.withTransaction {
            val current = dao.get(noteId)
            if (preserveExternalChanges && current != null) {
                val original = originalNote
                if (
                    !current.equalContents(original) ||
                        current.audios.any { it !in original?.audios.orEmpty() }
                ) {
                    return@withTransaction false
                }
            }
            dao.delete(noteId)
            true
        }
        if (!deleted) return
        app.cancelPinAndReminders(id, reminders.value)
        WidgetProvider.sendBroadcast(app, longArrayOf(id))
        val attachments = ArrayList(images.value + files.value + audios.value)
        if (attachments.isNotEmpty()) {
            withContext(Dispatchers.IO) { app.deleteAttachments(attachments) }
        }
        if (checkAutoSave) {
            app.checkBackupOnSave(preferences, forceFullBackup = true)
        }
    }

    fun setItems(items: List<ListItem>) {
        this.items.clear()
        this.items.addAll(items)
    }

    /**
     * The marker of an image can be moved here from another note. Backups only contain attached
     * images, and the other note may be deleted.
     */
    private suspend fun attachMovedImages() = attachmentMutex.withLock {
        val attached = images.value.mapTo(HashSet()) { it.localName }
        val moved =
            InlineImages.find(body.toString())
                .map { it.name }
                .distinct()
                .filter { name ->
                    InlineImages.isInline(name) &&
                        name !in attached &&
                        app.resolveAttachmentFile(SUBFOLDER_IMAGES, name)?.exists() == true
                }
        if (moved.isNotEmpty()) {
            images.value += moved.map { FileAttachment(it, it, it.getMimeType() ?: "image/webp") }
        }
    }

    suspend fun saveNote(checkBackupOnSave: Boolean = true): Long {
        return withContext(Dispatchers.IO) {
            attachMovedImages()
            val note = getBaseNote().deepCopy()
            val original = originalNote
            val db = database.value ?: throw DatabaseNotConnectedException()
            val dao = db.getBaseNoteDao()
            val saved = db.withTransaction {
                val current = dao.get(note.id)
                val updated =
                    if (original != null && original.id == note.id && current != null) {
                        val keepText =
                            note.type == original.type &&
                                note.body == original.body &&
                                note.spans == original.spans
                        val items =
                            if (
                                note.type == Type.LIST &&
                                    original.type == Type.LIST &&
                                    current.type == Type.LIST
                            ) {
                                mergeListItems(original.items, note.items, current.items)
                            } else note.items
                        note.copy(
                            title = if (note.title == original.title) current.title else note.title,
                            body = if (keepText) current.body else note.body,
                            spans = if (keepText) current.spans else note.spans,
                            format =
                                if (note.type == Type.NOTE && note.format == original.format)
                                    current.format
                                else note.format,
                            items = items,
                            audios = current.audios,
                            modifiedTimestamp =
                                maxOf(note.modifiedTimestamp, current.modifiedTimestamp),
                        )
                    } else note
                updated.copy(id = dao.insertSafe(app, updated))
            }
            app.onNoteSaved(
                preferences,
                saved,
                original,
                backupOnSave = checkBackupOnSave,
                forceFullBackup = original?.attachmentsDifferFrom(saved) == true,
            )
            if (id == note.id) id = saved.id
            // The baseline is the snapshot the editor saw. A widget-only row missing from the
            // next editor snapshot must not be interpreted as a local deletion.
            originalNote = note.copy(id = saved.id)
            return@withContext saved.id
        }
    }

    suspend fun checkBackupOnSave() {
        if (!preferences.backupOnSave.value) return
        val note = withContext(Dispatchers.IO) { baseNoteDao?.get(id) } ?: getBaseNote()
        app.checkBackupOnSave(
            preferences,
            note = note,
            forceFullBackup = originalNote?.attachmentsDifferFrom(note) == true,
        )
    }

    fun isEmpty(): Boolean {
        return title.isEmpty() &&
            body.isEmpty() &&
            items.none { item -> item.body.isNotEmpty() } &&
            files.value.isEmpty() &&
            images.value.isEmpty() &&
            audios.value.isEmpty()
    }

    fun isModified(): Boolean {
        return getBaseNote() != originalNote
    }

    /**
     * Whether what the note says changed since it was loaded or saved. Viewing it in another mode,
     * pinning, coloring or moving it is no edit and keeps its modified date, so the overview does
     * not reorder notes that were only looked at.
     */
    fun hasContentChanges(): Boolean {
        val original = originalNote ?: return true
        val note = getBaseNote()
        return note.copy(
            folder = original.folder,
            color = original.color,
            pinned = original.pinned,
            timestamp = original.timestamp,
            modifiedTimestamp = original.modifiedTimestamp,
            viewMode = original.viewMode,
            isPinnedToStatus = original.isPinnedToStatus,
        ) != original.copy(items = original.items.filter { item -> item.body.isNotEmpty() })
    }

    private suspend fun updateImages() {
        withContext(Dispatchers.IO) {
            baseNoteDao?.updateImages(id, images.value) ?: throw DatabaseNotConnectedException()
        }
    }

    private suspend fun updateFiles() {
        withContext(Dispatchers.IO) {
            baseNoteDao?.updateFiles(id, files.value) ?: throw DatabaseNotConnectedException()
        }
    }

    private suspend fun updateAudios(noteId: Long, transform: (List<Audio>) -> List<Audio>) {
        if (noteId == 0L) {
            if (id == noteId) audios.value = transform(audios.value)
            return
        }
        val db = database.value ?: throw DatabaseNotConnectedException()
        val dao = db.getBaseNoteDao()
        val updated = db.withTransaction {
            val note = dao.get(noteId) ?: throw DatabaseNotConnectedException()
            transform(note.audios).also { dao.updateAudios(noteId, it) }
        }
        if (id == noteId) {
            audios.value = updated
        }
    }

    /**
     * Switches the text note's format. Rich-text formatting becomes Markdown syntax so it is not
     * silently hidden; text without formatting, and Markdown switched back to rich text, keep their
     * characters verbatim, since a note typed in Markdown must not get its syntax escaped.
     *
     * @return the body before the switch, to restore it if saving fails
     */
    fun convertFormat(next: NoteFormat): Editable {
        val previousBody = body
        val spans = getFilteredSpans(body)
        if (next == NoteFormat.MARKDOWN && spans.isNotEmpty()) {
            body = SpannableStringBuilder(createMarkdownFromBodyAndSpans(body.toString(), spans))
        }
        format = next
        return previousBody
    }

    fun getBaseNote(): BaseNote {
        val spans = getFilteredSpans(body)
        val body = this.body.toString()
        val nonEmptyItems = this.items.filter { item -> item.body.isNotEmpty() }
        return BaseNote(
            id,
            type,
            folder,
            color,
            title,
            pinned,
            timestamp,
            modifiedTimestamp,
            labels,
            body,
            spans,
            nonEmptyItems,
            images.value,
            files.value,
            audios.value,
            reminders.value,
            viewMode.value,
            isPinnedToStatus,
            if (type == Type.NOTE) format else NoteFormat.TEXT,
        )
    }

    private fun getFilteredSpans(spanned: Spanned): ArrayList<SpanRepresentation> {
        val representations = LinkedHashSet<SpanRepresentation>()
        spanned.getSpans<CharacterStyle>().forEach { span ->
            val end = spanned.getSpanEnd(span)
            val start = spanned.getSpanStart(span)
            val representation =
                SpanRepresentation(start, end, false, false, null, false, false, false)

            when (span) {
                is StyleSpan -> {
                    representation.bold = span.style == Typeface.BOLD
                    representation.italic = span.style == Typeface.ITALIC
                }

                is URLSpan -> {
                    representation.link = true
                    representation.linkData = span.url
                }
                is TypefaceSpan -> representation.monospace = span.family == "monospace"
                is StrikethroughSpan -> representation.strikethrough = true
            }

            if (representation.isNotUseless()) {
                representations.add(representation)
            }
        }
        return getFilteredRepresentations(ArrayList(representations))
    }

    private fun getFilteredRepresentations(
        representations: ArrayList<SpanRepresentation>
    ): ArrayList<SpanRepresentation> {
        representations.forEachIndexed { index, representation ->
            val match = representations.find { spanRepresentation ->
                spanRepresentation.isEqualInSize(representation)
            }
            if (match != null && representations.indexOf(match) != index) {
                if (match.bold) {
                    representation.bold = true
                }
                if (match.link) {
                    representation.link = true
                    representation.linkData = match.linkData
                }
                if (match.italic) {
                    representation.italic = true
                }
                if (match.monospace) {
                    representation.monospace = true
                }
                if (match.strikethrough) {
                    representation.strikethrough = true
                }
                val copy = ArrayList(representations)
                copy[index] = representation
                copy.remove(match)
                return getFilteredRepresentations(copy)
            }
        }
        return representations
    }

    suspend fun removeReminder(reminder: Reminder) {
        app.cancelReminder(this.id, reminder.id)
        val updatedReminders = reminders.value.filter { it.id != reminder.id }
        updateReminders(updatedReminders)
    }

    suspend fun addReminder(reminder: Reminder) {
        val updatedReminders = ArrayList(reminders.value)
        val newReminder = reminder.copy(id = (updatedReminders.maxOfOrNull { it.id } ?: -1) + 1)
        updatedReminders.add(newReminder)
        updateReminders(updatedReminders)
        app.scheduleReminder(id, newReminder)
    }

    suspend fun updateReminder(updatedReminder: Reminder) {
        if (updatedReminder.id != NEW_REMINDER_ID) {
            app.cancelReminder(id, updatedReminder.id)
        }
        val updatedReminders = reminders.value.toMutableList()
        val idx = updatedReminders.indexOfFirst { it.id == updatedReminder.id }
        if (idx != -1) {
            updatedReminders[idx] = updatedReminder
            updateReminders(updatedReminders)
            app.scheduleReminder(id, updatedReminder)
        }
    }

    private suspend fun updateReminders(updatedReminders: List<Reminder>) {
        reminders.value = updatedReminders
        withContext(Dispatchers.IO) {
            baseNoteDao?.updateReminders(id, updatedReminders)
                ?: throw DatabaseNotConnectedException()
        }
    }

    suspend fun convertTo(noteType: Type) {
        format = NoteFormat.TEXT
        when (noteType) {
            Type.NOTE -> {
                body = SpannableStringBuilder(items.joinToString(separator = "\n") { it.body })
                type = Type.NOTE
                setItems(ArrayList())
            }
            Type.LIST -> {
                val text = body.toString()
                val listSyntaxRegex =
                    text.findListSyntaxRegex(checkContains = true, plainNewLineAllowed = true)
                if (listSyntaxRegex != null) {
                    setItems(text.extractListItems(listSyntaxRegex))
                } else {
                    setItems(
                        text.lines().mapIndexed { idx, itemText ->
                            ListItem(itemText, false, false, idx, mutableListOf())
                        }
                    )
                }
                type = Type.LIST
                body = SpannableStringBuilder()
            }
        }
        Cache.list = ArrayList()
        saveNote(checkBackupOnSave = false)
    }

    suspend fun refreshOriginalNote() {
        if (id == 0L) return
        val baseNote =
            withContext(Dispatchers.IO) {
                baseNoteDao?.get(id) ?: throw DatabaseNotConnectedException()
            }
        if (baseNote == null) return
        originalNote = originalNote?.copy(reminders = baseNote.reminders) ?: baseNote.deepCopy()
        reminders.value = baseNote.reminders
        audios.value = baseNote.audios
    }

    enum class FileType {
        IMAGE,
        ANY,
    }

    companion object {
        private val openModels =
            Collections.synchronizedSet(
                Collections.newSetFromMap(WeakHashMap<NoteModel, Boolean>())
            )

        /** Images of the notes that are open in the editor, even if the text lost their marker. */
        fun getOpenImageNames(): Set<String> =
            synchronized(openModels) {
                openModels.flatMapTo(HashSet()) { note -> note.images.value.map { it.localName } }
            }
    }
}
