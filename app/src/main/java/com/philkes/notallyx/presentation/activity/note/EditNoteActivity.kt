package com.philkes.notallyx.presentation.activity.note

import android.animation.ValueAnimator
import android.content.Intent
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.Spannable
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.text.TextWatcher
import android.text.style.ClickableSpan
import android.text.style.LeadingMarginSpan
import android.text.style.StyleSpan
import android.text.style.TtsSpan
import android.text.style.URLSpan
import android.util.TypedValue
import android.view.ScaleGestureDetector
import android.view.View
import android.view.View.GONE
import android.view.View.VISIBLE
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.widget.TooltipCompat
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.animation.doOnEnd
import androidx.core.view.doOnLayout
import androidx.core.view.doOnPreDraw
import androidx.core.view.isInvisible
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePaddingRelative
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.slider.Slider
import com.philkes.notallyx.R
import com.philkes.notallyx.data.NotallyDatabase
import com.philkes.notallyx.data.model.FileAttachment
import com.philkes.notallyx.data.model.NoteFormat
import com.philkes.notallyx.data.model.NoteViewMode
import com.philkes.notallyx.data.model.Type
import com.philkes.notallyx.data.model.getNoteIdFromUrl
import com.philkes.notallyx.data.model.isNoteUrl
import com.philkes.notallyx.databinding.BottomTextFormattingMenuBinding
import com.philkes.notallyx.databinding.DialogMarkdownNavigationBinding
import com.philkes.notallyx.databinding.RecyclerToggleBinding
import com.philkes.notallyx.presentation.addIconButton
import com.philkes.notallyx.presentation.dp
import com.philkes.notallyx.presentation.getColorFromAttr
import com.philkes.notallyx.presentation.hideKeyboard
import com.philkes.notallyx.presentation.repeatOnLifecycleScope
import com.philkes.notallyx.presentation.setCancelButton
import com.philkes.notallyx.presentation.setControlsContrastColorForAllViews
import com.philkes.notallyx.presentation.setOnNextAction
import com.philkes.notallyx.presentation.showKeyboard
import com.philkes.notallyx.presentation.showToast
import com.philkes.notallyx.presentation.view.misc.highlightableview.HighlightSpan
import com.philkes.notallyx.presentation.view.note.ChapterArrowSpan
import com.philkes.notallyx.presentation.view.note.ChapterPreview
import com.philkes.notallyx.presentation.view.note.CropImageView
import com.philkes.notallyx.presentation.view.note.FontSpan
import com.philkes.notallyx.presentation.view.note.InlineImage
import com.philkes.notallyx.presentation.view.note.InlineImageSpan
import com.philkes.notallyx.presentation.view.note.InlineImages
import com.philkes.notallyx.presentation.view.note.InlineImages.imageAt
import com.philkes.notallyx.presentation.view.note.InlineImages.setImage
import com.philkes.notallyx.presentation.view.note.LiveRange
import com.philkes.notallyx.presentation.view.note.MAX_TOC_DEPTH
import com.philkes.notallyx.presentation.view.note.MarkdownChapter
import com.philkes.notallyx.presentation.view.note.MarkdownHeading
import com.philkes.notallyx.presentation.view.note.MarkdownLook
import com.philkes.notallyx.presentation.view.note.MarkdownTocEntry
import com.philkes.notallyx.presentation.view.note.NoteLinesDrawable
import com.philkes.notallyx.presentation.view.note.NoteStyle
import com.philkes.notallyx.presentation.view.note.ParagraphHighlight
import com.philkes.notallyx.presentation.view.note.StickyHeading
import com.philkes.notallyx.presentation.view.note.TextFormattingAdapter
import com.philkes.notallyx.presentation.view.note.action.Action
import com.philkes.notallyx.presentation.view.note.action.AddNoteBottomSheet
import com.philkes.notallyx.presentation.view.note.applyMarkdownLiveStyle
import com.philkes.notallyx.presentation.view.note.chapterLinks
import com.philkes.notallyx.presentation.view.note.confirmOpenLink
import com.philkes.notallyx.presentation.view.note.headings
import com.philkes.notallyx.presentation.view.note.isChapterLink
import com.philkes.notallyx.presentation.view.note.linkedBy
import com.philkes.notallyx.presentation.view.note.markdownChapters
import com.philkes.notallyx.presentation.view.note.markdownHeadings
import com.philkes.notallyx.presentation.view.note.markdownLinkInsertion
import com.philkes.notallyx.presentation.view.note.markdownLiveRanges
import com.philkes.notallyx.presentation.view.note.markdownRenderedOffset
import com.philkes.notallyx.presentation.view.note.markdownSourceOffset
import com.philkes.notallyx.presentation.view.note.prefix
import com.philkes.notallyx.presentation.view.note.removeMarkdownLiveStyle
import com.philkes.notallyx.presentation.view.note.renderMarkdown
import com.philkes.notallyx.presentation.view.note.revealedAt
import com.philkes.notallyx.presentation.view.note.setYoutubePreview
import com.philkes.notallyx.presentation.view.note.stickyHeading
import com.philkes.notallyx.presentation.view.note.tableOfContents
import com.philkes.notallyx.presentation.viewmodel.preference.NotallyXPreferences.Companion.DEFAULT_TOC_DEPTH
import com.philkes.notallyx.presentation.viewmodel.preference.displayBodySize
import com.philkes.notallyx.presentation.viewmodel.preference.markdownBlankLineScale
import com.philkes.notallyx.presentation.widget.WidgetProvider
import com.philkes.notallyx.presentation.withAlpha
import com.philkes.notallyx.utils.LinkMovementMethod
import com.philkes.notallyx.utils.copyToClipBoard
import com.philkes.notallyx.utils.findAllOccurrences
import com.philkes.notallyx.utils.log
import com.philkes.notallyx.utils.openNote
import com.philkes.notallyx.utils.wrapWithChooser
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EditNoteActivity : EditActivity(Type.NOTE) {

    private lateinit var textFormatMenu: View

    private var textFormattingAdapter: TextFormattingAdapter? = null

    private var searchResultIndices: List<Pair<Int, Int>> = emptyList()
    private var markdownPreviewJob: Job? = null
    private var markdownPreviewSource: String? = null
    private var renderedMarkdown: CharSequence = ""

    /** Blank lines at the start, which only the note shows: saved and widget offsets lack them. */
    private var leadingLines = 0
    private var headings = emptyList<MarkdownHeading>()
    private var chapters = emptyList<MarkdownChapter>()
    private var folded = emptySet<Int>()
    private var chapterPreview: ChapterPreview? = null
    private var previewChapters = emptyList<ShownChapter>()
    private var bodyChapters = emptyList<ShownChapter>()
    private var markdownPreviewScale = 1f
    private var editingMarkdown = false
    private var lastPreviewTouch: Pair<Float, Float>? = null
    private var lastBodyTouch: Pair<Float, Float>? = null
    private var inlineImageJob: Job? = null
    /**
     * Source offset of the cursor when Markdown editing ended and its line's distance from the top
     * of the visible area, so the preview shows that line at the same height.
     */
    private var previewAnchor: Pair<Int, Int>? = null
    /** Cursor in the Markdown source when editing last ended, where images get inserted. */
    private var lastSourceCursor: Int? = null
    private var lastContentTouchY = -1f
    private var keyboardVisible = false
    private var pendingWidgetOffset: Int? = null
    // Set when a tap opened a link, so the same tap does not also start editing the source
    private var previewLinkTapped = false

    private val isMarkdown: Boolean
        get() = notallyModel.format == NoteFormat.MARKDOWN

    private val canFormatText: Boolean
        get() = canEdit && notallyModel.format == NoteFormat.TEXT

    /** What the preview was rendered with. */
    private var markdownPreviewLook = MarkdownLook()
    private var look = MarkdownLook()

    private val noteStyle: NoteStyle
        get() = if (isMarkdown) preferences.getNoteStyle(notallyModel.id) else NoteStyle.STANDARD

    private val chapterMargin: Int
        get() = look.style.margin.dp

    /** The views in the font of the note, with the font and text size they have by default. */
    private val styledTexts by lazy {
        binding
            .run {
                listOf(EnterTitle, StickyChapterTitle, TableOfContents, EnterBody, MarkdownPreview)
            }
            .associateWith { it.typeface to it.textSize }
    }

    /** Applies the style to everything but the text itself, which uses [look] when rendered. */
    private fun applyNoteStyle() {
        look = noteStyle.look(this, colorInt, drawn = true)
        val titles = listOf(binding.EnterTitle, binding.StickyChapterTitle)
        styledTexts.forEach { (view, default) ->
            val (font, textSize) = default
            val style = look.style
            view.typeface =
                (if (view in titles) style.titleFont(this) else style.font(this)) ?: font
            view.setTextSize(TypedValue.COMPLEX_UNIT_PX, textSize * style.textScale)
        }
        binding.apply {
            // The same for both, so switching between them does not move the text
            for (view in listOf(EnterBody, MarkdownPreview)) {
                view.setLineSpacing(0f, look.style.lineSpacing)
            }
            val margin = look.style.margin.dp
            listOf(EnterTitle, StickyChapterTitle, Date.parent as View, LabelGroup)
                .plus(listOf(TableOfContents, EnterBody))
                .forEach { it.updatePaddingRelative(start = margin, end = margin) }
            // The start depends on the chapters, see displayChapters
            MarkdownPreview.updatePaddingRelative(end = margin)
        }
    }

    /** Shows the note again after its style or color changed. */
    private fun restyleNote() {
        val previous = look
        applyNoteStyle()
        if (look == previous) return
        updateMarkdownPreview()
        scheduleLiveStyle()
    }

    override fun setColor() {
        super.setColor()
        // Before that, the note is not shown yet
        if (markdownPreviewSource != null) restyleNote()
    }

    override fun configureUI() {
        // Input fields break lines in a simpler way, use it for both to wrap at the same words
        binding.MarkdownPreview.breakStrategy = binding.EnterBody.breakStrategy
        binding.MarkdownPreview.hyphenationFrequency = binding.EnterBody.hyphenationFrequency
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            // Input fields otherwise raise every line to a minimum, also the low blank lines
            binding.EnterBody.isLocalePreferredLineHeightForMinimumUsed = false
        }
        for (button in listOf(binding.ExpandChapters, binding.CollapseChapters)) {
            TooltipCompat.setTooltipText(button, button.contentDescription)
        }
        binding.ExpandChapters.setOnClickListener { saveFolds(emptySet()) }
        binding.CollapseChapters.setOnClickListener {
            saveFolds(chapters.mapTo(mutableSetOf()) { it.start })
        }
        binding.FloatingContents.setOnClickListener { showContentsMenu() }
        setupStickyChapter()
        binding.BottomAppBarLayout.addOnLayoutChangeListener { bar, _, _, _, _, _, _, _, _ ->
            binding.FloatingContents.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                bottomMargin = bar.height + 16.dp
            }
        }
        binding.EnterTitle.setOnNextAction {
            if (isMarkdown) startBodyEditing() else binding.EnterBody.requestFocus()
        }

        if (notallyModel.isNewNote && !isMarkdown) {
            binding.EnterBody.requestFocus()
        }
    }

    override fun toggleCanEdit(mode: NoteViewMode) {
        super.toggleCanEdit(mode)
        textFormatMenu.isVisible = canFormatText
        when {
            mode == NoteViewMode.EDIT && !isMarkdown ->
                if (!viewModeToggled) showKeyboard(binding.EnterBody)
            mode == NoteViewMode.EDIT -> Unit
            binding.EnterBody.isFocused -> hideKeyboard(binding.EnterBody)
        }
        if (!canEdit) stopMarkdownEditing()
        binding.EnterBody.setCanEdit(mode == NoteViewMode.EDIT)
        setupEditor()
        updateMarkdownPreview()
    }

    override fun onKeyboardVisibilityChanged(visible: Boolean) {
        val dismissed = keyboardVisible && !visible
        keyboardVisible = visible
        if (dismissed) stopMarkdownEditing()
    }

    /**
     * @param sourceOffset cursor position in the source, the end of the body if `null`
     * @param anchorY keeps the cursor's line this far below the top of the visible area
     */
    private fun startBodyEditing(sourceOffset: Int? = null, anchorY: Int? = null) {
        if (isMarkdown) {
            if (!canEdit) return
            editingMarkdown = true
            updateMarkdownPreview()
        }
        binding.EnterBody.apply {
            requestFocus()
            if (canEdit) {
                val cursor = sourceOffset?.coerceIn(0, length()) ?: length()
                setSelection(cursor)
                if (isMarkdown) {
                    // Style before the first frame, else the text changes its height right after
                    removeCallbacks(liveStyleRunnable)
                    applyLiveStyle()
                }
                holdCursorLine(cursor, anchorY)
                showKeyboard(this)
            }
        }
    }

    private var lineHold: LineHold? = null

    /**
     * Keeps the line of [offset] in the editor at the same height on screen while the keyboard
     * opens and images load.
     *
     * @param anchorY its distance from the top of the visible area, by default where it is now
     */
    private fun holdCursorLine(offset: Int, anchorY: Int? = null) {
        releaseLine()
        lineHold = LineHold(offset, anchorY)
    }

    private fun releaseLine() {
        lineHold?.release()
        lineHold = null
    }

    /**
     * Places the line before every frame is drawn, so no frame shows it elsewhere. If the keyboard
     * would cover it, it moves up along with the keyboard.
     */
    private inner class LineHold(private val offset: Int, private var anchorY: Int?) :
        ViewTreeObserver.OnPreDrawListener {
        private val scroll = binding.ScrollView
        private val timeout = Runnable { releaseLine() }

        init {
            scroll.isHeld = true
            scroll.viewTreeObserver.addOnPreDrawListener(this)
            scroll.postDelayed(timeout, KEYBOARD_SETTLE_MS)
        }

        override fun onPreDraw(): Boolean {
            val y = anchorY ?: lineViewportY(binding.EnterBody, offset) ?: return true
            anchorY = y
            val goal = visibleLineY(binding.EnterBody, offset, y)
            keepLineAt(binding.EnterBody, offset, goal)
            return true
        }

        fun release() {
            scroll.removeCallbacks(timeout)
            scroll.viewTreeObserver.removeOnPreDrawListener(this)
            scroll.isHeld = false
        }
    }

    private val View.screenY: Int
        get() = IntArray(2).also { getLocationOnScreen(it) }[1]

    /** Height of the visible area. The bottom bar overlaps the end of the scroll view. */
    private val visibleHeight: Int
        get() {
            val scroll = binding.ScrollView
            val bar = binding.BottomAppBarLayout
            return if (bar.isShown) minOf(scroll.height, bar.screenY - scroll.screenY)
            else scroll.height
        }

    /**
     * The height closest to [y] at which the line of [offset] is fully visible, with a margin. An
     * image line is shown whole instead.
     */
    private fun visibleLineY(view: TextView, offset: Int, y: Int): Int {
        val layout = view.layout ?: return y
        val line = layout.getLineForOffset(offset.coerceIn(0, layout.text.length))
        val height = layout.getLineBottom(line) - layout.getLineTop(line)
        val visible = visibleHeight
        // By the text height: a line holding an image is as tall as the image
        val margin = view.lineHeight * 2
        val top = chapterInset(view.contentY(line))
        if (height > margin) {
            // An image: show it whole, centered, or from its top if it is taller than the space
            return when {
                y >= top && y + height <= visible -> y
                height < visible - top -> (top + visible - height) / 2
                else -> top
            }
        }
        return y.coerceIn(top, (visible - height - margin).coerceAtLeast(top))
    }

    /** Distance of [view] from the top of the scrolled content. */
    private fun View.topInScrollContent(): Int {
        var y = 0
        var view: View = this
        while (true) {
            y += view.top
            val parent = view.parent as? View ?: return y
            if (parent === binding.ScrollView) return y
            view = parent
        }
    }

    /** Distance of the top of [line] from the top of the scrolled content. */
    private fun TextView.contentY(line: Int) =
        topInScrollContent() + totalPaddingTop + layout.getLineTop(line)

    /** Distance of the line of [offset] from the top of the visible area, if laid out. */
    private fun lineViewportY(view: TextView, offset: Int): Int? {
        val layout = view.layout ?: return null
        val line = layout.getLineForOffset(offset.coerceIn(0, layout.text.length))
        return view.contentY(line) - binding.ScrollView.scrollY
    }

    /**
     * Scrolls so the line of [offset] in [view] is [viewportY] below the top of the visible area.
     */
    private fun keepLineAt(view: TextView, offset: Int, viewportY: Int) {
        val layout = view.layout ?: return
        val line = layout.getLineForOffset(offset.coerceIn(0, layout.text.length))
        binding.ScrollView.scrollTo(0, (view.contentY(line) - viewportY).coerceAtLeast(0))
    }

    /** @param offset of the heading in the text shown */
    private class ShownChapter(val title: String, val offset: Int)

    private fun MarkdownTocEntry.shown(offset: Int) =
        ShownChapter(
            // The heading itself only has a number if they are turned on
            if (tocDepth > 0) getString(R.string.table_of_contents_entry, number, heading.title)
            else heading.title,
            offset,
        )

    private val shownChapters: List<ShownChapter>
        get() = if (binding.MarkdownPreview.isVisible) previewChapters else bodyChapters

    /** Keeps the current chapter readable above the text, a tap scrolls back to its heading. */
    private fun setupStickyChapter() {
        binding.StickyChapter.setOnClickListener {
            stickyChapterAt(binding.ScrollView.scrollY)?.let { chapter ->
                releaseLine()
                binding.ScrollView.smoothScrollTo(0, chapter.top)
            }
        }
        binding.ScrollView.apply {
            coveredTop = ::chapterInset
            // A fling scrolls after onPreDraw, a changed text or layout does not scroll at all
            setOnScrollChangeListener(
                NestedScrollView.OnScrollChangeListener { _, _, _, _, _ -> updateStickyChapter() }
            )
            viewTreeObserver.addOnPreDrawListener {
                updateStickyChapter()
                true
            }
        }
    }

    private fun updateStickyChapter() {
        val chapter = stickyChapterAt(binding.ScrollView.scrollY)
        binding.StickyChapter.isInvisible = chapter == null
        if (chapter == null) return
        binding.StickyChapter.translationY = chapter.shift.toFloat()
        val title = shownChapters[chapter.index].title
        binding.StickyChapterTitle.apply { if (text.toString() != title) text = title }
    }

    /** The chapter to show above the text once it is scrolled to [scrollY], if any. */
    private fun stickyChapterAt(scrollY: Int): StickyHeading? {
        val chapters = shownChapters
        val view =
            if (binding.MarkdownPreview.isVisible) binding.MarkdownPreview else binding.EnterBody
        val layout = view.layout
        if (chapters.isEmpty() || layout == null) return null
        val text = layout.text
        val headings = chapters.map { chapter ->
            val start = chapter.offset.coerceAtMost(text.length)
            val end = TextUtils.indexOf(text, '\n', start).let { if (it < 0) text.length else it }
            view.contentY(layout.getLineForOffset(start))..view.contentY(
                    layout.getLineForOffset(end) + 1
                )
        }
        val end = view.contentY(layout.lineCount)
        return stickyHeading(headings, end, scrollY, binding.StickyChapter.height)
    }

    /** Space the line at [contentY] needs above it, so the current chapter does not cover it. */
    private fun chapterInset(contentY: Int): Int =
        if (stickyChapterAt(contentY) == null) 0 else binding.StickyChapter.height

    /** Scrolls what is at [contentY] to the top, but not below the current chapter. */
    private fun scrollToLine(contentY: Int) =
        binding.ScrollView.scrollTo(0, contentY - chapterInset(contentY))

    /** Shows the line edited last at the height it had in the editor, see [previewAnchor]. */
    private fun applyPreviewAnchor(): Boolean {
        val (sourceOffset, viewportY) = previewAnchor ?: return false
        previewAnchor = null
        val source = markdownPreviewSource ?: return false
        val rendered = markdownRenderedOffset(renderedMarkdown, source, sourceOffset)
        val visible = chapterPreview?.visibleOffset(rendered) ?: rendered
        binding.ScrollView.doOnPreDraw { keepLineAt(binding.MarkdownPreview, visible, viewportY) }
        return true
    }

    /**
     * Maps the tapped position in the rendered preview to the matching position in the Markdown
     * source, within the block it belongs to, see [markdownSourceOffset].
     *
     * @return the source offset and the tapped line's distance from the top of the visible area
     */
    private fun previewTapToSourceOffset(): Pair<Int, Int?>? {
        val (x, y) = lastPreviewTouch ?: return null
        val source = notallyModel.body.toString()
        if (renderedMarkdown.isEmpty() || source.isEmpty()) return null
        val visible = binding.MarkdownPreview.getOffsetForPosition(x, y).coerceAtLeast(0)
        val offset =
            (chapterPreview?.originalOffset(visible) ?: visible).coerceAtMost(
                renderedMarkdown.length
            )
        return markdownSourceOffset(renderedMarkdown, source, offset) to
            lineViewportY(binding.MarkdownPreview, visible)
    }

    /** Source offset and height of the first line of the preview that is fully visible. */
    private fun visiblePreviewLine(): Pair<Int, Int>? {
        val preview = binding.MarkdownPreview
        val layout = preview.layout ?: return null
        if (!preview.isVisible || renderedMarkdown.isEmpty()) return null
        val covered = if (binding.StickyChapter.isVisible) binding.StickyChapter.height else 0
        val top =
            binding.ScrollView.scrollY + covered -
                preview.topInScrollContent() -
                preview.totalPaddingTop
        var line = layout.getLineForVertical(top.coerceAtLeast(0))
        if (layout.getLineTop(line) < top && line < layout.lineCount - 1) line++
        val visible = layout.getLineStart(line)
        val offset =
            (chapterPreview?.originalOffset(visible) ?: visible).coerceAtMost(
                renderedMarkdown.length
            )
        val source = notallyModel.body.toString()
        return lineViewportY(preview, visible)?.let {
            markdownSourceOffset(renderedMarkdown, source, offset) to it
        }
    }

    /** Offset and height of the line of [cursor], or of the topmost visible line if off-screen. */
    private fun visibleBodyLine(cursor: Int?): Pair<Int, Int>? {
        val body = binding.EnterBody
        val layout = body.layout ?: return null
        cursor?.let { offset ->
            val y = lineViewportY(body, offset)
            if (y != null && y in 0 until binding.ScrollView.height) return offset to y
        }
        val top = binding.ScrollView.scrollY - body.topInScrollContent() - body.totalPaddingTop
        if (top < 0) return null
        val offset = layout.getLineStart(layout.getLineForVertical(top))
        return lineViewportY(body, offset)?.let { offset to it }
    }

    private fun stopMarkdownEditing() {
        if (!editingMarkdown) return
        lastSourceCursor = binding.EnterBody.selectionStart.takeIf { it >= 0 }
        releaseLine()
        editingMarkdown = false
        // The source stays when the keyboard closes
        if (notallyModel.isEditingSource) return
        previewAnchor = visibleBodyLine(lastSourceCursor)
        updateMarkdownPreview()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.apply {
            putInt(EXTRA_SELECTION_START, binding.EnterBody.selectionStart)
            putInt(EXTRA_SELECTION_END, binding.EnterBody.selectionEnd)
            putBoolean(EXTRA_EDITING_MARKDOWN, editingMarkdown)
        }
    }

    override fun startSearch() {
        super.startSearch()
        if (binding.MarkdownPreview.isVisible) displayChapters()
    }

    override fun endSearch() {
        super.endSearch()
        if (binding.MarkdownPreview.isVisible) displayChapters()
    }

    override suspend fun highlightSearchResults(search: String): Int {
        binding.EnterBody.clearHighlights()
        val inPreview = binding.MarkdownPreview.isVisible
        // Code in the preview keeps its spaces as NBSPs; match them like regular spaces
        val text =
            if (inPreview)
                (chapterPreview?.text ?: renderedMarkdown).toString().replace('\u00A0', ' ')
            else notallyModel.body.toString()
        searchResultIndices =
            if (search.isEmpty()) emptyList()
            else withContext(Dispatchers.Default) { text.findAllOccurrences(search) }
        if (inPreview) {
            highlightMarkdownPreview(-1)
        } else {
            binding.EnterBody.highlight(searchResultIndices, -1)
        }
        return searchResultIndices.size
    }

    override fun selectSearchResult(resultPos: Int) {
        if (binding.MarkdownPreview.isVisible) {
            highlightMarkdownPreview(resultPos)
            searchResultIndices.getOrNull(resultPos)?.let { (start, _) ->
                binding.MarkdownPreview.layout?.let { layout ->
                    scrollToLine(binding.MarkdownPreview.contentY(layout.getLineForOffset(start)))
                }
            }
            return
        }
        if (resultPos < 0) {
            binding.EnterBody.unselectHighlight()
            return
        }
        searchResultIndices.getOrNull(resultPos)?.let { (startIdx, endIdx) ->
            val selectedLineTop = binding.EnterBody.select(startIdx, endIdx)
            selectedLineTop?.let { binding.ScrollView.scrollTo(0, it) }
        }
    }

    private fun highlightMarkdownPreview(selectedIndex: Int) {
        if (!isInSearchMode()) return
        binding.MarkdownPreview.apply {
            text =
                SpannableString(chapterPreview?.text ?: renderedMarkdown).apply {
                    searchResultIndices.take(1000).forEachIndexed { index, (start, end) ->
                        if (end <= length) {
                            val color =
                                if (index == selectedIndex) highlightColor
                                else highlightColor.withAlpha(0.1f)
                            setSpan(
                                HighlightSpan(color),
                                start,
                                end,
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                            )
                        }
                    }
                }
        }
    }

    override fun setupListeners() {
        super.setupListeners()
        binding.ScrollView.apply {
            followsCursorOnly = true
            onTouchDown = ::releaseLine
            addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
                val body = binding.EnterBody
                // The keyboard opened after a tap into the text
                if (bottom - top < oldBottom - oldTop && lineHold == null && body.isFocused) {
                    val cursor = body.selectionEnd
                    val y = lineViewportY(body, cursor)
                    if (y != null && y in 0 until oldBottom - oldTop) holdCursorLine(cursor, y)
                }
            }
        }
        binding.EnterBody.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) stopMarkdownEditing()
        }
        binding.EnterBody.initHistory(changeHistory) { text ->
            val textChanged = !notallyModel.body.toString().contentEquals(text)
            notallyModel.body = text
            if (textChanged) {
                releaseLine()
                scheduleLiveStyle()
                if (binding.MarkdownPreview.isVisible) updateMarkdownPreview()
                else updateSearchResults(search.query)
                updateJumpButtonsVisibility()
            }
        }
    }

    override fun setupAdditionalListeners() {
        super.setupAdditionalListeners()
        repeatOnLifecycleScope {
            preferences.linedNotes.flow.collect { enabled ->
                binding.EnterBody.background =
                    if (enabled) NoteLinesDrawable(binding.EnterBody) else null
                binding.MarkdownPreview.background =
                    if (enabled) NoteLinesDrawable(binding.MarkdownPreview) else null
            }
        }
    }

    override fun setStateFromModel(savedInstanceState: Bundle?) {
        editingMarkdown = false
        super.setStateFromModel(savedInstanceState)
        pendingWidgetOffset =
            intent.getIntExtra(WidgetProvider.EXTRA_TEXT_OFFSET, -1).takeIf {
                savedInstanceState == null && it >= 0
            }
        updateEditText()
        if (!isMarkdown || markdownPreviewSource != null) scrollToWidgetRow()
        savedInstanceState?.let {
            val selectionStart = it.getInt(EXTRA_SELECTION_START, -1)
            val selectionEnd = it.getInt(EXTRA_SELECTION_END, -1)
            if (isMarkdown && it.getBoolean(EXTRA_EDITING_MARKDOWN, false)) {
                // Restore source editing after a configuration change instead of the preview
                binding.EnterBody.postOnAnimation {
                    startBodyEditing(selectionStart.takeIf { start -> start > -1 })
                }
            } else if (selectionStart > -1 && !isMarkdown) {
                binding.EnterBody.postOnAnimation {
                    binding.EnterBody.focusAndSelect(selectionStart, selectionEnd)
                }
            }
        }
    }

    /**
     * Shows the note scrolled like the widget it was opened from, with the tapped row in view.
     * Widget offsets refer to the displayed text, including any Markdown rendering. A tapped link
     * to a chapter shows that chapter instead.
     */
    private fun scrollToWidgetRow() {
        val widgetOffset = pendingWidgetOffset ?: return
        pendingWidgetOffset = null
        val link = intent.getStringExtra(WidgetProvider.EXTRA_CHAPTER_LINK)
        val linked = link?.takeIf { isMarkdown }?.let(headings::linkedBy)
        val original =
            linked?.start ?: if (isMarkdown) widgetOffset + leadingLines else widgetOffset
        if (isMarkdown) revealChapter(original, includeHeading = linked != null)
        val offset =
            if (isMarkdown) chapterPreview?.visibleOffset(original) ?: original else original
        val body = if (isMarkdown) binding.MarkdownPreview else binding.EnterBody
        binding.ScrollView.doOnPreDraw {
            val layout = body.layout ?: return@doOnPreDraw
            if (offset > layout.text.length || !body.isVisible) return@doOnPreDraw
            if (linked != null) {
                keepLineAt(body, offset, 0)
                flashParagraph(body, offset)
                return@doOnPreDraw
            }
            val rowY = body.contentY(layout.getLineForOffset(offset))
            val top = widgetTop(body, offset)
            // A widget that is not scrolled starts with the note, like the app with its title
            val topY = if (top == 0) 0 else body.contentY(layout.getLineForOffset(top))
            val y = rowY - topY + chapterInset(topY)
            // The text is larger than in the widget, prefer the whole row over the text at the top
            val end = TextUtils.indexOf(layout.text, '\n', offset)
            val rowEnd = if (end < 0) layout.text.length else end
            val rowHeight = body.contentY(layout.getLineForOffset(rowEnd)) - rowY
            val uncut = visibleLineY(body, rowEnd, y + rowHeight) - rowHeight
            keepLineAt(body, offset, visibleLineY(body, offset, uncut))
            flashParagraph(body, offset)
        }
    }

    /** Colors the paragraph at [offset] of [view] for a moment, so it is found at a glance. */
    private fun flashParagraph(view: TextView, offset: Int) {
        val content = binding.ContentLayout
        val color = getColorFromAttr(androidx.appcompat.R.attr.colorPrimary)
        val highlight = ParagraphHighlight(view, offset, color.withAlpha(0.25f))
        content.background = highlight
        // Not a start delay, which is skipped where animations are turned off
        content.postDelayed(
            {
                ValueAnimator.ofInt(255, 0).apply {
                    duration = FLASH_FADE_MS
                    addUpdateListener { highlight.alpha = it.animatedValue as Int }
                    doOnEnd { content.background = null }
                    start()
                }
            },
            FLASH_MS,
        )
    }

    /**
     * The offset in the text of [body] that was at the top of the widget when the row at [offset]
     * was tapped, found by laying out the text above as the widget does.
     */
    private fun widgetTop(body: TextView, offset: Int): Int {
        val screen = binding.Toolbar.screenY..binding.root.screenY + binding.root.height
        val space = WidgetProvider.spaceAboveTappedRow(this, intent, screen)
        val row = intent.sourceBounds
        if (space == null || row == null) return offset
        val text = body.text
        // The number of a heading is in front of its offset
        val rowStart = if (offset == 0) 0 else TextUtils.lastIndexOf(text, '\n', offset - 1) + 1
        if (rowStart == 0) return offset
        // More than fits on a screen, the text further up does not matter
        val from =
            TextUtils.lastIndexOf(text, '\n', (rowStart - MAX_WIDGET_TEXT).coerceAtLeast(0)) + 1
        val paint = TextPaint(body.paint)
        paint.typeface = Typeface.create(look.style.widgetFont, Typeface.NORMAL)
        paint.textSize =
            TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_SP,
                notallyModel.textSize.displayBodySize * look.style.widgetTextScale,
                resources.displayMetrics,
            )
        val width = (row.width() - 2 * WIDGET_PADDING_DP.dp).coerceAtLeast(1)
        // Without the line break before the row, which would add an empty line
        val above =
            StaticLayout.Builder.obtain(text, minOf(from, rowStart - 1), rowStart - 1, paint, width)
                .setLineSpacing(0f, look.style.widgetLineSpacing)
                .build()
        return above.getLineStart(above.getLineForVertical((above.height - space).coerceAtLeast(0)))
    }

    private fun updateEditText() {
        applyNoteStyle()
        binding.EnterBody.text = notallyModel.body
        setupEditor()
        updateMarkdownPreview()
        scheduleLiveStyle()
    }

    private val liveEditing: Boolean
        get() = isMarkdown && !notallyModel.isEditingSource

    private var liveRanges: Pair<String, List<LiveRange>>? = null
    private val liveStyleRunnable = Runnable { applyLiveStyle() }

    /** Restyles once the current text or cursor change is done, see [applyLiveStyle]. */
    private fun scheduleLiveStyle() {
        binding.EnterBody.removeCallbacks(liveStyleRunnable)
        binding.EnterBody.post(liveStyleRunnable)
    }

    /**
     * Shows Markdown in its rendered look while editing, with the syntax visible only on the lines
     * holding the cursor. The text itself stays the Markdown source.
     */
    private fun applyLiveStyle() {
        val text = binding.EnterBody.text ?: return
        // Restyling changes line heights: keep the cursor line where it is on screen
        val cursor = binding.EnterBody.selectionStart
        val anchorY =
            lineViewportY(binding.EnterBody, cursor)?.takeIf {
                binding.EnterBody.isShown && it in 0 until binding.ScrollView.height
            }
        val source = text.toString()
        val ranges =
            if (!isMarkdown) emptyList()
            else
                liveRanges?.takeIf { it.first == source }?.second
                    ?: markdownLiveRanges(source).also { liveRanges = source to it }
        val titles = ranges.headings(source)
        bodyChapters = titles.tableOfContents(contentsDepth).map { it.shown(it.heading.start) }
        if (liveEditing) {
            applyMarkdownLiveStyle(
                text,
                ranges,
                binding.EnterBody.selectionStart.coerceAtLeast(0),
                binding.EnterBody.selectionEnd.coerceAtLeast(0),
                preferences.markdownBlankLineScale,
                titles.tableOfContents(tocDepth).associate {
                    it.heading.start to it.prefix(this, look).toString()
                },
                look,
            )
        } else removeMarkdownLiveStyle(text)
        refreshInlineImages()
        if (anchorY != null && lineHold == null) {
            binding.ScrollView.doOnPreDraw { keepLineAt(binding.EnterBody, cursor, anchorY) }
        }
    }

    /**
     * Markdown cycles through three steps: read only, editing in the rendered look, editing the
     * source. The text stays where it is on screen.
     */
    override fun toggleViewMode() {
        when {
            notallyModel.sourceIsNext -> showSource()
            notallyModel.isEditingSource -> {
                lastSourceCursor = binding.EnterBody.selectionStart.takeIf { it >= 0 }
                releaseLine()
                previewAnchor = visibleBodyLine(lastSourceCursor)
                editingMarkdown = false
                super.toggleViewMode()
                notallyModel.showSource = false
            }
            else -> super.toggleViewMode()
        }
    }

    private fun showSource() {
        val line = if (editingMarkdown) null else visiblePreviewLine()
        notallyModel.showSource = true
        updateToggleViewMode()
        updateMarkdownPreview()
        binding.EnterBody.removeCallbacks(liveStyleRunnable)
        applyLiveStyle()
        line?.let { (offset, y) -> holdCursorLine(offset, y) }
        binding.EnterBody.post { relayoutBody() }
    }

    override fun extraNoteActions(): List<Action> =
        listOfNotNull(
            Action(
                R.string.note_format,
                R.drawable.text_format,
                label =
                    getString(R.string.note_format_action, getString(notallyModel.format.label)),
            ) {
                chooseNoteFormat()
                true
            },
            if (isMarkdown) {
                Action(
                    R.string.note_style,
                    R.drawable.change_color,
                    label = getString(R.string.note_style_action, getString(noteStyle.textResId)),
                ) {
                    chooseNoteStyle()
                    true
                }
            } else null,
            if (isMarkdown) {
                Action(R.string.table_of_contents_settings, R.drawable.toc) {
                    chooseChapterOptions()
                    true
                }
            } else null,
        )

    private fun chooseNoteStyle() {
        val styles = NoteStyle.entries
        val names = styles.map { style ->
            SpannableString(getString(style.textResId)).apply {
                style.titleFont(this@EditNoteActivity)?.let {
                    setSpan(FontSpan(it), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.note_style)
            .setSingleChoiceItems(
                names.toTypedArray<CharSequence>(),
                styles.indexOf(noteStyle),
            ) { dialog, selection ->
                dialog.dismiss()
                lifecycleScope.launch {
                    if (!saveNewNote()) return@launch
                    val id = notallyModel.id
                    preferences.setNoteStyle(id, styles[selection])
                    restyleNote()
                    WidgetProvider.sendBroadcast(this@EditNoteActivity, longArrayOf(id))
                }
            }
            .setCancelButton()
            .show()
    }

    /**
     * Gives a new note its ID, before a setting can be remembered for it.
     *
     * @return whether the note has an ID now
     */
    private suspend fun saveNewNote(): Boolean {
        if (notallyModel.id != 0L) return true
        return try {
            saveNote()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            log("EditNoteActivity", throwable = e)
            showToast(R.string.note_save_failed)
            false
        }
    }

    private val tocDepth: Int
        get() = preferences.getMarkdownTocDepth(notallyModel.id)

    /** The chapters to choose from or to show while scrolling, also without numbers in the text. */
    private val contentsDepth: Int
        get() = tocDepth.takeIf { it > 0 } ?: DEFAULT_TOC_DEPTH

    private fun chooseChapterOptions() {
        val options =
            (0..MAX_TOC_DEPTH).map { depth ->
                when (depth) {
                    0 -> getString(R.string.off)
                    1 -> getString(R.string.toc_main_headings)
                    else ->
                        getString(R.string.toc_levels, depth, List(depth) { 1 }.joinToString("."))
                }
            }
        val dialog = DialogMarkdownNavigationBinding.inflate(layoutInflater)
        val id = notallyModel.id
        dialog.folding.isChecked = preferences.chaptersEnabled(id)
        dialog.floating.isChecked = preferences.floatingTocEnabled(id)
        options.forEachIndexed { index, label ->
            val button =
                MaterialRadioButton(this).apply {
                    this.id = View.generateViewId()
                    text = label
                    minHeight = 48.dp
                }
            dialog.depth.addView(button)
            if (index == tocDepth) dialog.depth.check(button.id)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.table_of_contents_settings)
            .setView(dialog.root)
            .setPositiveButton(R.string.save) { _, _ ->
                val depth =
                    dialog.depth.indexOfChild(
                        dialog.depth.findViewById(dialog.depth.checkedRadioButtonId)
                    )
                setChapterOptions(depth, dialog.folding.isChecked, dialog.floating.isChecked)
            }
            .setCancelButton()
            .show()
    }

    private fun setChapterOptions(depth: Int, folding: Boolean, floating: Boolean) {
        lifecycleScope.launch {
            if (!saveNewNote()) return@launch
            val id = notallyModel.id
            preferences.setMarkdownTocDepth(id, depth)
            preferences.setChapterOptions(id, folding, floating)
            displayChapters()
            scheduleLiveStyle()
            // A section index can refer to a different heading after changing depth.
            sendBroadcast(
                WidgetProvider.getWidgetShowSectionIntent(id, -1)
                    .setClass(this@EditNoteActivity, WidgetProvider::class.java)
            )
        }
    }

    override fun onRestart() {
        super.onRestart()
        if (binding.MarkdownPreview.isVisible && !isInSearchMode() && folded != savedFolds())
            displayChapters()
    }

    private fun savedFolds() =
        preferences.foldedChapters(notallyModel.id, markdownPreviewSource.hashCode()).mapTo(
            HashSet()
        ) {
            it + leadingLines
        }

    private fun displayChapters() {
        folded = savedFolds()
        val entries =
            if (binding.MarkdownPreview.isVisible) headings.tableOfContents(tocDepth)
            else emptyList()
        val foldable =
            if (
                binding.MarkdownPreview.isVisible &&
                    !isInSearchMode() &&
                    preferences.chaptersEnabled(notallyModel.id)
            )
                chapters
            else emptyList()
        binding.ChapterControls.isVisible = foldable.isNotEmpty()
        binding.ExpandChapters.isEnabled = foldable.any { it.start in folded }
        binding.CollapseChapters.isEnabled = foldable.any { it.start !in folded }
        chapterPreview =
            if (foldable.isEmpty() && entries.isEmpty()) null
            else
                ChapterPreview(
                    this,
                    renderedMarkdown,
                    entries,
                    foldable,
                    folded,
                    look,
                    ::chapterArrow,
                    ::chapterToggle,
                )
        previewChapters =
            headings
                .tableOfContents(contentsDepth)
                .filterNot { chapterPreview?.isFolded(it.heading.start) == true }
                .map { entry ->
                    val start = entry.heading.start
                    entry.shown(chapterPreview?.visibleOffset(start) ?: start)
                }
        // Reserve the normal text inset for the arrows, including on wrapped headings.
        val margin = chapterMargin
        binding.MarkdownPreview.updatePaddingRelative(start = if (foldable.isEmpty()) margin else 0)
        if (foldable.isNotEmpty()) {
            chapterPreview?.text?.apply {
                // It replaces the padding, so it must come before every other leading margin:
                // Android draws them in span order, quote stripes would otherwise touch the edge.
                setSpan(
                    LeadingMarginSpan.Standard(margin),
                    0,
                    length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE or Spanned.SPAN_PRIORITY,
                )
            }
        }
        binding.MarkdownPreview.text = chapterPreview?.text ?: renderedMarkdown
        updateTableOfContents(entries)
        binding.MarkdownPreview.doOnLayout { updateJumpButtonsVisibility() }
    }

    /** Folds or unfolds [chapter] when its arrow or heading number is tapped. */
    private fun chapterToggle(chapter: MarkdownChapter, collapsed: Boolean): ClickableSpan =
        object : ClickableSpan() {
            override fun onClick(widget: View) {
                previewLinkTapped = true
                saveFolds(if (collapsed) folded - chapter.start else folded + chapter.start)
            }

            // Keep the look of the arrow and the heading, no link color or underline
            override fun updateDrawState(ds: TextPaint) {
                ds.isUnderlineText = false
            }
        }

    private fun chapterArrow(chapter: MarkdownChapter, collapsed: Boolean): CharSequence {
        val symbol = getString(if (collapsed) R.string.chapter_closed else R.string.chapter_open)
        val label =
            getString(
                if (collapsed) R.string.chapter_expand else R.string.chapter_collapse,
                chapter.title,
            )
        val toggle = chapterToggle(chapter, collapsed)
        return SpannableString(symbol).apply {
            setSpan(
                LeadingMarginSpan.Standard(-chapterMargin, 0),
                0,
                length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            setSpan(ChapterArrowSpan(chapterMargin), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(TtsSpan.TextBuilder(label).build(), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            setSpan(toggle, 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun saveFolds(next: Set<Int>) {
        if (folded == next) return
        val id = notallyModel.id
        preferences.setFoldedChapters(
            id,
            markdownPreviewSource.hashCode(),
            next.mapTo(HashSet()) { it - leadingLines },
        )
        displayChapters()
        WidgetProvider.sendBroadcast(this, longArrayOf(id))
    }

    private fun revealChapter(offset: Int, includeHeading: Boolean) {
        if (chapterPreview != null && folded.isNotEmpty())
            saveFolds(chapters.revealedAt(offset, folded, includeHeading))
    }

    private fun showContentsMenu() {
        val entries = headings.tableOfContents(contentsDepth)
        val labels = entries.map { (heading, number, indent) ->
            "\u2003".repeat(indent) +
                getString(R.string.table_of_contents_entry, number, heading.title)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.table_of_contents_settings)
            .setItems(labels.toTypedArray()) { _, index ->
                scrollToPreviewOffset(entries[index].heading.start)
            }
            .setCancelButton()
            .show()
    }

    private fun updateTableOfContents(entries: List<MarkdownTocEntry> = emptyList()) {
        val toc = binding.TableOfContents
        binding.FloatingContents.isVisible =
            binding.MarkdownPreview.isVisible &&
                !isInSearchMode() &&
                headings.isNotEmpty() &&
                preferences.floatingTocEnabled(notallyModel.id)
        toc.isVisible = entries.isNotEmpty()
        if (entries.isEmpty()) {
            toc.text = null
            return
        }
        val text = SpannableStringBuilder()
        text.append(getString(R.string.table_of_contents))
        text.setSpan(StyleSpan(Typeface.BOLD), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        entries.forEach { (heading, number, indent) ->
            text.append('\n')
            val start = text.length
            text.append(getString(R.string.table_of_contents_entry, number, heading.title))
            text.setSpan(
                object : ClickableSpan() {
                    override fun onClick(widget: View) = scrollToPreviewOffset(heading.start)

                    // Keeps the note's text color instead of the link color
                    override fun updateDrawState(ds: TextPaint) {
                        ds.isUnderlineText = false
                    }
                },
                start,
                text.length,
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            if (indent > 0) {
                text.setSpan(
                    LeadingMarginSpan.Standard(indent * 16.dp),
                    start,
                    text.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }
        toc.text = text
        toc.movementMethod = android.text.method.LinkMovementMethod.getInstance()
    }

    /** @param flash whether to color the text there for a moment */
    private fun scrollToPreviewOffset(offset: Int, flash: Boolean = false) {
        if (notallyModel.isEditingSource) {
            val source = notallyModel.body.toString()
            val heading = markdownSourceOffset(renderedMarkdown, source, offset)
            releaseLine()
            keepLineAt(binding.EnterBody, heading, 0)
            return
        }
        if (editingMarkdown) {
            hideKeyboard(binding.EnterBody)
            stopMarkdownEditing()
            binding.ScrollView.post { scrollToPreviewOffset(offset) }
            return
        }
        revealChapter(offset, includeHeading = true)
        binding.MarkdownPreview.doOnLayout {
            val layout = binding.MarkdownPreview.layout ?: return@doOnLayout
            val visibleOffset = chapterPreview?.visibleOffset(offset) ?: offset
            val line = layout.getLineForOffset(visibleOffset)
            binding.ScrollView.smoothScrollTo(
                0,
                binding.MarkdownPreview.top + layout.getLineTop(line),
            )
            if (flash) flashParagraph(binding.MarkdownPreview, visibleOffset)
        }
    }

    private fun chooseNoteFormat() {
        val formats = NoteFormat.entries
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.note_format)
            .setSingleChoiceItems(
                formats.map { getString(it.label) }.toTypedArray(),
                formats.indexOf(notallyModel.format),
            ) { dialog, selection ->
                dialog.dismiss()
                val previous = notallyModel.format
                val next = formats[selection]
                if (next == previous) return@setSingleChoiceItems
                lifecycleScope.launch {
                    val previousBody = notallyModel.convertFormat(next)
                    try {
                        saveNote()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        notallyModel.format = previous
                        notallyModel.body = previousBody
                        log("EditNoteActivity", throwable = e)
                        showToast(R.string.note_save_failed)
                    }
                    initBottomMenu()
                    updateToggleViewMode()
                    editingMarkdown = false
                    updateEditText()
                    // Undo would restore the other format's text under the new format
                    changeHistory.reset()
                }
            }
            .setCancelButton()
            .show()
    }

    private val NoteFormat.label: Int
        get() =
            when (this) {
                NoteFormat.TEXT -> R.string.note_format_text
                NoteFormat.MARKDOWN -> R.string.note_format_markdown
            }

    private fun updateMarkdownPreview() {
        val showPreview = isMarkdown && !editingMarkdown && !notallyModel.isEditingSource
        val visibilityChanged = binding.MarkdownPreview.isVisible != showPreview
        fun swapViews() {
            binding.EnterBody.isVisible = !showPreview
            binding.MarkdownPreview.isVisible = showPreview
        }
        // Coming from the editor its text stays until the changed preview is ready
        val swapLater =
            showPreview &&
                visibilityChanged &&
                renderedMarkdown.isNotEmpty() &&
                (notallyModel.body.toString() != markdownPreviewSource ||
                    look != markdownPreviewLook)
        if (!swapLater) swapViews()
        if (showPreview) {
            val source = notallyModel.body.toString()
            val blankLineScale = preferences.markdownBlankLineScale
            val look = look
            if (
                source == markdownPreviewSource &&
                    blankLineScale == markdownPreviewScale &&
                    look == markdownPreviewLook
            ) {
                if (!visibilityChanged) return
                // Unchanged source: show the cached rendering at once so the scroll position stays
                markdownPreviewJob?.cancel()
                displayChapters()
                applyPreviewAnchor()
                if (isInSearchMode()) updateSearchResults(search.query)
                binding.MarkdownPreview.doOnLayout { updateJumpButtonsVisibility() }
                return
            }
            markdownPreviewJob?.cancel()
            markdownPreviewSource = null
            val scrollY = binding.ScrollView.scrollY
            val imageWidth = previewTextWidth()
            // Keep the previous rendering until the new one is ready, so the content does not
            // collapse and reset the scroll position
            markdownPreviewJob = lifecycleScope.launch {
                val (rendered, titles, sections) =
                    withContext(Dispatchers.IO) {
                        val text =
                            InlineImages.render(
                                this@EditNoteActivity,
                                renderMarkdown(
                                    source,
                                    blankLineScale,
                                    leadingBlankLines = true,
                                    look,
                                ),
                                imageWidth,
                            )
                        val titles = text.markdownHeadings()
                        Triple(text, titles, text.markdownChapters(titles))
                    }
                markdownPreviewSource = source
                markdownPreviewScale = blankLineScale
                markdownPreviewLook = look
                renderedMarkdown = rendered
                leadingLines = rendered.takeWhile { it == '\n' }.length
                headings = titles
                chapters = sections
                searchResultIndices = emptyList()
                if (swapLater) swapViews()
                displayChapters()
                scrollToWidgetRow()
                if (isInSearchMode()) updateSearchResults(search.query)
                val anchored = applyPreviewAnchor()
                binding.MarkdownPreview.doOnLayout {
                    if (!anchored) binding.ScrollView.scrollTo(0, scrollY)
                    updateJumpButtonsVisibility()
                }
            }
        } else if (visibilityChanged) {
            markdownPreviewJob?.cancel()
            // They stay in their place, vanishing buttons would make the toolbar restless
            if (isMarkdown) {
                binding.ExpandChapters.isEnabled = false
                binding.CollapseChapters.isEnabled = false
            } else binding.ChapterControls.isVisible = false
            // The table of contents stays above the editor, so the text below does not move up
            if (isMarkdown) binding.FloatingContents.isVisible = false else updateTableOfContents()
            if (isInSearchMode()) updateSearchResults(search.query)
            binding.EnterBody.doOnLayout { updateJumpButtonsVisibility() }
        }
    }

    /**
     * Width of the preview text. Opened from a widget, the first rendering starts before layout, so
     * fall back to the screen width instead of leaving the image markers as text.
     */
    private fun previewTextWidth(): Int {
        val view = binding.MarkdownPreview
        val width =
            view.width.takeIf { it > 0 }
                ?: binding.ScrollView.width.takeIf { it > 0 }
                ?: resources.displayMetrics.widthPixels
        // With foldable chapters the start padding moves into a margin span of the same size
        return width - chapterMargin - view.paddingEnd
    }

    private fun bodyTextWidth(): Int {
        val view = binding.EnterBody
        // Not laid out until editing starts, the preview has the same width
        val width = view.width.takeIf { it > 0 } ?: binding.MarkdownPreview.width
        return width - view.totalPaddingLeft - view.totalPaddingRight
    }

    /**
     * Shows the inline images in the editor, in place of their markers. This also holds for the
     * Markdown source, as a marker is nothing to edit by hand.
     */
    private var imageDeletionWatched = false

    /**
     * Deleting part of an image deletes all of it. Its marker is hidden behind the image, so a
     * backspace would otherwise leave a broken rest of it in the text.
     */
    private inner class WholeImageDeletion : TextWatcher {
        private var rest: IntRange? = null
        private var removing = false

        override fun beforeTextChanged(text: CharSequence, start: Int, count: Int, after: Int) {
            rest = null
            if (removing || count == 0 || after != 0 || text !is Spanned) return
            val end = start + count
            val image =
                text.getSpans(start, end, InlineImageSpan::class.java).firstOrNull {
                    val spanStart = text.getSpanStart(it)
                    val spanEnd = text.getSpanEnd(it)
                    // Only a partial deletion, a whole one leaves nothing behind
                    spanStart < end && spanEnd > start && (spanStart < start || spanEnd > end)
                } ?: return
            val spanStart = text.getSpanStart(image)
            val spanEnd = text.getSpanEnd(image)
            val overlap = minOf(spanEnd, end) - maxOf(spanStart, start)
            val from = minOf(spanStart, start)
            rest = from until from + (spanEnd - spanStart - overlap)
        }

        override fun onTextChanged(text: CharSequence, start: Int, before: Int, count: Int) {}

        override fun afterTextChanged(text: Editable) {
            val rest = rest ?: return
            this.rest = null
            if (rest.last >= text.length) return
            binding.EnterBody.post {
                val current = binding.EnterBody.text ?: return@post
                if (rest.last >= current.length) return@post
                // Only if it is still the rest of a marker, the text may have changed meanwhile
                val piece = current.substring(rest.first, rest.last + 1)
                if (!piece.contains("img:") && !piece.startsWith("![") && !piece.endsWith(")")) {
                    return@post
                }
                removing = true
                try {
                    current.delete(rest.first, rest.last + 1)
                } finally {
                    removing = false
                }
            }
        }
    }

    /**
     * Lays out the whole body anew. Android keeps drawing stale lines when an image or a styled
     * line changes height without a text change, so they overlap.
     */
    private fun relayoutBody() {
        binding.EnterBody.apply { breakStrategy = breakStrategy }
    }

    private fun refreshInlineImages() {
        val text = binding.EnterBody.text ?: return
        val existing = text.getSpans(0, text.length, InlineImageSpan::class.java)
        // Images always show, also in Markdown source: their marker is nothing to edit by hand
        val markers = InlineImages.find(text)
        fun Spanned.matches(span: InlineImageSpan, image: InlineImage) =
            getSpanStart(span) == image.start &&
                getSpanEnd(span) == image.end &&
                span.image.name == image.name &&
                span.image.widthPercent == image.widthPercent &&
                span.image.crop == image.crop
        var removed = false
        existing.forEach { span ->
            if (markers.none { text.matches(span, it) }) {
                text.removeSpan(span)
                removed = true
            }
        }
        if (removed) relayoutBody()
        val missing = markers.filter { image ->
            text.getSpans(image.start, image.end, InlineImageSpan::class.java).none {
                text.matches(it, image)
            }
        }
        if (missing.isEmpty()) return
        val width = bodyTextWidth()
        if (width <= 0) {
            binding.ScrollView.doOnLayout { if (bodyTextWidth() > 0) refreshInlineImages() }
            return
        }
        inlineImageJob?.cancel()
        inlineImageJob = lifecycleScope.launch {
            val spans =
                withContext(Dispatchers.IO) {
                    missing.mapNotNull { InlineImages.span(this@EditNoteActivity, it, width) }
                }
            val current = binding.EnterBody.text ?: return@launch
            val currentMarkers = InlineImages.find(current)
            // The text may have changed while loading, only show images whose marker is unchanged
            spans
                .filter { span ->
                    currentMarkers.any {
                        it.start == span.image.start &&
                            it.end == span.image.end &&
                            it.name == span.image.name &&
                            it.widthPercent == span.image.widthPercent &&
                            it.crop == span.image.crop
                    }
                }
                .forEach { current.setImage(it) }
            relayoutBody()
        }
    }

    /** The marker of the image at the last long-pressed position, in the note's source text. */
    private fun pressedImage(fromPreview: Boolean): InlineImage? {
        val (x, y) = (if (fromPreview) lastPreviewTouch else lastBodyTouch) ?: return null
        return sourceImageAt(fromPreview, x, y)
    }

    /** The marker in the note's source of the image shown at [x], [y], if any. */
    private fun sourceImageAt(fromPreview: Boolean, x: Float, y: Float): InlineImage? {
        val view = if (fromPreview) binding.MarkdownPreview else binding.EnterBody
        val text = view.text as? Spanned ?: return null
        val span = text.imageAt(view.getOffsetForPosition(x, y)) ?: return null
        return sourceImage(span, text, fromPreview)
    }

    private fun sourceImage(
        span: InlineImageSpan,
        text: Spanned,
        fromPreview: Boolean,
    ): InlineImage? {
        val source = binding.EnterBody.text ?: return null
        return if (fromPreview) {
            InlineImages.find(source, span.image.name, span.image.occurrence)
        } else {
            val start = text.getSpanStart(span)
            InlineImages.find(source).firstOrNull { it.start == start }
        }
    }

    /**
     * Resizes an image with two fingers. While pinching, only the drawing scales, the new width is
     * saved to the marker when the fingers lift.
     */
    private inner class ImagePinch(private val fromPreview: Boolean) :
        ScaleGestureDetector.SimpleOnScaleGestureListener() {
        val detector = ScaleGestureDetector(this@EditNoteActivity, this)
        private var image: InlineImage? = null
        private var span: InlineImageSpan? = null
        private var startWidth = 0
        private var startHeight = 0
        private var scale = 1f
        /** Set from the second finger until all fingers lift, so the text ignores the gesture. */
        var active = false
            private set

        private val view
            get() = if (fromPreview) binding.MarkdownPreview else binding.EnterBody

        fun onTouch(event: android.view.MotionEvent): Boolean {
            if (!canEdit) return false
            if (event.actionMasked == android.view.MotionEvent.ACTION_POINTER_DOWN) {
                val text = view.text as? Spanned
                val x = (event.getX(0) + event.getX(1)) / 2
                val y = (event.getY(0) + event.getY(1)) / 2
                if (text?.imageAt(view.getOffsetForPosition(x, y)) != null) {
                    active = true
                    // Keep the scroll view from taking over the gesture
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                    // The first finger already reached the text: stop its long press and selection
                    val cancel =
                        android.view.MotionEvent.obtain(event).apply {
                            action = android.view.MotionEvent.ACTION_CANCEL
                        }
                    view.onTouchEvent(cancel)
                    cancel.recycle()
                }
            }
            if (active) detector.onTouchEvent(event)
            val consumed = active
            if (
                event.actionMasked == android.view.MotionEvent.ACTION_UP ||
                    event.actionMasked == android.view.MotionEvent.ACTION_CANCEL
            ) {
                active = false
            }
            return consumed
        }

        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            val text = view.text as? Spanned ?: return false
            val pinched =
                text.imageAt(view.getOffsetForPosition(detector.focusX, detector.focusY))
                    ?: return false
            image = sourceImage(pinched, text, fromPreview) ?: return false
            span = pinched
            pinched.drawable.bounds.let {
                startWidth = it.width()
                startHeight = it.height()
            }
            scale = 1f
            return true
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val image = image ?: return false
            val span = span ?: return false
            scale *= detector.scaleFactor
            // Follows the fingers smoothly, the stored width snaps to steps once they lift
            val percent =
                (image.widthPercent * scale).coerceIn(
                    InlineImages.MIN_WIDTH_PERCENT.toFloat(),
                    100f,
                )
            val factor = percent / image.widthPercent
            span.drawable.setBounds(
                0,
                0,
                (startWidth * factor).toInt(),
                (startHeight * factor).toInt(),
            )
            // Setting the span again makes the text lay out its line anew with the new size
            (view.text as? Spannable)?.let { text ->
                val start = text.getSpanStart(span)
                val end = text.getSpanEnd(span)
                if (start >= 0) {
                    val flags = text.getSpanFlags(span)
                    text.removeSpan(span)
                    text.setSpan(span, start, end, flags)
                }
            }
            return true
        }

        override fun onScaleEnd(detector: ScaleGestureDetector) {
            val image = image ?: return
            this.image = null
            span = null
            resizeImage(image, widthPercent(image))
        }

        private fun widthPercent(image: InlineImage) =
            ((image.widthPercent * scale / 5).roundToInt() * 5).coerceIn(
                InlineImages.MIN_WIDTH_PERCENT,
                100,
            )
    }

    private val previewPinch by lazy { ImagePinch(fromPreview = true) }
    private val bodyPinch by lazy { ImagePinch(fromPreview = false) }

    private fun showImageOptions(fromPreview: Boolean): Boolean {
        if (!canEdit) return false
        val image = pressedImage(fromPreview) ?: return false
        val slider =
            Slider(this).apply {
                valueFrom = InlineImages.MIN_WIDTH_PERCENT.toFloat()
                valueTo = 100f
                stepSize = 5f
                value = (image.widthPercent / 5 * 5).toFloat().coerceIn(valueFrom, valueTo)
            }
        lateinit var dialog: androidx.appcompat.app.AlertDialog
        fun textButton(text: Int, onClick: () -> Unit) =
            MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle).apply {
                setText(text)
                setOnClickListener {
                    dialog.dismiss()
                    onClick()
                }
            }
        val content =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(24.dp, 16.dp, 24.dp, 0)
                addView(slider)
                addView(
                    LinearLayout(context).apply {
                        orientation = LinearLayout.HORIZONTAL
                        addView(
                            textButton(R.string.crop_image) {
                                cropImage(image, slider.value.toInt())
                            }
                        )
                        addView(textButton(R.string.remove_from_text) { confirmRemoveImage(image) })
                    }
                )
            }
        dialog =
            MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.inline_image_width, slider.value.toInt()))
                .setView(content)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    resizeImage(image, slider.value.toInt())
                }
                .setCancelButton()
                .show()
        slider.addOnChangeListener { _, value, _ ->
            dialog.setTitle(getString(R.string.inline_image_width, value.toInt()))
        }
        return true
    }

    /** Lets the user pick the visible part of [image], the file itself stays unchanged. */
    private fun cropImage(image: InlineImage, widthPercent: Int) {
        showCropDialog(image.name, image.crop) { crop ->
            replaceMarker(image, InlineImages.marker(image.name, widthPercent, crop))
        }
    }

    /**
     * Lets the user pick the visible part of an image, the file itself stays unchanged.
     *
     * @param onCrop called with the chosen part, `null` for the whole image
     * @param onCancel called when the dialog closes without a choice
     */
    private fun showCropDialog(
        name: String,
        initial: RectF?,
        onCancel: () -> Unit = {},
        onCrop: (RectF?) -> Unit,
    ) {
        lifecycleScope.launch {
            val width = minOf(resources.displayMetrics.widthPixels, CROP_PREVIEW_WIDTH)
            val bitmap =
                withContext(Dispatchers.IO) {
                    InlineImages.load(this@EditNoteActivity, name, width)
                }
            if (bitmap == null) {
                onCancel()
                return@launch
            }
            val cropView =
                CropImageView(this@EditNoteActivity, bitmap, initial).apply {
                    setPadding(24.dp, 16.dp, 24.dp, 0)
                }
            var chosen = false
            MaterialAlertDialogBuilder(this@EditNoteActivity)
                .setTitle(R.string.crop_image)
                .setView(cropView)
                .setPositiveButton(android.R.string.ok) { _, _ ->
                    chosen = true
                    onCrop(RectF(cropView.crop))
                }
                .setNeutralButton(R.string.crop_whole_image) { _, _ ->
                    chosen = true
                    onCrop(null)
                }
                .setCancelButton()
                .setOnDismissListener { if (!chosen) onCancel() }
                .show()
        }
    }

    /** Replaces the marker of [image] in the source, the change history records it. */
    private fun replaceMarker(image: InlineImage, replacement: String) {
        val text = binding.EnterBody.text ?: return
        val current =
            InlineImages.find(text, image.name, image.occurrence)?.takeIf {
                it.start == image.start
            } ?: return
        var end = current.end
        if (replacement.isEmpty() && end < text.length && text[end] == '\n') end++
        text.replace(current.start, end, replacement)
    }

    private fun resizeImage(image: InlineImage, widthPercent: Int) {
        if (widthPercent == image.widthPercent) return
        replaceMarker(image, InlineImages.marker(image.name, widthPercent, image.crop))
    }

    private fun confirmRemoveImage(image: InlineImage) {
        val attachment = notallyModel.images.value.firstOrNull { it.localName == image.name }
        if (attachment == null) {
            replaceMarker(image, "")
            return
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete_inline_image_file)
            .setMessage(R.string.delete_inline_image_file_message)
            .setNegativeButton(R.string.keep_attachment) { _, _ -> replaceMarker(image, "") }
            .setPositiveButton(R.string.delete_image_file) { _, _ ->
                removeImageMarkers(listOf(image.name))
                notallyModel.deleteImages(arrayListOf(attachment))
            }
            .show()
    }

    private fun removeImageMarkers(names: Collection<String>) {
        val text = binding.EnterBody.text ?: return
        // Remove back to front so the earlier offsets stay valid
        InlineImages.find(text)
            .filter { it.name in names }
            .asReversed()
            .forEach { image ->
                var end = image.end
                if (end < text.length && text[end] == '\n') end++
                text.delete(image.start, end)
            }
    }

    override fun onImagesDeleted(images: List<FileAttachment>) {
        removeImageMarkers(images.map { it.localName })
    }

    /**
     * Where the user last edited the text, `null` if nowhere, and whether the cursor is there now.
     */
    private fun insertionCursor(): Pair<Int?, Boolean> {
        val atCursor =
            !isMarkdown ||
                editingMarkdown ||
                (notallyModel.isEditingSource && binding.EnterBody.isFocused)
        val cursor =
            if (atCursor) binding.EnterBody.selectionEnd.takeIf { it >= 0 } else lastSourceCursor
        return cursor to atCursor
    }

    /** Crops each image one after the other, then inserts those not cancelled at the cursor. */
    override fun insertInlineImages(images: List<FileAttachment>) {
        if (images.isEmpty()) return
        // Opening the menu ends Markdown editing, insert where its cursor was. Without one, append.
        val (cursor, atCursor) = insertionCursor()
        val markers = ArrayList<String>()
        val cancelled = ArrayList<FileAttachment>()
        fun next(index: Int) {
            val image = images.getOrNull(index)
            if (image == null) {
                // A cancelled image was never shown, so it must not stay as a hidden attachment
                if (cancelled.isNotEmpty()) notallyModel.deleteImages(cancelled)
                if (markers.isNotEmpty()) insertMarkers(markers, cursor, atCursor)
                return
            }
            showCropDialog(
                image.localName,
                null,
                onCancel = {
                    cancelled.add(image)
                    next(index + 1)
                },
            ) { crop ->
                markers.add(InlineImages.marker(image.localName, crop = crop))
                next(index + 1)
            }
        }
        next(0)
    }

    private fun insertMarkers(markers: List<String>, cursor: Int?, atCursor: Boolean) {
        val text = binding.EnterBody.text ?: return
        val (position, insertion) = InlineImages.insertion(text, cursor, markers)
        insertSource(position, insertion, atCursor)
    }

    private fun insertSource(position: Int, insertion: String, moveCursor: Boolean) {
        binding.EnterBody.text?.insert(position, insertion) ?: return
        lastSourceCursor = position + insertion.length
        if (moveCursor) binding.EnterBody.setSelection(position + insertion.length)
    }

    override fun insertMarkdownLink(text: String, url: String) {
        val source = binding.EnterBody.text ?: return
        val (cursor, atCursor) = insertionCursor()
        val (position, insertion) = markdownLinkInsertion(source, cursor, text, url)
        insertSource(position, insertion, atCursor)
    }

    override fun chooseLinkedChapter() {
        val source = notallyModel.body.toString()
        lifecycleScope.launch {
            // Those of the preview can be older than the text being edited
            val headings =
                withContext(Dispatchers.Default) { renderMarkdown(source).markdownHeadings() }
            if (headings.isEmpty()) {
                showToast(R.string.no_chapters)
                return@launch
            }
            val topLevel = headings.minOf { it.level }
            val labels = headings.map { "\u2003".repeat(it.level - topLevel) + it.title }
            val links = headings.chapterLinks()
            MaterialAlertDialogBuilder(this@EditNoteActivity)
                .setTitle(R.string.link_chapter)
                .setItems(labels.toTypedArray()) { _, index ->
                    insertMarkdownLink(headings[index].title, links[index])
                }
                .setCancelButton()
                .show()
        }
    }

    private fun setupEditor() {
        if (!imageDeletionWatched) {
            imageDeletionWatched = true
            binding.EnterBody.addTextChangedListener(WholeImageDeletion())
        }
        binding.MarkdownPreview.apply {
            setTextIsSelectable(!canEdit)
            // Set after the selectable state, which replaces the movement method
            movementMethod = LinkMovementMethod { span ->
                previewLinkTapped = true
                showLinkDialog(span, binding.MarkdownPreview.text, fromPreview = true)
            }
            setOnTouchListener { _, event ->
                if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                    lastPreviewTouch = event.x to event.y
                    previewLinkTapped = false
                }
                previewPinch.onTouch(event)
            }
            setOnLongClickListener { showImageOptions(fromPreview = true) }
            setOnClickListener(
                if (canEdit)
                    View.OnClickListener {
                        if (previewLinkTapped) previewLinkTapped = false
                        else {
                            val tap = previewTapToSourceOffset()
                            startBodyEditing(tap?.first, tap?.second)
                        }
                    }
                else null
            )
        }
        setupMovementMethod()
        binding.EnterBody.apply {
            setOnTouchListener { _, event ->
                if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                    lastBodyTouch = event.x to event.y
                }
                bodyPinch.onTouch(event)
            }
            setOnLongClickListener { showImageOptions(fromPreview = false) }
        }
        binding.EnterBody.customSelectionActionModeCallback =
            if (canFormatText) {
                FormattingActionModeCallback(this, binding.EnterBody)
            } else null

        binding.EnterBody.customInsertionActionModeCallback =
            if (canFormatText) {
                FormattingActionModeCallback(this, binding.EnterBody)
            } else null
        if (canFormatText) {
            binding.EnterBody.setOnSelectionChange { selStart, selEnd ->
                if (selEnd - selStart > 0) {
                    if (!textFormatMenu.isEnabled) {
                        initBottomTextFormattingMenu()
                    }
                    textFormatMenu.isEnabled = true
                    textFormattingAdapter?.updateTextFormattingToggles(selStart, selEnd)
                } else {
                    if (textFormatMenu.isEnabled) {
                        initBottomMenu()
                    }
                    textFormatMenu.isEnabled = false
                }
            }
        } else {
            // Moving the cursor reveals the syntax of its line, see applyLiveStyle
            binding.EnterBody.setOnSelectionChange { _, _ -> if (isMarkdown) scheduleLiveStyle() }
        }
        binding.ContentLayout.apply {
            setOnTouchListener { _, event ->
                if (event.actionMasked == android.view.MotionEvent.ACTION_DOWN) {
                    lastContentTouchY = event.y
                }
                false
            }
            // Markdown stays in its preview when the title area is tapped, but the empty space
            // below the text starts editing just like in plain text notes
            setOnClickListener {
                if (!isMarkdown) startBodyEditing()
                else if (
                    canEdit &&
                        lastContentTouchY >=
                            maxOf(binding.MarkdownPreview.bottom, binding.EnterBody.bottom)
                ) {
                    startBodyEditing()
                }
            }
        }
    }

    override fun initBottomMenu() {
        super.initBottomMenu()
        binding.BottomAppBarCenter.visibility = VISIBLE
        binding.BottomAppBarLeft.apply {
            removeAllViews()
            addIconButton(R.string.add_item, R.drawable.add, colorInt, marginStart = 0) {
                AddNoteBottomSheet(actionHandler, colorInt)
                    .show(supportFragmentManager, AddNoteBottomSheet.TAG)
            }
            updateLayoutParams<ConstraintLayout.LayoutParams> { endToStart = -1 }
            textFormatMenu =
                addIconButton(R.string.edit, R.drawable.text_format, colorInt) {
                        initBottomTextFormattingMenu()
                    }
                    .apply {
                        isEnabled = binding.EnterBody.isActionModeOn
                        isVisible = canFormatText
                    }
        }
        setBottomAppBarColor(colorInt)
    }

    private fun initBottomTextFormattingMenu() {
        binding.BottomAppBarCenter.visibility = GONE
        val extractColor = colorInt
        binding.BottomAppBarRight.apply {
            removeAllViews()
            addView(
                RecyclerToggleBinding.inflate(layoutInflater, this, false).root.apply {
                    setIconResource(R.drawable.close)
                    contentDescription = context.getString(R.string.cancel)
                    setOnClickListener { initBottomMenu() }

                    updateLayoutParams<LinearLayout.LayoutParams> {
                        marginEnd = 0
                        marginStart = 10.dp
                    }
                    setControlsContrastColorForAllViews(extractColor)
                    setBackgroundColor(0)
                }
            )
        }
        binding.BottomAppBarLeft.apply {
            removeAllViews()
            updateLayoutParams<ConstraintLayout.LayoutParams> {
                endToStart = R.id.BottomAppBarRight
            }
            requestLayout()
            val layout = BottomTextFormattingMenuBinding.inflate(layoutInflater, this, false)
            layout.MainListView.apply {
                textFormattingAdapter =
                    TextFormattingAdapter(this@EditNoteActivity, binding.EnterBody, colorInt)
                adapter = textFormattingAdapter
                layoutManager = LinearLayoutManager(context, LinearLayoutManager.HORIZONTAL, false)
            }
            addView(layout.root)
        }
    }

    private fun setupMovementMethod() {
        binding.EnterBody.movementMethod =
            LinkMovementMethod(detectBareUrls = { !canEdit }) { span ->
                showLinkDialog(span, binding.EnterBody.text, fromPreview = false)
            }
    }

    /**
     * @param text the text containing [span], used for the title of note links
     * @param fromPreview whether the link is in the rendered Markdown, which offers no editing
     */
    private fun showLinkDialog(span: URLSpan, text: CharSequence?, fromPreview: Boolean) {
        val isNoteLink = span.url.isNoteUrl()
        if (fromPreview && (isNoteLink || span.url.isChapterLink())) {
            if (isNoteLink) openLinkedNote(span.url) else showLinkedChapter(span.url)
            return
        }
        // Detected plain text URLs are no span of the text and cannot be edited or removed
        val spanInText = (text as? Spanned)?.getSpanStart(span)?.let { it >= 0 } == true
        val editable = canEdit && !fromPreview && spanInText
        if (!isNoteLink && !editable) {
            confirmOpenLink(span.url).show()
            return
        }
        val items =
            if (isNoteLink) {
                if (editable) {
                    arrayOf(
                        getString(R.string.open_note),
                        getString(R.string.remove_link),
                        getString(R.string.change_note),
                        getString(R.string.edit),
                    )
                } else arrayOf(getString(R.string.open_note))
            } else {
                arrayOf(
                    getString(R.string.open_link),
                    getString(R.string.copy),
                    getString(R.string.remove_link),
                    getString(R.string.edit),
                )
            }
        val title =
            if (isNoteLink) {
                val linkText =
                    (text as? Spanned)
                        ?.takeIf { spanInText }
                        ?.let { it.subSequence(it.getSpanStart(span), it.getSpanEnd(span)) }
                "${getString(R.string.note)}: ${linkText ?: ""}"
            } else span.url
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setYoutubePreview(span.url)
            .setItems(items) { _, which ->
                when (which) {
                    0 -> openLink(span)
                    1 -> if (isNoteLink) removeLink(span) else copyLink(span)
                    2 -> if (isNoteLink) actionHandler.updateNoteLink(span) else removeLink(span)
                    3 -> editLink(span)
                }
            }
            .show()
    }

    private fun openLink(span: URLSpan) {
        span.url?.let {
            if (it.isNoteUrl()) {
                openLinkedNote(it)
            } else {
                openLink(span.url)
            }
        }
    }

    private fun editLink(span: URLSpan) {
        binding.EnterBody.showEditDialog(span)
    }

    private fun copyLink(span: URLSpan) {
        copyToClipBoard(span.url)
        showToast(R.string.copied_link)
    }

    private fun removeLink(span: URLSpan) {
        binding.EnterBody.removeSpanWithHistory(
            span,
            span.url.isNoteUrl() || span.url == binding.EnterBody.getSpanText(span),
        )
    }

    private fun openLink(url: String) {
        val uri = Uri.parse(url)
        val intent = Intent(Intent.ACTION_VIEW, uri).wrapWithChooser(this)
        try {
            startActivity(intent)
        } catch (exception: Exception) {
            showToast(R.string.cant_open_link)
        }
    }

    private fun openLinkedNote(url: String) {
        val id = url.getNoteIdFromUrl()
        lifecycleScope.launch {
            val dao = NotallyDatabase.getDatabase(application).value?.getBaseNoteDao()
            val type = dao?.getType(id)
            if (type != null) openNote(id, type) else showToast(R.string.cant_find_note)
        }
    }

    private fun showLinkedChapter(link: String) {
        val heading = headings.linkedBy(link)
        if (heading != null) scrollToPreviewOffset(heading.start, flash = true)
        else showToast(R.string.cant_find_chapter)
    }

    companion object {
        private const val EXTRA_SELECTION_START = "notallyx.intent.extra.EXTRA_SELECTION_START"
        private const val EXTRA_EDITING_MARKDOWN = "notallyx.intent.extra.EXTRA_EDITING_MARKDOWN"
        private const val CROP_PREVIEW_WIDTH = 1080
        private const val MAX_WIDGET_TEXT = 5000
        private const val WIDGET_PADDING_DP = 16
        private const val KEYBOARD_SETTLE_MS = 1500L
        private const val FLASH_MS = 2000L
        private const val FLASH_FADE_MS = 700L
        private const val EXTRA_SELECTION_END = "notallyx.intent.extra.EXTRA_SELECTION_END"
    }
}
