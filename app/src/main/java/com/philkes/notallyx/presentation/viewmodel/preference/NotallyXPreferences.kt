package com.philkes.notallyx.presentation.viewmodel.preference

import android.content.Context
import android.content.ContextWrapper
import android.net.Uri
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.preference.PreferenceManager
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.philkes.notallyx.R
import com.philkes.notallyx.data.model.BaseNote
import com.philkes.notallyx.data.model.Type
import com.philkes.notallyx.presentation.view.note.MAX_TOC_DEPTH
import com.philkes.notallyx.presentation.view.note.NoteStyle
import com.philkes.notallyx.presentation.viewmodel.preference.Constants.PASSWORD_EMPTY
import com.philkes.notallyx.utils.backup.drive.DriveProblem
import com.philkes.notallyx.utils.backup.drive.DriveSchedule
import com.philkes.notallyx.utils.backup.importPreferences
import com.philkes.notallyx.utils.getExternalBackupsDirectory
import com.philkes.notallyx.utils.toCamelCase
import org.json.JSONArray
import org.json.JSONObject

class NotallyXPreferences private constructor(private val context: ContextWrapper) {

    private val preferences = PreferenceManager.getDefaultSharedPreferences(context)

    private val encryptedPreferences by lazy {
        EncryptedSharedPreferences.create(
            context,
            "secret_shared_prefs",
            MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    val theme = createEnumPreference(preferences, "theme", Theme.FOLLOW_SYSTEM, R.string.theme)
    val useDynamicColors = BooleanPreference("useDynamicColors", preferences, false)
    val textSizeNoteEditor =
        FloatPreference(
            "textSizeNoteEditor",
            preferences,
            16f,
            12f,
            32f,
            R.string.text_size_note_editor,
        )
    val textSizeOverview =
        FloatPreference("textSizeOverview", preferences, 16f, 12f, 32f, R.string.text_size_overview)
    val newNotesUseMarkdown =
        BooleanPreference("widgetMarkdown", preferences, true, R.string.new_notes_use_markdown)
    val linedNotes = BooleanPreference("linedNotes", preferences, false, R.string.lined_notes)

    /** The style of every Markdown note without one of its own, see [setNoteStyle]. */
    val noteStyle =
        createEnumPreference(
            preferences,
            "noteStyle",
            NoteStyle.STANDARD,
            R.string.note_style_default,
        )

    fun getNoteStyle(noteId: Long): NoteStyle {
        val name = preferences.getString("noteStyle:$noteId", null)
        return NoteStyle.entries.find { it.name == name } ?: noteStyle.value
    }

    /** A note that is set to the default style also follows later changes of it. */
    fun setNoteStyle(noteId: Long, style: NoteStyle) {
        preferences.edit {
            if (style == noteStyle.value) remove("noteStyle:$noteId")
            else putString("noteStyle:$noteId", style.name)
        }
    }

    // Notes in the legacy opt-in set already used two levels, now the default for every note.
    fun getMarkdownTocDepth(noteId: Long): Int =
        preferences.getInt("markdownTocDepth:$noteId", DEFAULT_TOC_DEPTH).coerceIn(0, MAX_TOC_DEPTH)

    fun setMarkdownTocDepth(noteId: Long, depth: Int) {
        require(depth in 0..MAX_TOC_DEPTH)
        preferences.edit { putInt("markdownTocDepth:$noteId", depth) }
    }

    fun chaptersEnabled(id: Long) = preferences.getBoolean("markdownChapters:$id", true)

    fun floatingTocEnabled(id: Long) = preferences.getBoolean("markdownFloatingToc:$id", true)

    fun resetMarkdownNavigation(ids: List<Long>) {
        preferences.edit(commit = true) {
            ids.forEach { id ->
                remove("markdownTocDepth:$id")
                remove("markdownChapters:$id")
                remove("markdownFloatingToc:$id")
            }
        }
    }

    fun setChapterOptions(id: Long, folding: Boolean, floating: Boolean) {
        preferences.edit {
            putBoolean("markdownChapters:$id", folding)
            putBoolean("markdownFloatingToc:$id", floating)
            if (!folding) remove("markdownFolded:$id")
        }
    }

    /** Offsets only apply to the revision they were recorded on. Never store note text here. */
    fun foldedChapters(id: Long, revision: Int): Set<Int> {
        if (!chaptersEnabled(id) || preferences.getInt("markdownRevision:$id", 0) != revision)
            return emptySet()
        return preferences.getStringSet("markdownFolded:$id", null).orEmpty().mapNotNullTo(
            mutableSetOf()
        ) {
            it.toIntOrNull()
        }
    }

    fun setFoldedChapters(id: Long, revision: Int, folded: Set<Int>) {
        preferences.edit {
            putInt("markdownRevision:$id", revision)
            putStringSet("markdownFolded:$id", folded.mapTo(mutableSetOf()) { it.toString() })
        }
    }

    /** Height of blank lines in rendered Markdown, in percent of a regular text line. */
    val markdownBlankLineHeight =
        IntPreference(
            "markdownBlankLineHeight",
            preferences,
            50,
            0,
            100,
            R.string.markdown_blank_line_height,
        )
    val dateFormatOverview =
        createEnumPreference(
            preferences,
            "dateFormatOverview",
            DateFormat.DD_MM_YY_GER,
            R.string.date_format_overview,
        )
    val timeFormatOverview =
        createEnumPreference(
            preferences,
            "timeFormatOverview",
            TimeFormat.NONE,
            R.string.time_format_overview,
        )
    val dateFormatNoteView =
        createEnumPreference(
            preferences,
            "dateFormatNoteView",
            DateFormat.DD_MM_YY_GER,
            R.string.date_format_note_view,
        )
    val timeFormatNoteView =
        createEnumPreference(
            preferences,
            "timeFormatNoteView",
            TimeFormat.TWENTY_FOUR_H,
            R.string.time_format_note_view,
        )

    val notesView = createEnumPreference(preferences, "view", NotesView.LIST, R.string.view)
    val compactNotes =
        BooleanPreference("compactNotesOverview", preferences, false, R.string.notes_layout_compact)
    val notesSorting = NotesSortPreference(preferences)
    val startView =
        StringPreference("startView", preferences, START_VIEW_DEFAULT, R.string.start_view)
    val listItemSorting =
        createEnumPreference(
            preferences,
            "listItemSorting",
            ListItemSort.AUTO_SORT_BY_CHECKED,
            R.string.list_item_auto_sort,
        )

    val defaultListNoteViewMode =
        createEnumPreference(
            preferences,
            "defaultListNoteViewMode",
            DefaultListNoteViewMode.LAST_USED,
            R.string.default_list_note_view_mode,
        )

    val maxItems =
        IntPreference(
            "maxItemsToDisplayInList.v1",
            preferences,
            4,
            0,
            10,
            R.string.max_items_to_display,
        )
    val maxLines =
        IntPreference(
            "maxLinesToDisplayInNote.v1",
            preferences,
            8,
            0,
            10,
            R.string.max_lines_to_display,
        )
    val maxTitle =
        IntPreference(
            "maxLinesToDisplayInTitle",
            preferences,
            1,
            1,
            10,
            R.string.max_lines_to_display_title,
        )
    val labelsHidden = StringSetPreference("labelsHiddenInNavigation", preferences, setOf())
    val labelTagsHiddenInOverview =
        BooleanPreference(
            "labelsHiddenInOverview",
            preferences,
            false,
            R.string.labels_hidden_in_overview_title,
        )
    val imagesHiddenInOverview =
        BooleanPreference(
            "imagesHiddenInOverview",
            preferences,
            false,
            R.string.images_hidden_in_overview_title,
        )
    val alwaysShowSearchBar =
        BooleanPreference(
            "alwaysShowSearchBar",
            preferences,
            false,
            R.string.always_show_search_bar,
        )
    val maxLabels =
        IntPreference(
            "maxLabelsInNavigation",
            preferences,
            5,
            0,
            200,
            R.string.max_labels_to_display,
        )

    val backupsFolder =
        StringPreference(
            "autoBackup",
            preferences,
            try {
                context.getExternalBackupsDirectory().toUri().toString()
            } catch (_: Exception) {
                EMPTY_PATH
            },
            R.string.auto_backups_folder,
        )
    val backupOnSave =
        BooleanPreference("backupOnSave", preferences, false, R.string.auto_backup_on_save)
    val periodicBackups = PeriodicBackupsPreference(preferences)
    val periodicBackupLastExecution =
        LongPreference("periodicBackupLastExecution", preferences, -1L)
    val autoRemoveDeletedNotesAfterDays =
        IntPreference(
            "autoRemoveDeletedNotesAfterDays",
            preferences,
            0,
            0,
            3650,
            R.string.auto_remove_deleted_notes,
        )

    val backupPassword by lazy {
        StringPreference(
            "backupPassword",
            encryptedPreferences,
            PASSWORD_EMPTY,
            R.string.backup_password,
        )
    }

    /** Email of the connected Google account, empty if there is none. */
    val driveAccount = StringPreference("driveAccount", preferences, "")
    val driveSchedule =
        createEnumPreference(
            preferences,
            "driveSchedule",
            DriveSchedule.PERIODIC,
            R.string.drive_schedule,
        )
    val drivePeriodInDays =
        IntPreference("drivePeriodInDays", preferences, 1, 1, 31, R.string.drive_period_days)
    val driveMaxBackups =
        IntPreference("driveMaxBackups", preferences, 10, 1, 50, R.string.max_backups)
    val driveWifiOnly =
        BooleanPreference("driveWifiOnly", preferences, false, R.string.drive_wifi_only)
    /** The user agreed to unencrypted backups while no backup password is set. */
    val driveWithoutPassword = BooleanPreference("driveWithoutPassword", preferences, false)
    val driveLastBackup = LongPreference("driveLastBackup", preferences, -1L)
    val driveProblem = createEnumPreference(preferences, "driveProblem", DriveProblem.NONE)
    /** Hash of the notes in the last backup, to skip backups without changes. */
    val driveFingerprint = StringPreference("driveFingerprint", preferences, "")
    val driveInstallation = StringPreference("driveInstallation", preferences, "")

    val autoSaveAfterIdleTime =
        IntPreference(
            "autoSaveAfterIdleTime",
            preferences,
            5,
            -1,
            60 * 60 * 5,
            R.string.auto_save_after_idle_time,
        )

    val biometricLock =
        createEnumPreference(
            preferences,
            "biometricLock",
            BiometricLock.DISABLED,
            R.string.biometric_lock,
        )

    val biometricLockEncryptsDb = BooleanPreference("biometricLockEncryptsDb", preferences, false)

    val iv = ByteArrayPreference("encryption_iv", preferences, null)
    val databaseEncryptionKey =
        EncryptedPassphrasePreference("database_encryption_key", preferences, ByteArray(0))
    val fallbackDatabaseEncryptionKey by lazy {
        ByteArrayPreference("fallback_database_encryption_key", encryptedPreferences, ByteArray(0))
    }
    val secureFlag =
        BooleanPreference("secureFlag", preferences, false, R.string.disallow_screenshots)

    val adbAccess = BooleanPreference("adbAccess", preferences, false, R.string.adb_access)

    val dataInPublicFolder =
        BooleanPreference("dataOnExternalStorage", preferences, false, R.string.data_in_public)

    val editNoteActivityTopActions =
        createEnumListPreference(
            preferences,
            "editNoteActivityTopActions",
            DEFAULT_EDIT_NOTE_TOP_ACTIONS,
        )

    val editNoteActivityBottomAction: EnumPreference<EditAction> =
        createEnumPreference(
            preferences,
            "editNoteActivityBottomAction",
            DEFAULT_EDIT_NOTE_BOTTOM_ACTION,
        )

    fun getSafeEditNoteActivityTopActions(): List<EditAction> {
        return editNoteActivityTopActions.value.let { actions ->
            if (actions.size != 3) {
                editNoteActivityTopActions.save(DEFAULT_EDIT_NOTE_TOP_ACTIONS)
                DEFAULT_EDIT_NOTE_TOP_ACTIONS
            } else {
                actions
            }
        }
    }

    /**
     * Tracks app-internal data schema/migration steps. 0 = initial state, no migrations run yet See
     * [DataSchemaMigrations.kt]
     */
    val dataSchemaId = IntPreference("dataSchemaId", preferences, 0, 0, Integer.MAX_VALUE)

    val defaultNoteColor = StringPreference("defaultNoteColor", preferences, BaseNote.COLOR_DEFAULT)

    fun setDataSchemaId(value: Int) {
        preferences.edit(true) { putInt(dataSchemaId.key, value) }
        dataSchemaId.refresh()
    }

    fun getWidgetData(id: Int) = preferences.getLong("widget:$id", 0)

    fun getWidgetNoteType(id: Int) =
        preferences.getString("widgetNoteType:$id", null)?.let { Type.valueOf(it) }

    fun deleteWidget(id: Int) {
        preferences.edit(true) {
            remove("widget:$id")
            remove("widgetNoteType:$id")
        }
    }

    fun updateWidget(id: Int, noteId: Long, noteType: Type) {
        preferences.edit(true) {
            putLong("widget:$id", noteId)
            putString("widgetNoteType:$id", noteType.name)
            commit()
        }
    }

    /** Note shown by a 1x1 note shortcut widget, 0 if none is chosen yet. */
    fun getNoteShortcutWidget(id: Int) = preferences.getLong("noteShortcutWidget:$id", 0)

    fun setNoteShortcutWidget(id: Int, noteId: Long) {
        preferences.edit(true) { putLong("noteShortcutWidget:$id", noteId) }
    }

    fun deleteNoteShortcutWidget(id: Int) {
        preferences.edit(true) { remove("noteShortcutWidget:$id") }
    }

    fun getUpdatableWidgets(noteIds: LongArray? = null): List<Pair<Int, Long>> {
        val updatableWidgets = ArrayList<Pair<Int, Long>>()
        val pairs = preferences.all
        pairs.keys.forEach { key ->
            val token = "widget:"
            if (key.startsWith(token)) {
                val end = key.substringAfter(token)
                val id = end.toIntOrNull()
                if (id != null) {
                    val value = pairs[key] as? Long
                    if (value != null) {
                        if (noteIds == null || noteIds.contains(value)) {
                            updatableWidgets.add(Pair(id, value))
                        }
                    }
                }
            }
        }
        return updatableWidgets
    }

    fun showDateCreated(): Boolean {
        return dateFormatNoteView.value != DateFormat.NONE ||
            timeFormatNoteView.value != TimeFormat.NONE
    }

    private val importExportIgnored
        get() =
            setOf(
                biometricLock.key,
                biometricLockEncryptsDb.key,
                iv.key,
                databaseEncryptionKey.key,
                dataInPublicFolder.key,
                adbAccess.key,
                driveAccount.key,
                driveWithoutPassword.key,
                driveLastBackup.key,
                driveProblem.key,
                driveFingerprint.key,
                driveInstallation.key,
            )

    fun toJsonString(): String {
        val jsonObject = JSONObject()
        for ((key, value) in preferences.all) {
            if (key in importExportIgnored) {
                continue
            }
            when (value) {
                is Collection<*> -> jsonObject.put(key, JSONArray(value))
                is Enum<*> -> jsonObject.put(key, value.name.toCamelCase())
                else -> jsonObject.put(key, value)
            }
        }
        return jsonObject.toString(4)
    }

    fun import(context: Context, uri: Uri) =
        context.importPreferences(uri, preferences.edit(), importExportIgnored).also { reload() }

    fun reset() {
        preferences.edit().clear().commit()
        try {
            encryptedPreferences.edit().clear().apply()
        } catch (_: Exception) {}
        backupsFolder.refresh()
        dataInPublicFolder.refresh()
        theme.refresh()
        reload()
        startView.refresh()
    }

    val isLockEnabled: Boolean
        get() = biometricLock.value == BiometricLock.ENABLED

    fun isDefaultOrEmptyBackupFolder(value: String) =
        value == EMPTY_PATH || value == backupsFolder.defaultValue

    private fun reload() {
        setOf(
                backupsFolder,
                textSizeNoteEditor,
                textSizeOverview,
                newNotesUseMarkdown,
                linedNotes,
                noteStyle,
                markdownBlankLineHeight,
                dateFormatOverview,
                timeFormatOverview,
                dateFormatNoteView,
                timeFormatNoteView,
                notesView,
                compactNotes,
                notesSorting,
                listItemSorting,
                maxItems,
                maxLines,
                maxTitle,
                secureFlag,
                adbAccess,
                labelsHidden,
                labelTagsHiddenInOverview,
                maxLabels,
                periodicBackups,
                backupPassword,
                backupOnSave,
                driveAccount,
                driveSchedule,
                drivePeriodInDays,
                driveMaxBackups,
                driveWifiOnly,
                driveWithoutPassword,
                driveLastBackup,
                driveProblem,
                driveFingerprint,
                driveInstallation,
                autoSaveAfterIdleTime,
                imagesHiddenInOverview,
                autoRemoveDeletedNotesAfterDays,
                editNoteActivityTopActions,
                editNoteActivityBottomAction,
                defaultNoteColor,
                defaultListNoteViewMode,
                alwaysShowSearchBar,
                biometricLock,
                biometricLockEncryptsDb,
            )
            .forEach { it.refresh() }
    }

    companion object {
        private const val TAG = "NotallyXPreferences"
        const val DEFAULT_TOC_DEPTH = 2
        const val EMPTY_PATH = "emptyPath"
        const val START_VIEW_DEFAULT = ""
        const val START_VIEW_UNLABELED = "com.philkes.notallyx.startview.UNLABELED"

        val DEFAULT_EDIT_NOTE_TOP_ACTIONS =
            listOf(EditAction.SEARCH, EditAction.REMINDERS, EditAction.PIN)
        val DEFAULT_EDIT_NOTE_BOTTOM_ACTION = EditAction.TOGGLE_VIEW_MODE

        @Volatile private var instance: NotallyXPreferences? = null

        fun getInstance(context: ContextWrapper): NotallyXPreferences {
            return instance
                ?: synchronized(this) {
                    val instance = NotallyXPreferences(context)
                    Companion.instance = instance
                    return instance
                }
        }

        fun clearInstance() {
            synchronized(this) { instance = null }
        }
    }
}

val NotallyXPreferences.autoSortByCheckedEnabled
    get() = listItemSorting.value.isAutoSortChecked

/** Height of blank lines in rendered Markdown relative to a regular text line. */
val NotallyXPreferences.markdownBlankLineScale: Float
    get() = markdownBlankLineHeight.value / 100f
