package com.philkes.notallyx.presentation.widget

import android.app.Application
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import com.philkes.notallyx.NotallyXApplication
import com.philkes.notallyx.R
import com.philkes.notallyx.data.NotallyDatabase
import com.philkes.notallyx.data.dao.WidgetNoteHeader
import com.philkes.notallyx.data.model.BaseNote
import com.philkes.notallyx.data.model.ListItem
import com.philkes.notallyx.data.model.NoteFormat
import com.philkes.notallyx.data.model.Type
import com.philkes.notallyx.presentation.activity.ConfigureWidgetActivity
import com.philkes.notallyx.presentation.activity.main.MainActivity
import com.philkes.notallyx.presentation.activity.note.EditActivity.Companion.EXTRA_SELECTED_BASE_NOTE
import com.philkes.notallyx.presentation.activity.note.EditListActivity
import com.philkes.notallyx.presentation.activity.note.EditNoteActivity
import com.philkes.notallyx.presentation.dp
import com.philkes.notallyx.presentation.extractColor
import com.philkes.notallyx.presentation.getContrastFontColor
import com.philkes.notallyx.presentation.view.note.markdownChapters
import com.philkes.notallyx.presentation.view.note.markdownHeadings
import com.philkes.notallyx.presentation.view.note.renderedBody
import com.philkes.notallyx.presentation.view.note.revealedAt
import com.philkes.notallyx.presentation.view.note.tableOfContents
import com.philkes.notallyx.presentation.viewmodel.preference.NotallyXPreferences
import com.philkes.notallyx.presentation.viewmodel.preference.Theme
import com.philkes.notallyx.presentation.viewmodel.preference.displayTitleSize
import com.philkes.notallyx.presentation.viewmodel.preference.markdownBlankLineScale
import com.philkes.notallyx.utils.audio.AudioRecordService
import com.philkes.notallyx.utils.embedIntentExtras
import com.philkes.notallyx.utils.getOpenNoteIntent
import com.philkes.notallyx.utils.isSystemInDarkMode
import com.philkes.notallyx.utils.log
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WidgetProvider : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_BOOT_COMPLETED -> {
                val app = context.applicationContext as NotallyXApplication
                val preferences = NotallyXPreferences.getInstance(app)
                NoteShortcutWidgetProvider.updateWidgets(
                    app,
                    null,
                    preferences.isLockEnabled && app.locked.value,
                )
                NewNoteWidgetProvider.updateWidgets(app)
                // Every widget, also those without a note: Android dropped their views, and only a
                // rendered "Select note" can be tapped to pick one
                val ids =
                    AppWidgetManager.getInstance(app)
                        .getAppWidgetIds(ComponentName(app, WidgetProvider::class.java))
                renderAwaitingCompletion(app, ids.map { id -> id to preferences.getWidgetData(id) })
            }
            ACTION_NOTES_MODIFIED,
            Intent.ACTION_LOCALE_CHANGED -> {
                val app = context.applicationContext as NotallyXApplication
                val preferences = NotallyXPreferences.getInstance(app)
                val noteIds = intent.getLongArrayExtra(EXTRA_MODIFIED_NOTES)
                // A language change or a bulk edit affects every widget, not just a few notes
                if (
                    noteIds == null &&
                        (intent.action == Intent.ACTION_LOCALE_CHANGED ||
                            intent.getBooleanExtra(EXTRA_ALL_NOTES_MODIFIED, false))
                ) {
                    updateWidgets(
                        context,
                        locked = preferences.isLockEnabled && app.locked.value,
                    )
                } else if (noteIds != null) {
                    updateWidgets(
                        context,
                        noteIds,
                        locked = preferences.isLockEnabled && app.locked.value,
                    )
                }
            }
            ACTION_OPEN_NOTE -> openActivity(context, intent, EditNoteActivity::class.java)
            ACTION_OPEN_LIST -> openActivity(context, intent, EditListActivity::class.java)
            ACTION_CHECKED_CHANGED -> checkChanged(intent, context)
            ACTION_ADD_ITEM,
            ACTION_EDIT_ITEM,
            ACTION_DELETE_ITEM -> openListItemDialog(context, intent)
            ACTION_SELECT_NOTE -> openActivity(context, intent, ConfigureWidgetActivity::class.java)
            ACTION_TOGGLE_NOTE_CHOICES,
            ACTION_PICK_WIDGET_NOTE -> handleNotePicker(context, intent)
            ACTION_SHOW_SECTION,
            ACTION_FOLD_CHAPTER -> navigateChapters(context, intent)
            ACTION_OPEN_LINK -> openLink(context, intent)
        }
    }

    private fun navigateChapters(context: Context, intent: Intent) {
        val app = context.applicationContext as NotallyXApplication
        val prefs = NotallyXPreferences.getInstance(app)
        val id = intent.getLongExtra(EXTRA_SELECTED_BASE_NOTE, 0)
        val toggle = intent.action == ACTION_FOLD_CHAPTER
        val section = intent.getIntExtra(EXTRA_POSITION, -1)
        if (!toggle && (section < 0 || !prefs.chaptersEnabled(id))) {
            showSection(context, intent)
            return
        }
        val pending = goAsync()
        MainScope().launch {
            try {
                if (prefs.isLockEnabled && app.locked.value) return@launch
                applyChapterChange(app, intent)
                if (!toggle) showSection(context, intent) else sendBroadcast(app, longArrayOf(id))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                app.log(TAG, throwable = e)
            } finally {
                pending.finish()
            }
        }
    }

    internal suspend fun applyChapterChange(app: NotallyXApplication, intent: Intent) {
        val prefs = NotallyXPreferences.getInstance(app)
        val id = intent.getLongExtra(EXTRA_SELECTED_BASE_NOTE, 0)
        val position = intent.getIntExtra(EXTRA_POSITION, -1)
        val toggle = intent.action == ACTION_FOLD_CHAPTER
        val (revision, chapters, offset) =
            withContext(Dispatchers.IO) {
                val note =
                    NotallyDatabase.getDatabase(app).value?.getBaseNoteDao()?.get(id)
                        ?: return@withContext null
                if (note.format != NoteFormat.MARKDOWN) return@withContext null
                val revision = note.body.hashCode()
                if (toggle && revision != intent.getIntExtra(EXTRA_REVISION, 0))
                    return@withContext null
                val text = note.renderedBody(prefs.markdownBlankLineScale)
                val headings = text.markdownHeadings()
                val offset =
                    if (toggle) position
                    else
                        headings
                            .tableOfContents(prefs.getMarkdownTocDepth(id))
                            .getOrNull(position)
                            ?.heading
                            ?.start ?: return@withContext null
                Triple(revision, text.markdownChapters(headings), offset)
            } ?: return
        if (!prefs.chaptersEnabled(id) || (prefs.isLockEnabled && app.locked.value)) return
        val folded = prefs.foldedChapters(id, revision)
        val next =
            when {
                !toggle -> chapters.revealedAt(offset, folded, includeHeading = true)
                chapters.none { it.start == offset } -> return
                intent.getBooleanExtra(EXTRA_COLLAPSE, false) -> folded + offset
                else -> folded - offset
            }
        if (next != folded) prefs.setFoldedChapters(id, revision, next)
    }

    /** Shows a text note from a table of contents entry on, in every widget showing the note. */
    private fun showSection(context: Context, intent: Intent) {
        val app = context.applicationContext as NotallyXApplication
        val preferences = NotallyXPreferences.getInstance(app)
        val noteId = intent.getLongExtra(EXTRA_SELECTED_BASE_NOTE, 0)
        val section = intent.getIntExtra(EXTRA_POSITION, -1)
        val manager = AppWidgetManager.getInstance(context)
        preferences.getUpdatableWidgets(longArrayOf(noteId)).forEach { (id, _) ->
            if (section < 0) widgetSections.remove(id) else widgetSections[id] = noteId to section
            updateWidget(app, manager, id, noteId, preferences.isLockEnabled && app.locked.value)
        }
    }

    private fun openLink(context: Context, intent: Intent) {
        val url = intent.getStringExtra(EXTRA_URL) ?: return
        context.startActivity(WidgetLinkActivity.intent(context, url))
    }

    private fun handleNotePicker(context: Context, intent: Intent) {
        val app = context.applicationContext as NotallyXApplication
        val preferences = NotallyXPreferences.getInstance(app)
        val widgetId = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
        val currentNote = preferences.getWidgetData(widgetId)
        if (currentNote == 0L || (preferences.isLockEnabled && app.locked.value)) return
        if (
            intent.action == ACTION_PICK_WIDGET_NOTE &&
                intent.getLongExtra(EXTRA_PICKER_NOTE, 0) != currentNote
        )
            return

        val pendingResult = goAsync()
        MainScope().launch {
            try {
                val noteId =
                    if (intent.action == ACTION_PICK_WIDGET_NOTE) {
                        val choice = intent.getLongExtra(EXTRA_SELECTED_BASE_NOTE, 0)
                        val type =
                            NotallyDatabase.getDatabase(app)
                                .value
                                ?.getBaseNoteDao()
                                ?.getWidgetNoteChoiceType(choice)
                        if (
                            preferences.getWidgetData(widgetId) != currentNote ||
                                (preferences.isLockEnabled && app.locked.value)
                        )
                            return@launch
                        openNotePickers.remove(widgetId)
                        if (type == null) currentNote
                        else {
                            if (choice != currentNote)
                                preferences.updateWidget(widgetId, choice, type)
                            choice
                        }
                    } else {
                        if (intent.getBooleanExtra(EXTRA_OPEN_NOTE_PICKER, false)) {
                            openNotePickers[widgetId] = currentNote
                        } else {
                            openNotePickers.remove(widgetId)
                        }
                        currentNote
                    }
                renderWidget(app, AppWidgetManager.getInstance(app), widgetId, noteId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                app.log(TAG, throwable = e)
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun checkChanged(intent: Intent, context: Context) {
        val app = context.applicationContext as NotallyXApplication
        val noteId = intent.getLongExtra(EXTRA_SELECTED_BASE_NOTE, 0)
        val pendingResult = goAsync()
        MainScope().launch {
            var saved = false
            try {
                saved = withContext(Dispatchers.IO) { applyCheckChange(app, intent) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                app.log(TAG, throwable = e)
            } finally {
                // A stale row may already look checked in the launcher.
                if (!saved) sendBroadcast(app, longArrayOf(noteId))
                pendingResult.finish()
            }
        }
    }

    internal suspend fun applyCheckChange(app: NotallyXApplication, intent: Intent): Boolean {
        val noteId = intent.getLongExtra(EXTRA_SELECTED_BASE_NOTE, 0)
        val position = intent.getIntExtra(EXTRA_POSITION, -1)
        val expectedId = intent.getStringExtra(EXTRA_ITEM_ID) ?: return false
        val checked =
            if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                    intent.hasExtra(RemoteViews.EXTRA_CHECKED)
            ) {
                intent.getBooleanExtra(RemoteViews.EXTRA_CHECKED, false)
            } else intent.getBooleanExtra(EXTRA_TARGET_CHECKED, false)
        return app.editWidgetList(noteId) { items ->
            WidgetListEdits.setChecked(items, position, expectedId, checked)
        }
    }

    private fun openListItemDialog(context: Context, intent: Intent) {
        val noteId = intent.getLongExtra(EXTRA_SELECTED_BASE_NOTE, 0)
        val position = intent.getIntExtra(EXTRA_POSITION, -1)
        val body = intent.getStringExtra(EXTRA_ITEM_BODY).orEmpty()
        context.startActivity(
            when (intent.action) {
                ACTION_EDIT_ITEM ->
                    WidgetListItemActivity.editIntent(context, noteId, position, body)
                ACTION_DELETE_ITEM ->
                    WidgetListItemActivity.deleteIntent(context, noteId, position, body)
                else -> WidgetListItemActivity.addIntent(context, noteId)
            }
        )
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val app = context.applicationContext as Application
        val preferences = NotallyXPreferences.getInstance(app)

        appWidgetIds.forEach { id ->
            pendingRenders.remove(id)?.cancel()
            lastDisplayed.remove(id)
            widgetSections.remove(id)
            openNotePickers.remove(id)
            preferences.deleteWidget(id)
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray,
    ) {
        val app = context.applicationContext as NotallyXApplication
        val preferences = NotallyXPreferences.getInstance(app)

        // After an app update, a reboot or a launcher restart Android shows the initial layout
        // ("Select note") until this update arrives. The process may have been started just for
        // this broadcast and is frozen or killed once it returns, so finish rendering first.
        renderAwaitingCompletion(
            app,
            appWidgetIds.map { id -> id to preferences.getWidgetData(id) },
        )
    }

    private fun renderAwaitingCompletion(
        app: NotallyXApplication,
        widgets: List<Pair<Int, Long>>,
    ) {
        val preferences = NotallyXPreferences.getInstance(app)
        val manager = AppWidgetManager.getInstance(app)
        val pending = goAsync()
        MainScope().launch {
            try {
                // One job per widget: a newer render cancels only the job of its own widget
                coroutineScope {
                    widgets.forEach { (id, noteId) ->
                        launch {
                            try {
                                renderWidget(
                                    app,
                                    manager,
                                    id,
                                    noteId,
                                    locked = preferences.isLockEnabled && app.locked.value,
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                withContext(Dispatchers.IO) { app.log(TAG, throwable = e) }
                            }
                        }
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {

        // Accessed on the main thread. A slower read must never replace a newer selection or lock.
        private val pendingRenders = mutableMapOf<Int, Job>()
        private val lastDisplayed = mutableMapOf<Int, Pair<Long, Int>>()
        private val openNotePickers = ConcurrentHashMap<Int, Long>()
        /** Table of contents entry each widget starts its note at, with the note it belongs to. */
        private val widgetSections = ConcurrentHashMap<Int, Pair<Long, Int>>()

        fun updateWidgets(context: Context, noteIds: LongArray? = null, locked: Boolean) {
            val app = context.applicationContext as Application
            val preferences = NotallyXPreferences.getInstance(app)

            val manager = AppWidgetManager.getInstance(context)
            NoteShortcutWidgetProvider.updateWidgets(app, noteIds, locked)
            NewNoteWidgetProvider.updateWidgets(app)
            val updatableWidgets =
                if (noteIds == null) {
                    // Every widget, also those without a note. Android may have dropped their views
                    // after an update, and Samsung does not reliably deliver the broadcasts to
                    // redraw them, so this runs on each app start too, see NotallyXApplication.
                    manager.getAppWidgetIds(ComponentName(app, WidgetProvider::class.java)).map { id
                        ->
                        id to preferences.getWidgetData(id)
                    }
                } else {
                    preferences.getUpdatableWidgets().filter { (id, noteId) ->
                        noteId in noteIds || openNotePickers.containsKey(id)
                    }
                }

            updatableWidgets.forEach { (id, noteId) ->
                updateWidget(
                    app,
                    manager,
                    id,
                    noteId,
                    locked = locked,
                )
            }
        }

        fun updateWidget(
            context: ContextWrapper,
            manager: AppWidgetManager,
            id: Int,
            noteId: Long,
            locked: Boolean = false,
        ) {
            MainScope().launch {
                try {
                    renderWidget(context, manager, id, noteId, locked)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    withContext(Dispatchers.IO) { context.log(TAG, throwable = e) }
                }
            }
        }

        private suspend fun renderWidget(
            context: ContextWrapper,
            manager: AppWidgetManager,
            id: Int,
            noteId: Long,
            locked: Boolean = false,
        ) {
            val app = context.applicationContext as NotallyXApplication
            val preferences = NotallyXPreferences.getInstance(app)
            if (preferences.getWidgetData(id) != noteId) return
            val database = NotallyDatabase.getDatabase(context).value ?: return
            val section = widgetSections[id]?.takeIf { it.first == noteId }?.second ?: -1
            if (section < 0) widgetSections.remove(id)
            val pickerOpen = openNotePickers[id] == noteId
            val hideContent = locked || (preferences.isLockEnabled && app.locked.value)
            val job = currentCoroutineContext().job
            pendingRenders.put(id, job)?.cancel()
            val (header, inline) =
                try {
                    withContext(Dispatchers.IO) {
                        val dao = database.getBaseNoteDao()
                        if (
                            Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                                hideContent ||
                                pickerOpen
                        ) {
                            dao.getWidgetNoteHeader(noteId) to null
                        } else {
                            val note = dao.get(noteId) ?: return@withContext null to null
                            ensureActive()
                            val header = WidgetNoteHeader(note.title, note.color, note.type)
                            header to WidgetFactory(app, noteId, section).inlineWidget(note)
                        }
                    }
                } finally {
                    pendingRenders.remove(id, job)
                }
            if (preferences.getWidgetData(id) != noteId) return
            if (header == null) {
                preferences.deleteWidget(id)
            }
            if (header == null || openNotePickers[id] != noteId) openNotePickers.remove(id)
            if (!hideContent && !(preferences.isLockEnabled && app.locked.value)) {
                val showNoteChoices = openNotePickers.containsKey(id)
                val showBody = header != null && !showNoteChoices
                val position = noteId to section
                val changedSection = lastDisplayed[id]?.let { it != position } ?: (section >= 0)
                val selectNote =
                    PendingIntent.getActivity(
                        context,
                        id,
                        createIntent(context, ConfigureWidgetActivity::class.java, noteId, id),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                // Give the service its own root override. Otherwise Android may recycle the
                // ListView and keep an old service connection after switching adapter types.
                val widget =
                    when {
                        inline != null -> inline
                        showBody && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                            RemoteViews(context.packageName, R.layout.widget, R.id.Layout)
                        else -> RemoteViews(context.packageName, R.layout.widget)
                    }
                widget.apply {
                    if (showBody && inline == null) {
                        val intent = Intent(context, WidgetService::class.java)
                        intent.putExtra(EXTRA_SELECTED_BASE_NOTE, noteId)
                        intent.putExtra(WidgetService.EXTRA_SECTION, section)
                        intent.embedIntentExtras()
                        setRemoteAdapter(R.id.ListView, intent)
                    }
                    if (inline != null && changedSection) {
                        setScrollPosition(R.id.ListView, 0)
                    }
                    setViewVisibility(R.id.ListView, if (showBody) View.VISIBLE else View.GONE)
                    if (showBody) setEmptyView(R.id.ListView, R.id.WidgetEmptyBody)
                    setViewVisibility(
                        R.id.Empty,
                        if (header == null) View.VISIBLE else View.GONE,
                    )
                    setOnClickPendingIntent(R.id.Empty, selectNote)
                    setPendingIntentTemplate(
                        R.id.ListView,
                        Intent(context, WidgetProvider::class.java)
                            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
                            .asPendingIntent(context, id),
                    )

                    val (backgroundColor, controlsColor) =
                        context.extractWidgetColors(
                            header?.color ?: BaseNote.COLOR_DEFAULT,
                            preferences,
                        )
                    setInt(R.id.Layout, "setBackgroundColor", backgroundColor)
                    roundWidgetCorners()
                    setTextColor(R.id.WidgetTitle, controlsColor)
                    setInt(R.id.ChangeNote, "setColorFilter", controlsColor)
                    setInt(R.id.WidgetNewNote, "setColorFilter", controlsColor)
                    setOnClickPendingIntent(
                        R.id.WidgetNewNote,
                        context.getWidgetNewNotePendingIntent(),
                    )
                    setInt(R.id.WidgetVoice, "setColorFilter", controlsColor)
                    setInt(R.id.WidgetDiscardRecording, "setColorFilter", controlsColor)
                    setTextColor(R.id.WidgetRecordingTimer, controlsColor)
                    setInt(R.id.WidgetOpenApp, "setColorFilter", controlsColor)
                    setOnClickPendingIntent(
                        R.id.WidgetOpenApp,
                        context.getWidgetOpenAppPendingIntent(),
                    )
                    if (header != null) {
                        // The body opens the note alone so that Back returns to the home
                        // screen, the title switches the shown note
                        setOnClickPendingIntent(
                            R.id.Layout,
                            context.getWidgetOpenNotePendingIntent(noteId, header.type),
                        )
                        setTextViewText(R.id.WidgetTitle, header.title)
                        setTextViewTextSize(
                            R.id.WidgetTitle,
                            TypedValue.COMPLEX_UNIT_SP,
                            preferences.textSizeNoteEditor.value.displayTitleSize,
                        )
                    } else {
                        setOnClickPendingIntent(R.id.Layout, selectNote)
                        setTextViewText(R.id.WidgetTitle, "")
                    }
                    setOnClickPendingIntent(R.id.ChangeNote, selectNote)
                    setNotePicker(
                        context,
                        id,
                        noteId.takeIf { header != null },
                        showNoteChoices,
                        controlsColor,
                    )
                    setRecordingControls(context, id, noteId.takeIf { header != null })
                }
                manager.updateAppWidget(id, widget)
                if (showBody) {
                    lastDisplayed[id] = position
                    if (inline == null) manager.notifyAppWidgetViewDataChanged(id, R.id.ListView)
                } else if (showNoteChoices) {
                    manager.notifyAppWidgetViewDataChanged(id, R.id.WidgetNoteChoices)
                }
            } else {
                openNotePickers.remove(id)
                val view =
                    RemoteViews(context.packageName, R.layout.widget_locked).apply {
                        roundWidgetCorners()
                        header?.let {
                            val lockedPendingIntent =
                                context.getWidgetOpenNotePendingIntent(noteId, it.type)
                            setOnClickPendingIntent(R.id.Layout, lockedPendingIntent)
                            setOnClickPendingIntent(R.id.Text, lockedPendingIntent)
                        }
                        setTextViewCompoundDrawablesRelative(
                            R.id.Text,
                            0,
                            R.drawable.lock_big,
                            0,
                            0,
                        )
                        val recording =
                            AudioRecordService.widgetRecording?.takeIf {
                                it.widgetId == id && !it.saving
                            }
                        setViewVisibility(
                            R.id.WidgetLockedStop,
                            if (recording == null) View.GONE else View.VISIBLE,
                        )
                        setOnClickPendingIntent(
                            R.id.WidgetLockedStop,
                            recording?.stopIntent(context),
                        )
                    }
                manager.updateAppWidget(id, view)
            }
        }

        internal fun RemoteViews.setNotePicker(
            context: Context,
            widgetId: Int,
            noteId: Long?,
            open: Boolean,
            textColor: Int,
        ) {
            setViewVisibility(
                R.id.WidgetNoteDropdown,
                if (noteId != null) View.VISIBLE else View.GONE,
            )
            setViewVisibility(R.id.WidgetNotePicker, if (open) View.VISIBLE else View.GONE)
            if (noteId == null) {
                setOnClickPendingIntent(R.id.WidgetTitleArea, null)
                return
            }
            setInt(R.id.WidgetNoteDropdown, "setColorFilter", textColor)
            // Title and arrow form one target since switching the note is the common action
            setContentDescription(
                R.id.WidgetTitleArea,
                context.getString(
                    if (open) R.string.widget_close_note_picker else R.string.widget_switch_note
                ),
            )
            val toggle =
                PendingIntent.getBroadcast(
                    context,
                    widgetId,
                    Intent(context, WidgetProvider::class.java)
                        .setAction(ACTION_TOGGLE_NOTE_CHOICES)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                        .putExtra(EXTRA_OPEN_NOTE_PICKER, !open)
                        .apply { embedIntentExtras() },
                    PendingIntent.FLAG_IMMUTABLE,
                )
            setOnClickPendingIntent(R.id.WidgetTitleArea, toggle)
            // A tap beside the notes closes the open picker and keeps the shown note
            setOnClickPendingIntent(R.id.WidgetNotePicker, toggle.takeIf { open })
            if (!open) return
            setTextColor(R.id.WidgetNotePickerTitle, textColor)
            val adapterIntent =
                Intent(context, WidgetService::class.java)
                    .setAction(WidgetService.ACTION_NOTE_CHOICES)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                    .apply { embedIntentExtras() }
            setRemoteAdapter(R.id.WidgetNoteChoices, adapterIntent)
            setEmptyView(R.id.WidgetNoteChoices, R.id.WidgetNoNotes)
            setTextColor(R.id.WidgetNoNotes, textColor)
            setPendingIntentTemplate(
                R.id.WidgetNoteChoices,
                PendingIntent.getBroadcast(
                    context,
                    widgetId,
                    Intent(context, WidgetProvider::class.java)
                        .setAction(ACTION_PICK_WIDGET_NOTE)
                        .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                        .putExtra(EXTRA_PICKER_NOTE, noteId)
                        .apply { embedIntentExtras() },
                    PendingIntent.FLAG_MUTABLE,
                ),
            )
        }

        internal fun RemoteViews.setRecordingControls(
            context: Context,
            widgetId: Int,
            noteId: Long?,
            session: AudioRecordService.WidgetRecording? = AudioRecordService.widgetRecording,
        ) {
            val ownSession = session?.takeIf { it.widgetId == widgetId }
            // While the stopped recording is being attached, neither Stop nor Discard applies
            val recording = ownSession?.takeUnless { it.saving }
            setViewVisibility(
                R.id.WidgetControls,
                if (noteId == null && ownSession == null) View.GONE else View.VISIBLE,
            )
            setViewVisibility(
                R.id.WidgetRecordingTimer,
                if (recording == null) View.GONE else View.VISIBLE,
            )
            setViewVisibility(
                R.id.WidgetDiscardRecording,
                if (recording == null) View.GONE else View.VISIBLE,
            )
            setOnClickPendingIntent(
                R.id.WidgetDiscardRecording,
                recording?.let { WidgetRecordActivity.discardConfirmationIntent(context, it) },
            )
            if (recording != null) {
                setChronometer(R.id.WidgetRecordingTimer, recording.startedAt, null, true)
                setImageViewResource(R.id.WidgetVoice, R.drawable.widget_stop_recording)
                setContentDescription(R.id.WidgetVoice, context.getString(R.string.stop))
                setOnClickPendingIntent(R.id.WidgetVoice, recording.stopIntent(context))
            } else {
                setChronometer(R.id.WidgetRecordingTimer, 0, null, false)
                setImageViewResource(R.id.WidgetVoice, R.drawable.record_audio)
                setContentDescription(
                    R.id.WidgetVoice,
                    context.getString(R.string.widget_voice_plus),
                )
                if (ownSession != null) {
                    setOnClickPendingIntent(R.id.WidgetVoice, null)
                } else if (noteId != null) {
                    setOnClickPendingIntent(
                        R.id.WidgetVoice,
                        PendingIntent.getActivity(
                            context,
                            widgetId,
                            Intent(context, WidgetRecordActivity::class.java).apply {
                                putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                                putExtra(EXTRA_SELECTED_BASE_NOTE, noteId)
                            },
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                        ),
                    )
                }
            }
        }

        internal fun refreshRecordingWidget(context: Context, widgetId: Int) {
            val app = context.applicationContext as NotallyXApplication
            val preferences = NotallyXPreferences.getInstance(app)
            updateWidget(
                app,
                AppWidgetManager.getInstance(app),
                widgetId,
                preferences.getWidgetData(widgetId),
                locked = preferences.isLockEnabled && app.locked.value,
            )
        }

        internal fun getChapterIntent(noteId: Long, revision: Int, start: Int, collapse: Boolean) =
            Intent(ACTION_FOLD_CHAPTER).apply {
                putExtra(EXTRA_SELECTED_BASE_NOTE, noteId)
                putExtra(EXTRA_REVISION, revision)
                putExtra(EXTRA_POSITION, start)
                putExtra(EXTRA_COLLAPSE, collapse)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }

        fun getWidgetShowSectionIntent(noteId: Long, section: Int): Intent =
            Intent().apply {
                action = ACTION_SHOW_SECTION
                putExtra(EXTRA_SELECTED_BASE_NOTE, noteId)
                putExtra(EXTRA_POSITION, section)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }

        fun getWidgetOpenLinkIntent(url: String): Intent =
            Intent().apply {
                action = ACTION_OPEN_LINK
                putExtra(EXTRA_URL, url)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }

        fun getWidgetOpenNoteIntent(noteType: Type, noteId: Long, textOffset: Int? = null): Intent {
            return Intent().setOpenNoteIntent(noteType, noteId).apply {
                if (textOffset != null) putExtra(EXTRA_TEXT_OFFSET, textOffset)
            }
        }

        /**
         * How much of the note the widget showed above the row that was tapped to open [intent].
         * The launcher does not tell where on the [screen] the widget is, so this estimates it.
         *
         * @param screen from below the status bar to the bottom
         */
        internal fun spaceAboveTappedRow(context: Context, intent: Intent, screen: IntRange): Int? {
            val row = intent.sourceBounds ?: return null
            val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
            val portrait =
                context.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
            val height =
                AppWidgetManager.getInstance(context)
                    .getAppWidgetOptions(id)
                    ?.getInt(
                        if (portrait) AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT
                        else AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT
                    )
                    ?.takeIf { it > CONTROLS_HEIGHT_DP }
                    ?.dp
            val controls = CONTROLS_HEIGHT_DP.dp
            if (height == null) return (row.top - screen.first - controls).coerceAtLeast(0)
            // Most of the space a widget leaves free is below it, for the dock and the page dots
            val free = (screen.last - screen.first - height).coerceAtLeast(0)
            val listTop = screen.first + free * 3 / 10 + controls
            return (row.top - listTop).coerceIn(0, height - controls)
        }

        fun getWidgetCheckedChangeIntent(listNoteId: Long, position: Int, item: ListItem): Intent {
            return Intent().apply {
                action = ACTION_CHECKED_CHANGED
                putExtra(EXTRA_POSITION, position)
                putExtra(EXTRA_SELECTED_BASE_NOTE, listNoteId)
                putExtra(EXTRA_ITEM_ID, item.stableId)
                putExtra(EXTRA_TARGET_CHECKED, !item.checked)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
        }

        fun getWidgetEditItemIntent(listNoteId: Long, position: Int, body: String): Intent =
            getWidgetItemIntent(ACTION_EDIT_ITEM, listNoteId, position, body)

        fun getWidgetDeleteItemIntent(listNoteId: Long, position: Int, body: String): Intent =
            getWidgetItemIntent(ACTION_DELETE_ITEM, listNoteId, position, body)

        private fun getWidgetItemIntent(
            action: String,
            listNoteId: Long,
            position: Int,
            body: String,
        ): Intent {
            return Intent().apply {
                this.action = action
                putExtra(EXTRA_POSITION, position)
                putExtra(EXTRA_ITEM_BODY, body)
                putExtra(EXTRA_SELECTED_BASE_NOTE, listNoteId)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
        }

        fun getWidgetAddItemIntent(listNoteId: Long): Intent {
            return Intent().apply {
                action = ACTION_ADD_ITEM
                putExtra(EXTRA_SELECTED_BASE_NOTE, listNoteId)
                data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
            }
        }

        private fun Intent.setOpenNoteIntent(noteType: Type, noteId: Long) = apply {
            action =
                when (noteType) {
                    Type.LIST -> ACTION_OPEN_LIST
                    Type.NOTE -> ACTION_OPEN_NOTE
                }
            putExtra(EXTRA_SELECTED_BASE_NOTE, noteId)
            data = Uri.parse(toUri(Intent.URI_INTENT_SCHEME))
        }

        private fun Intent.asPendingIntent(context: Context, widgetId: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                widgetId,
                this,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
            )

        fun Context.extractWidgetColors(
            color: String,
            preferences: NotallyXPreferences,
        ): Pair<Int, Int> {
            val backgroundColor =
                if (color == BaseNote.COLOR_DEFAULT) {
                    val id =
                        when (preferences.theme.value) {
                            Theme.DARK -> R.color.ContainerDark
                            Theme.SUPER_DARK -> R.color.ContainerSuperDark
                            Theme.LIGHT -> R.color.ContainerLight
                            Theme.FOLLOW_SYSTEM -> {
                                if (isSystemInDarkMode()) R.color.ContainerDark
                                else R.color.ContainerLight
                            }
                        }
                    ContextCompat.getColor(this, id)
                } else extractColor(color)
            return Pair(backgroundColor, getContrastFontColor(backgroundColor))
        }

        private fun Context.notesOverviewIntent() =
            Intent(this, MainActivity::class.java)
                .setAction(MainActivity.ACTION_OPEN_NOTES_OVERVIEW)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)

        /**
         * Opens the note from the widget in a fresh task. With [withOverview] the notes overview
         * lies below it, so Back leads to all notes instead of the home screen.
         */
        internal fun Context.getWidgetOpenNotePendingIntent(
            noteId: Long,
            noteType: Type,
            withOverview: Boolean = false,
        ): PendingIntent {
            // The own actions keep these apart from the open-note intents of notifications
            val note = getOpenNoteIntent(noteId, noteType)
            return if (withOverview) {
                note.action = ACTION_WIDGET_OPEN_NOTE_WITH_OVERVIEW
                note.flags = 0
                PendingIntent.getActivities(
                    this,
                    noteId.hashCode(),
                    arrayOf(notesOverviewIntent(), note),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            } else {
                note.action = ACTION_WIDGET_OPEN_NOTE
                note.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                PendingIntent.getActivity(
                    this,
                    noteId.hashCode(),
                    note,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            }
        }

        /** Brings the app to the front on its notes overview. */
        private fun Context.getWidgetOpenAppPendingIntent(): PendingIntent =
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java)
                    .setAction(MainActivity.ACTION_OPEN_NOTES_OVERVIEW)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                    ),
                PendingIntent.FLAG_IMMUTABLE,
            )

        /** Creates a new text note from the widget, with the notes overview below it. */
        internal fun Context.getWidgetNewNotePendingIntent(): PendingIntent =
            PendingIntent.getActivities(
                this,
                0,
                arrayOf(
                    notesOverviewIntent(),
                    Intent(this, EditNoteActivity::class.java).setAction(ACTION_WIDGET_NEW_NOTE),
                ),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )

        private fun openActivity(context: Context, originalIntent: Intent, clazz: Class<*>) {
            val id = originalIntent.getLongExtra(EXTRA_SELECTED_BASE_NOTE, 0)
            val widgetId = originalIntent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
            context.startActivity(createIntent(context, clazz, id, widgetId, originalIntent))
        }

        private fun createIntent(
            context: Context,
            clazz: Class<*>,
            noteId: Long,
            widgetId: Int,
            originalIntent: Intent? = null,
        ): Intent {
            val intent = Intent(context, clazz)
            intent.putExtra(EXTRA_SELECTED_BASE_NOTE, noteId)
            intent.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            originalIntent?.let {
                intent.data = it.data
                // Where the tapped row is on screen, see spaceAboveTappedRow
                intent.sourceBounds = it.sourceBounds
                val offset = it.getIntExtra(EXTRA_TEXT_OFFSET, -1)
                if (offset >= 0) intent.putExtra(EXTRA_TEXT_OFFSET, offset)
                it.getStringExtra(EXTRA_CHAPTER_LINK)?.let { link ->
                    intent.putExtra(EXTRA_CHAPTER_LINK, link)
                }
            }
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            return intent
        }

        fun sendBroadcast(context: Context, ids: LongArray) =
            Intent(context, WidgetProvider::class.java).apply {
                action = ACTION_NOTES_MODIFIED
                putExtra(EXTRA_MODIFIED_NOTES, ids)
                context.sendBroadcast(this)
            }

        /** Refreshes every widget, for changes whose affected note ids are unknown. */
        fun sendBroadcastAll(context: Context) =
            Intent(context, WidgetProvider::class.java).apply {
                action = ACTION_NOTES_MODIFIED
                putExtra(EXTRA_ALL_NOTES_MODIFIED, true)
                context.sendBroadcast(this)
            }

        private const val EXTRA_ALL_NOTES_MODIFIED = "com.philkes.notallyx.EXTRA_ALL_NOTES_MODIFIED"
        private const val EXTRA_MODIFIED_NOTES = "com.philkes.notallyx.EXTRA_MODIFIED_NOTES"
        private const val ACTION_NOTES_MODIFIED = "com.philkes.notallyx.ACTION_NOTE_MODIFIED"
        private const val EXTRA_PICKER_NOTE = "com.philkes.notallyx.EXTRA_PICKER_NOTE"
        private const val EXTRA_OPEN_NOTE_PICKER = "com.philkes.notallyx.EXTRA_OPEN_NOTE_PICKER"

        const val ACTION_OPEN_NOTE = "com.philkes.notallyx.ACTION_OPEN_NOTE"
        const val ACTION_OPEN_LIST = "com.philkes.notallyx.ACTION_OPEN_LIST"
        const val ACTION_SELECT_NOTE = "com.philkes.notallyx.ACTION_SELECT_NOTE"
        private const val ACTION_WIDGET_OPEN_NOTE = "com.philkes.notallyx.ACTION_WIDGET_OPEN_NOTE"
        private const val ACTION_WIDGET_OPEN_NOTE_WITH_OVERVIEW =
            "com.philkes.notallyx.ACTION_WIDGET_OPEN_NOTE_WITH_OVERVIEW"
        private const val ACTION_WIDGET_NEW_NOTE = "com.philkes.notallyx.ACTION_WIDGET_NEW_NOTE"

        const val ACTION_CHECKED_CHANGED = "com.philkes.notallyx.ACTION_CHECKED_CHANGED"
        private const val ACTION_EDIT_ITEM = "com.philkes.notallyx.ACTION_WIDGET_EDIT_ITEM"
        private const val ACTION_DELETE_ITEM = "com.philkes.notallyx.ACTION_WIDGET_DELETE_ITEM"
        private const val ACTION_ADD_ITEM = "com.philkes.notallyx.ACTION_WIDGET_ADD_ITEM"
        private const val EXTRA_ITEM_BODY = "com.philkes.notallyx.EXTRA_ITEM_BODY"
        private const val EXTRA_ITEM_ID = "com.philkes.notallyx.EXTRA_ITEM_ID"
        private const val EXTRA_TARGET_CHECKED = "com.philkes.notallyx.EXTRA_TARGET_CHECKED"
        private const val ACTION_SHOW_SECTION = "com.philkes.notallyx.ACTION_WIDGET_SHOW_SECTION"
        private const val ACTION_FOLD_CHAPTER = "com.philkes.notallyx.ACTION_FOLD_CHAPTER"
        private const val EXTRA_REVISION = "com.philkes.notallyx.EXTRA_REVISION"
        private const val EXTRA_COLLAPSE = "com.philkes.notallyx.EXTRA_COLLAPSE"
        private const val ACTION_OPEN_LINK = "com.philkes.notallyx.ACTION_WIDGET_OPEN_LINK"
        private const val EXTRA_URL = "com.philkes.notallyx.EXTRA_WIDGET_URL"
        private const val TAG = "WidgetProvider"
        internal const val ACTION_TOGGLE_NOTE_CHOICES =
            "com.philkes.notallyx.ACTION_TOGGLE_NOTE_CHOICES"
        internal const val ACTION_PICK_WIDGET_NOTE = "com.philkes.notallyx.ACTION_PICK_WIDGET_NOTE"
        const val EXTRA_POSITION = "notallyx.intent.extra.com.philkes.notallyx.EXTRA_POSITION"
        private const val CONTROLS_HEIGHT_DP = 48
        internal const val EXTRA_TEXT_OFFSET = "com.philkes.notallyx.EXTRA_WIDGET_TEXT_OFFSET"
        /** A tapped link to a heading of the note, which is then shown instead of the row. */
        internal const val EXTRA_CHAPTER_LINK = "com.philkes.notallyx.EXTRA_WIDGET_CHAPTER_LINK"
    }
}

private const val WIDGET_CORNER_RADIUS_DP = 24f

private fun RemoteViews.roundWidgetCorners() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        setViewOutlinePreferredRadius(
            R.id.Layout,
            WIDGET_CORNER_RADIUS_DP,
            TypedValue.COMPLEX_UNIT_DIP,
        )
    }
}
