package com.philkes.notallyx.presentation.widget

import android.content.res.ColorStateList
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import com.philkes.notallyx.NotallyXApplication
import com.philkes.notallyx.R
import com.philkes.notallyx.data.NotallyDatabase
import com.philkes.notallyx.data.model.BaseNote
import com.philkes.notallyx.data.model.ListItem
import com.philkes.notallyx.data.model.NoteFormat
import com.philkes.notallyx.data.model.Type
import com.philkes.notallyx.data.model.getNoteIdFromUrl
import com.philkes.notallyx.data.model.getNoteTypeFromUrl
import com.philkes.notallyx.data.model.isNoteUrl
import com.philkes.notallyx.presentation.view.note.renderedBody
import com.philkes.notallyx.presentation.viewmodel.preference.NotallyXPreferences
import com.philkes.notallyx.presentation.viewmodel.preference.displayBodySize
import com.philkes.notallyx.presentation.viewmodel.preference.markdownBlankLineScale
import com.philkes.notallyx.presentation.widget.WidgetProvider.Companion.extractWidgetColors
import com.philkes.notallyx.presentation.widget.WidgetProvider.Companion.getWidgetAddItemIntent
import com.philkes.notallyx.presentation.widget.WidgetProvider.Companion.getWidgetCheckedChangeIntent
import com.philkes.notallyx.presentation.widget.WidgetProvider.Companion.getWidgetDeleteItemIntent
import com.philkes.notallyx.presentation.widget.WidgetProvider.Companion.getWidgetEditItemIntent
import com.philkes.notallyx.presentation.widget.WidgetProvider.Companion.getWidgetOpenLinkIntent
import com.philkes.notallyx.presentation.widget.WidgetProvider.Companion.getWidgetOpenNoteIntent
import com.philkes.notallyx.presentation.widget.WidgetProvider.Companion.getWidgetShowSectionIntent
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/** @param section table of contents entry the note starts at, see [widgetNoteRows] */
class WidgetFactory(
    private val app: NotallyXApplication,
    private val id: Long,
    private val section: Int = -1,
) : RemoteViewsService.RemoteViewsFactory, KoinComponent {

    private var baseNote: BaseNote? = null
    /** Rows of a list as stored item positions, see [WidgetListEdits.displayRows]. */
    private var rows = emptyList<Int>()
    /** Rows of a text note, see [widgetNoteRows]. */
    private var noteRows = emptyList<WidgetNoteRow>()
    private var database: NotallyDatabase? = null
    private val preferences: NotallyXPreferences by inject()

    init {
        database = NotallyDatabase.getDatabase(app).value
    }

    override fun onCreate() {}

    override fun onDestroy() {}

    override fun getCount(): Int {
        val copy = baseNote
        return if (copy != null) {
            when (copy.type) {
                Type.NOTE -> noteRows.size
                Type.LIST -> rows.size
            }
        } else 0
    }

    override fun onDataSetChanged() {
        database = NotallyDatabase.getDatabase(app).value
        baseNote = database?.getBaseNoteDao()?.get(id)
        rows =
            baseNote?.let {
                WidgetListEdits.displayRows(it.items, preferences.listItemSorting.value)
            } ?: emptyList()
        noteRows =
            baseNote
                ?.takeIf { it.type == Type.NOTE && it.body.isNotEmpty() }
                ?.let { note ->
                    val showToc =
                        note.format == NoteFormat.MARKDOWN &&
                            note.id.toString() in preferences.markdownTocNotes.getFreshValue()
                    widgetNoteRows(
                        note.renderedBody(preferences.markdownBlankLineScale),
                        showToc,
                        section,
                    )
                } ?: emptyList()
    }

    override fun getViewAt(position: Int): RemoteViews {
        val copy = baseNote
        requireNotNull(copy, { "baseNote is null" })

        return when (copy.type) {
            Type.NOTE -> getNoteView(copy, position)
            Type.LIST ->
                when (val row = rows.getOrNull(position)) {
                    // A stale position while the list changes renders as "Add item"
                    null,
                    WidgetListEdits.ADD_ROW -> getAddItemView(copy)
                    else -> getListItemView(row, copy)
                }
        }
    }

    private fun getNoteView(note: BaseNote, position: Int): RemoteViews {
        return RemoteViews(app.packageName, R.layout.widget_note).apply {
            val bodyTextSize = preferences.textSizeNoteEditor.value.displayBodySize
            setTextViewTextSize(R.id.Note, TypedValue.COMPLEX_UNIT_SP, bodyTextSize)
            val (_, controlsColor) = app.extractWidgetColors(note.color, preferences)
            setTextColor(R.id.Note, controlsColor)

            val row = noteRows.getOrNull(position)
            val next = noteRows.getOrNull(position + 1)
            val openNote = getWidgetOpenNoteIntent(note.type, note.id)
            var indent = 0
            when (row) {
                null -> setTextViewText(R.id.Note, "")
                WidgetNoteRow.TocTitle -> {
                    setTextViewText(R.id.Note, bold(app.getString(R.string.table_of_contents)))
                    setOnClickFillInIntent(R.id.LinearLayout, openNote)
                }
                is WidgetNoteRow.TocEntry -> {
                    setTextViewText(R.id.Note, "› ${row.heading.title}")
                    if (row.indented) indent = 16.dp
                    setOnClickFillInIntent(
                        R.id.LinearLayout,
                        getWidgetShowSectionIntent(note.id, row.section),
                    )
                }
                WidgetNoteRow.BackToContents -> {
                    setTextViewText(R.id.Note, app.getString(R.string.widget_back_to_contents))
                    setOnClickFillInIntent(
                        R.id.LinearLayout,
                        getWidgetShowSectionIntent(note.id, -1),
                    )
                }
                is WidgetNoteRow.Text -> {
                    setTextViewText(R.id.Note, row.text)
                    val link = row.links.singleOrNull()
                    setOnClickFillInIntent(
                        R.id.LinearLayout,
                        when {
                            link == null -> openNote
                            link.isNoteUrl() ->
                                getWidgetOpenNoteIntent(
                                    link.getNoteTypeFromUrl(),
                                    link.getNoteIdFromUrl(),
                                )
                            else -> getWidgetOpenLinkIntent(link)
                        },
                    )
                }
            }
            // Rows of one note read as a single text: no gaps except around the table of contents
            val isTocRow = row is WidgetNoteRow.TocTitle || row is WidgetNoteRow.TocEntry
            val bottom =
                when {
                    next == null -> 16.dp
                    isTocRow && next is WidgetNoteRow.Text -> 12.dp
                    row is WidgetNoteRow.BackToContents -> 8.dp
                    isTocRow -> 2.dp
                    else -> 0
                }
            setViewPadding(R.id.LinearLayout, 8.dp, if (position == 0) 4.dp else 0, 16.dp, 0)
            setViewPadding(R.id.Note, indent, 0, 0, bottom)
        }
    }

    private fun bold(text: String) =
        SpannableString(text).apply {
            setSpan(StyleSpan(Typeface.BOLD), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }

    private val Int.dp: Int
        get() = (this * app.resources.displayMetrics.density).toInt()

    private fun getListItemView(index: Int, list: BaseNote): RemoteViews {
        val item = list.items[index]
        val view =
            if (item.isChild) {
                RemoteViews(app.packageName, R.layout.widget_list_child_item)
            } else {
                RemoteViews(app.packageName, R.layout.widget_list_item)
            }
        return view.apply {
            val (_, controlsColor) = app.extractWidgetColors(list.color, preferences)
            // The box checks the entry, its text opens it for editing
            setListItemTextView(item, R.id.CheckBoxText, controlsColor)
            setOnClickFillInIntent(
                R.id.CheckBoxText,
                getWidgetEditItemIntent(list.id, index, item.body),
            )
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setCompoundButtonChecked(R.id.CheckBox, item.checked)
                val checkIntent = getWidgetCheckedChangeIntent(list.id, index)
                setOnCheckedChangeResponse(
                    R.id.CheckBox,
                    RemoteViews.RemoteResponse.fromFillInIntent(checkIntent),
                )
                setColorStateList(
                    R.id.CheckBox,
                    "setButtonTintList",
                    ColorStateList.valueOf(controlsColor),
                )
            } else {
                setImageViewResource(
                    R.id.CheckBox,
                    if (item.checked) R.drawable.checkbox_fill else R.drawable.checkbox_outline,
                )
                setOnClickFillInIntent(R.id.CheckBox, getWidgetCheckedChangeIntent(list.id, index))
                setImageViewColor(R.id.CheckBox, controlsColor)
            }
            setViewVisibility(R.id.DeleteItem, if (item.checked) View.VISIBLE else View.GONE)
            if (item.checked) {
                setImageViewColor(R.id.DeleteItem, controlsColor)
                setOnClickFillInIntent(
                    R.id.DeleteItem,
                    getWidgetDeleteItemIntent(list.id, index, item.body),
                )
            }
        }
    }

    private fun getAddItemView(list: BaseNote): RemoteViews {
        return RemoteViews(app.packageName, R.layout.widget_list_add_item).apply {
            val (_, controlsColor) = app.extractWidgetColors(list.color, preferences)
            setTextViewTextSize(
                R.id.AddItemText,
                TypedValue.COMPLEX_UNIT_SP,
                preferences.textSizeNoteEditor.value.displayBodySize,
            )
            setTextColor(R.id.AddItemText, controlsColor)
            setImageViewColor(R.id.AddItemIcon, controlsColor)
            setOnClickFillInIntent(R.id.AddItem, getWidgetAddItemIntent(list.id))
            // Separates the checked entries sorted below, like in the editor
            val hasCheckedBelow = rows.lastOrNull() != WidgetListEdits.ADD_ROW
            setViewVisibility(R.id.AddItemDivider, if (hasCheckedBelow) View.VISIBLE else View.GONE)
            if (hasCheckedBelow) {
                setInt(R.id.AddItemDivider, "setBackgroundColor", controlsColor)
            }
        }
    }

    private fun RemoteViews.setListItemTextView(item: ListItem, textViewId: Int, fontColor: Int) {
        setTextViewTextSize(
            textViewId,
            TypedValue.COMPLEX_UNIT_SP,
            preferences.textSizeNoteEditor.value.displayBodySize,
        )
        setTextViewText(textViewId, item.body)
        setInt(
            textViewId,
            "setPaintFlags",
            if (item.checked) {
                Paint.STRIKE_THRU_TEXT_FLAG or Paint.ANTI_ALIAS_FLAG
            } else {
                Paint.ANTI_ALIAS_FLAG
            },
        )
        setInt(textViewId, "setTextColor", fontColor)
    }

    private fun RemoteViews.setImageViewColor(viewId: Int, color: Int) {
        setInt(viewId, "setColorFilter", color)
    }

    override fun getViewTypeCount() = 4

    override fun hasStableIds(): Boolean {
        return false
    }

    override fun getLoadingView(): RemoteViews? {
        return null
    }

    override fun getItemId(position: Int): Long {
        return 1
    }
}
