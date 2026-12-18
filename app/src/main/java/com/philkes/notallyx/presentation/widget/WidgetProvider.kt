package com.philkes.notallyx.presentation.widget

import android.app.Application
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import android.widget.Toast
import androidx.core.content.ContextCompat
import com.philkes.notallyx.NotallyXApplication
import com.philkes.notallyx.R
import com.philkes.notallyx.data.NotallyDatabase
import com.philkes.notallyx.data.dao.BaseNoteDao
import com.philkes.notallyx.data.model.BaseNote
import com.philkes.notallyx.data.model.Type
import com.philkes.notallyx.presentation.activity.ConfigureWidgetActivity
import com.philkes.notallyx.presentation.activity.main.MainActivity
import com.philkes.notallyx.presentation.activity.note.EditActivity.Companion.EXTRA_SELECTED_BASE_NOTE
import com.philkes.notallyx.presentation.activity.note.EditListActivity
import com.philkes.notallyx.presentation.activity.note.EditNoteActivity
import com.philkes.notallyx.presentation.extractColor
import com.philkes.notallyx.presentation.getContrastFontColor
import com.philkes.notallyx.presentation.view.note.listitem.findChildrenPositions
import com.philkes.notallyx.presentation.view.note.listitem.findParentPosition
import com.philkes.notallyx.presentation.viewmodel.preference.NotallyXPreferences
import com.philkes.notallyx.presentation.viewmodel.preference.Theme
import com.philkes.notallyx.presentation.viewmodel.preference.displayTitleSize
import com.philkes.notallyx.utils.audio.AudioRecordService
import com.philkes.notallyx.utils.embedIntentExtras
import com.philkes.notallyx.utils.getOpenNoteIntent
import com.philkes.notallyx.utils.isSystemInDarkMode
import com.philkes.notallyx.utils.log
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class WidgetProvider : AppWidgetProvider() {

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        when (intent.action) {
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
            ACTION_SHOW_SECTION -> showSection(context, intent)
            ACTION_OPEN_LINK -> openLink(context, intent)
        }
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
        val view =
            Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(view)
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(context, R.string.cant_open_link, Toast.LENGTH_SHORT).show()
        }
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

    @OptIn(DelicateCoroutinesApi::class)
    private fun checkChanged(intent: Intent, context: Context) {
        val noteId = intent.getLongExtra(EXTRA_SELECTED_BASE_NOTE, 0)
        val position = intent.getIntExtra(EXTRA_POSITION, 0)
        var checked =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                intent.getBooleanExtra(RemoteViews.EXTRA_CHECKED, false)
            } else null
        val database = NotallyDatabase.getDatabase(context.applicationContext as Application).value
        val pendingResult = goAsync()
        GlobalScope.launch {
            withContext(Dispatchers.IO) {
                try {
                    val baseNoteDao = database?.getBaseNoteDao() ?: return@withContext
                    val note = baseNoteDao.get(noteId)!!
                    val item = note.items[position]
                    if (checked == null) {
                        checked = !item.checked
                    }
                    if (item.isChild) {
                        changeChildChecked(note, position, checked!!, baseNoteDao, noteId)
                    } else {
                        val childrenPositions = note.items.findChildrenPositions(position)
                        baseNoteDao.updateChecked(noteId, childrenPositions + position, checked!!)
                    }
                } finally {
                    val app = context.applicationContext as NotallyXApplication
                    val preferences = NotallyXPreferences.getInstance(app)
                    updateWidgets(
                        context,
                        longArrayOf(noteId),
                        locked = preferences.isLockEnabled && app.locked.value,
                    )
                    pendingResult.finish()
                }
            }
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

    private suspend fun changeChildChecked(
        note: BaseNote,
        childPosition: Int,
        checked: Boolean,
        baseNoteDao: BaseNoteDao,
        noteId: Long,
    ) {
        val parentPosition = note.items.findParentPosition(childPosition)!!
        val parent = note.items[parentPosition]
        val childrenPositions = note.items.findChildrenPositions(parentPosition)
        if (parent.checked != checked) {
            if (checked) {
                // If the last unchecked child is being checked also check parent
                if (childrenPositions.none { !note.items[it].checked && it != childPosition }) {
                    baseNoteDao.updateChecked(noteId, listOf(childPosition, parentPosition), true)
                } else {
                    baseNoteDao.updateChecked(noteId, childPosition, true)
                }
            } else {
                if (parent.checked) {
                    // If any child is unchecked the parent is unchecked too
                    baseNoteDao.updateChecked(noteId, listOf(childPosition, parentPosition), false)
                } else {
                    baseNoteDao.updateChecked(noteId, childPosition, false)
                }
            }
        } else {
            baseNoteDao.updateChecked(noteId, childPosition, false)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val app = context.applicationContext as Application
        val preferences = NotallyXPreferences.getInstance(app)

        appWidgetIds.forEach { id ->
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

        appWidgetIds.forEach { id ->
            val noteId = preferences.getWidgetData(id)
            updateWidget(
                app,
                appWidgetManager,
                id,
                noteId,
                locked = preferences.isLockEnabled && app.locked.value,
            )
        }
    }

    companion object {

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
                preferences.getUpdatableWidgets().filter { (id, noteId) ->
                    noteIds == null || noteId in noteIds || openNotePickers.containsKey(id)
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
            MainScope().launch { renderWidget(context, manager, id, noteId, locked) }
        }

        private suspend fun renderWidget(
            context: ContextWrapper,
            manager: AppWidgetManager,
            id: Int,
            noteId: Long,
            locked: Boolean = false,
        ) {
            // Widgets displaying the same note share the same factory since only the noteId is
            // embedded
            val intent = Intent(context, WidgetService::class.java)
            intent.putExtra(EXTRA_SELECTED_BASE_NOTE, noteId)
            val section = widgetSections[id]?.takeIf { it.first == noteId }?.second
            if (section == null) widgetSections.remove(id)
            // A different section makes a different adapter, which starts scrolled to the top
            intent.putExtra(WidgetService.EXTRA_SECTION, section ?: -1)
            intent.embedIntentExtras()

            val database = NotallyDatabase.getDatabase(context).value ?: return
            val header =
                withContext(Dispatchers.IO) {
                    database.getBaseNoteDao().getWidgetNoteHeader(noteId)
                }
            val app = context.applicationContext as NotallyXApplication
            val preferences = NotallyXPreferences.getInstance(app)
            if (preferences.getWidgetData(id) != noteId) return
            if (header == null) {
                preferences.deleteWidget(id)
            }
            if (header == null || openNotePickers[id] != noteId) openNotePickers.remove(id)
            if (!locked && !(preferences.isLockEnabled && app.locked.value)) {
                val showNoteChoices = openNotePickers.containsKey(id)
                val selectNote =
                    PendingIntent.getActivity(
                        context,
                        id,
                        createIntent(context, ConfigureWidgetActivity::class.java, noteId, id),
                        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                    )
                val view =
                    RemoteViews(context.packageName, R.layout.widget).apply {
                        setRemoteAdapter(R.id.ListView, intent)
                        setViewVisibility(
                            R.id.ListView,
                            if (header == null || showNoteChoices) View.GONE else View.VISIBLE,
                        )
                        setViewVisibility(
                            R.id.Empty,
                            if (header == null) View.VISIBLE else View.GONE,
                        )
                        setOnClickPendingIntent(R.id.Empty, selectNote)
                        setPendingIntentTemplate(
                            R.id.ListView,
                            Intent(context, WidgetProvider::class.java).asPendingIntent(context),
                        )

                        val (backgroundColor, controlsColor) =
                            context.extractWidgetColors(
                                header?.color ?: BaseNote.COLOR_DEFAULT,
                                preferences,
                            )
                        setInt(R.id.Layout, "setBackgroundColor", backgroundColor)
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
                manager.updateAppWidget(id, view)
                manager.notifyAppWidgetViewDataChanged(id, R.id.ListView)
                if (showNoteChoices) {
                    manager.notifyAppWidgetViewDataChanged(id, R.id.WidgetNoteChoices)
                }
            } else {
                openNotePickers.remove(id)
                val view =
                    RemoteViews(context.packageName, R.layout.widget_locked).apply {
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

        fun getWidgetOpenNoteIntent(noteType: Type, noteId: Long): Intent {
            return Intent().setOpenNoteIntent(noteType, noteId)
        }

        fun getWidgetCheckedChangeIntent(listNoteId: Long, position: Int): Intent {
            return Intent().apply {
                action = ACTION_CHECKED_CHANGED
                putExtra(EXTRA_POSITION, position)
                putExtra(EXTRA_SELECTED_BASE_NOTE, listNoteId)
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

        private fun Intent.asPendingIntent(context: Context): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                0,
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
            originalIntent?.let { intent.data = it.data }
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
        private const val ACTION_SHOW_SECTION = "com.philkes.notallyx.ACTION_WIDGET_SHOW_SECTION"
        private const val ACTION_OPEN_LINK = "com.philkes.notallyx.ACTION_WIDGET_OPEN_LINK"
        private const val EXTRA_URL = "com.philkes.notallyx.EXTRA_WIDGET_URL"
        private const val TAG = "WidgetProvider"
        internal const val ACTION_TOGGLE_NOTE_CHOICES =
            "com.philkes.notallyx.ACTION_TOGGLE_NOTE_CHOICES"
        internal const val ACTION_PICK_WIDGET_NOTE = "com.philkes.notallyx.ACTION_PICK_WIDGET_NOTE"
        const val EXTRA_POSITION = "notallyx.intent.extra.com.philkes.notallyx.EXTRA_POSITION"
    }
}
