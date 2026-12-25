package com.philkes.notallyx.presentation.widget

import android.content.res.ColorStateList
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Build
import android.os.Parcel
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.LineHeightSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.annotation.RequiresApi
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
import com.philkes.notallyx.presentation.view.note.HEADING_LINE_HEIGHT
import com.philkes.notallyx.presentation.view.note.InlineImages
import com.philkes.notallyx.presentation.view.note.MarkdownHeadingSpan
import com.philkes.notallyx.presentation.view.note.MarkdownLook
import com.philkes.notallyx.presentation.view.note.NoteStyle
import com.philkes.notallyx.presentation.view.note.isChapterLink
import com.philkes.notallyx.presentation.view.note.prefix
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
import kotlin.math.roundToInt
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
    private var look = MarkdownLook()
    private val preferences: NotallyXPreferences by inject()

    override fun onCreate() {}

    override fun onDestroy() {
        setNote(null)
    }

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
        val note =
            if (preferences.isLockEnabled && app.locked.value) null
            else NotallyDatabase.getDatabase(app).value?.getBaseNoteDao()?.get(id)
        setNote(note)
    }

    private fun setNote(note: BaseNote?) {
        baseNote = note
        rows =
            note
                ?.takeIf { it.type == Type.LIST }
                ?.let { WidgetListEdits.displayRows(it.items, preferences.listItemSorting.value) }
                ?: emptyList()
        look =
            if (note?.format == NoteFormat.MARKDOWN) {
                val (background, _) = app.extractWidgetColors(note.color, preferences)
                // The application itself has no theme
                val themed = ContextThemeWrapper(app, R.style.AppTheme)
                preferences.getNoteStyle(note.id).look(themed, background, drawn = false)
            } else MarkdownLook()
        noteRows =
            note
                ?.takeIf { it.type == Type.NOTE && it.body.isNotEmpty() }
                ?.let { note ->
                    val tocDepth =
                        if (note.format == NoteFormat.MARKDOWN)
                            preferences.getMarkdownTocDepth(note.id)
                        else 0
                    widgetNoteRows(
                        note.renderedBody(preferences.markdownBlankLineScale, look),
                        tocDepth,
                        section,
                        if (note.format == NoteFormat.MARKDOWN && preferences.chaptersEnabled(id))
                            preferences.foldedChapters(id, note.body.hashCode())
                        else null,
                    )
                } ?: emptyList()
    }

    /** Send the rows with the header so the launcher can display both in one update. */
    @RequiresApi(Build.VERSION_CODES.S)
    internal fun inlineWidget(note: BaseNote): RemoteViews? {
        if (
            note.body.length > MAX_INLINE_CHARS ||
                note.items.size > MAX_INLINE_ROWS ||
                note.items.sumOf { it.body.length } > MAX_INLINE_CHARS ||
                // Image bitmaps would exceed the size limit, the service loads them row by row
                InlineImages.find(note.body).isNotEmpty()
        )
            return null
        setNote(note)
        if (count > MAX_INLINE_ROWS) return null

        val items = RemoteViews.RemoteCollectionItems.Builder().setViewTypeCount(viewTypeCount)
        repeat(count) { position -> items.addItem(getItemId(position), getViewAt(position)) }
        val widget =
            RemoteViews(app.packageName, R.layout.widget).apply {
                setRemoteAdapter(R.id.ListView, items.build())
                // All rows are there when the launcher measures the list, so it can end with
                // them. Taps on the free space below then reach the root and open the note.
                setViewLayoutHeight(
                    R.id.ListView,
                    ViewGroup.LayoutParams.WRAP_CONTENT.toFloat(),
                    TypedValue.COMPLEX_UNIT_PX,
                )
            }
        // Measure the collection together so Android can share resources between rows. Reserve
        // space for controls and other Binder traffic. Never send just a prefix of the note.
        val parcel = Parcel.obtain()
        return try {
            widget.writeToParcel(parcel, 0)
            widget.takeIf { parcel.dataSize() <= MAX_INLINE_BYTES }
        } finally {
            parcel.recycle()
        }
    }

    override fun getViewAt(position: Int): RemoteViews {
        val copy = baseNote
        if (copy == null || (preferences.isLockEnabled && app.locked.value)) {
            return RemoteViews(app.packageName, R.layout.widget_note)
        }

        return when (copy.type) {
            Type.NOTE ->
                when (val row = noteRows.getOrNull(position)) {
                    is WidgetNoteRow.Image -> getImageView(copy, row)
                    else -> getNoteView(copy, position)
                }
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
        return RemoteViews(app.packageName, look.style.widgetLayout).apply {
            val bodyTextSize =
                preferences.textSizeNoteEditor.value.displayBodySize * look.style.widgetTextScale
            setTextViewTextSize(R.id.Note, TypedValue.COMPLEX_UNIT_SP, bodyTextSize)
            val (_, controlsColor) = app.extractWidgetColors(note.color, preferences)
            setTextColor(R.id.Note, controlsColor)

            val row = noteRows.getOrNull(position)
            val collapsed = (row as? WidgetNoteRow.Text)?.collapsed
            setViewVisibility(R.id.ChapterArrow, if (collapsed == null) View.GONE else View.VISIBLE)
            if (row is WidgetNoteRow.Text && collapsed != null) {
                setTextViewText(
                    R.id.ChapterArrow,
                    app.getString(
                        if (collapsed) R.string.chapter_closed else R.string.chapter_open
                    ),
                )
                setTextColor(R.id.ChapterArrow, controlsColor)
                setContentDescription(
                    R.id.ChapterArrow,
                    app.getString(
                        if (collapsed) R.string.chapter_expand else R.string.chapter_collapse,
                        row.text,
                    ),
                )
                setOnClickFillInIntent(
                    R.id.ChapterArrow,
                    WidgetProvider.getChapterIntent(
                        id,
                        note.body.hashCode(),
                        row.start,
                        !collapsed,
                    ),
                )
            }
            val headingLevel =
                ((row as? WidgetNoteRow.Text)?.text as? Spanned)
                    ?.run { getSpans(0, length, MarkdownHeadingSpan::class.java) }
                    ?.firstOrNull()
                    ?.level
            val next = noteRows.getOrNull(position + 1)
            var indent = 0
            when (row) {
                // Image rows have their own layout, see getImageView
                null,
                is WidgetNoteRow.Image -> setTextViewText(R.id.Note, "")
                WidgetNoteRow.TocTitle -> {
                    setTextViewText(R.id.Note, bold(app.getString(R.string.table_of_contents)))
                    setOnClickFillInIntent(
                        R.id.LinearLayout,
                        getWidgetOpenNoteIntent(note.type, note.id),
                    )
                }
                is WidgetNoteRow.TocEntry -> {
                    setTextViewText(
                        R.id.Note,
                        app.getString(
                            R.string.table_of_contents_entry,
                            row.entry.number,
                            row.entry.heading.title,
                        ),
                    )
                    indent = row.entry.indent * 16.dp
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
                    val text =
                        row.entry?.let {
                            SpannableStringBuilder(it.prefix(app, look)).append(row.text)
                        } ?: row.text
                    setTextViewText(
                        R.id.Note,
                        if (headingLevel == null) text
                        else keepLinesTogether(text, headingLevel, bodyTextSize),
                    )
                    val link = row.links.singleOrNull()
                    setOnClickFillInIntent(
                        R.id.LinearLayout,
                        when {
                            link == null -> getWidgetOpenNoteIntent(note.type, note.id, row.start)
                            link.isNoteUrl() ->
                                getWidgetOpenNoteIntent(
                                    link.getNoteTypeFromUrl(),
                                    link.getNoteIdFromUrl(),
                                )
                            link.isChapterLink() ->
                                getWidgetOpenNoteIntent(note.type, note.id, row.start)
                                    .putExtra(WidgetProvider.EXTRA_CHAPTER_LINK, link)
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
            val top =
                when {
                    position == 0 -> 4.dp
                    headingLevel != null -> look.style.headingSpace(headingLevel)
                    else -> 0
                }
            setViewPadding(R.id.LinearLayout, 16.dp, top, 16.dp, 0)
            setViewPadding(R.id.Note, indent, if (collapsed == null) 0 else 4.dp, 0, bottom)
        }
    }

    private fun getImageView(note: BaseNote, row: WidgetNoteRow.Image): RemoteViews {
        return RemoteViews(app.packageName, R.layout.widget_note_image).apply {
            val image = row.image
            // Size the bitmap for the widest widget, the launcher scales it to the actual width
            val width =
                minOf(app.resources.displayMetrics.widthPixels, MAX_IMAGE_WIDTH) *
                    image.widthPercent / 100
            val bitmap = InlineImages.load(app, image.name, width, image.crop, MAX_IMAGE_PIXELS)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setViewOutlinePreferredRadius(
                    R.id.InlineImage,
                    InlineImages.CORNER_RADIUS_DP.toFloat(),
                    TypedValue.COMPLEX_UNIT_DIP,
                )
            }
            if (bitmap != null) setImageViewBitmap(R.id.InlineImage, bitmap)
            else setImageViewResource(R.id.InlineImage, R.drawable.add_images)
            setFloat(R.id.ImageRow, "setWeightSum", 100f * 100f / image.widthPercent)
            setOnClickFillInIntent(
                R.id.ImageRow,
                getWidgetOpenNoteIntent(note.type, note.id, row.start),
            )
        }
    }

    /** The lines of a wrapped heading, which need less space between them than the text. */
    private fun keepLinesTogether(text: CharSequence, level: Int, textSizeSp: Float): CharSequence {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return text
        val textSize =
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                textSizeSp * look.style.headingSize(level),
                app.resources.displayMetrics,
            )
        val height = textSize * HEADING_LINE_HEIGHT / look.style.widgetLineSpacing
        return SpannableString(text).apply {
            setSpan(
                LineHeightSpan.Standard(height.roundToInt()),
                0,
                length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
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
            val checkIntent = getWidgetCheckedChangeIntent(list.id, index, item)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setCompoundButtonChecked(R.id.CheckBox, item.checked)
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
                setOnClickFillInIntent(R.id.CheckBox, checkIntent)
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

    /** Every layout a row can have, the launcher keeps them when the shown note changes. */
    override fun getViewTypeCount() = 4 + NoteStyle.entries.distinctBy { it.widgetLayout }.size

    override fun hasStableIds(): Boolean {
        return false
    }

    override fun getLoadingView(): RemoteViews? {
        return null
    }

    override fun getItemId(position: Int): Long = position.toLong()

    private companion object {
        const val MAX_INLINE_CHARS = 32 * 1024
        const val MAX_INLINE_ROWS = 180
        const val MAX_INLINE_BYTES = 384 * 1024
        const val MAX_IMAGE_WIDTH = 1080
        /** About 800 KB per image, well below the Binder limit of a single row. */
        const val MAX_IMAGE_PIXELS = 200_000
    }
}
