package com.philkes.notallyx.presentation.activity.note

import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.SpannableString
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.ClickableSpan
import android.text.style.LeadingMarginSpan
import android.text.style.StyleSpan
import android.text.style.URLSpan
import android.view.View
import android.view.View.GONE
import android.view.View.VISIBLE
import android.widget.LinearLayout
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.philkes.notallyx.R
import com.philkes.notallyx.data.model.NoteFormat
import com.philkes.notallyx.data.model.NoteViewMode
import com.philkes.notallyx.data.model.Type
import com.philkes.notallyx.data.model.getNoteIdFromUrl
import com.philkes.notallyx.data.model.getNoteTypeFromUrl
import com.philkes.notallyx.data.model.isNoteUrl
import com.philkes.notallyx.databinding.BottomTextFormattingMenuBinding
import com.philkes.notallyx.databinding.RecyclerToggleBinding
import com.philkes.notallyx.presentation.addIconButton
import com.philkes.notallyx.presentation.dp
import com.philkes.notallyx.presentation.hideKeyboard
import com.philkes.notallyx.presentation.repeatOnLifecycleScope
import com.philkes.notallyx.presentation.setCancelButton
import com.philkes.notallyx.presentation.setControlsContrastColorForAllViews
import com.philkes.notallyx.presentation.setOnNextAction
import com.philkes.notallyx.presentation.showKeyboard
import com.philkes.notallyx.presentation.showToast
import com.philkes.notallyx.presentation.view.misc.highlightableview.HighlightSpan
import com.philkes.notallyx.presentation.view.note.NoteLinesDrawable
import com.philkes.notallyx.presentation.view.note.TextFormattingAdapter
import com.philkes.notallyx.presentation.view.note.action.Action
import com.philkes.notallyx.presentation.view.note.action.AddNoteBottomSheet
import com.philkes.notallyx.presentation.view.note.markdownHeadings
import com.philkes.notallyx.presentation.view.note.renderMarkdown
import com.philkes.notallyx.presentation.view.note.tableOfContents
import com.philkes.notallyx.presentation.viewmodel.preference.markdownBlankLineScale
import com.philkes.notallyx.presentation.widget.WidgetProvider
import com.philkes.notallyx.presentation.withAlpha
import com.philkes.notallyx.utils.LinkMovementMethod
import com.philkes.notallyx.utils.copyToClipBoard
import com.philkes.notallyx.utils.findAllOccurrences
import com.philkes.notallyx.utils.log
import com.philkes.notallyx.utils.openNote
import com.philkes.notallyx.utils.wrapWithChooser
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
    private var markdownPreviewScale = 1f
    private var editingMarkdown = false
    private var lastPreviewTouch: Pair<Float, Float>? = null
    private var lastContentTouchY = -1f
    private var keyboardVisible = false
    // Set when a tap opened a link, so the same tap does not also start editing the source
    private var previewLinkTapped = false

    private val isMarkdown: Boolean
        get() = notallyModel.format == NoteFormat.MARKDOWN

    private val canFormatText: Boolean
        get() = canEdit && notallyModel.format == NoteFormat.TEXT

    override fun configureUI() {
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
            mode == NoteViewMode.EDIT && !isMarkdown -> showKeyboard(binding.EnterBody)
            mode == NoteViewMode.EDIT -> Unit
            binding.EnterBody.isFocused -> hideKeyboard(binding.EnterBody)
        }
        if (!canEdit) editingMarkdown = false
        binding.EnterBody.setCanEdit(mode == NoteViewMode.EDIT)
        setupEditor()
        updateMarkdownPreview()
    }

    override fun onKeyboardVisibilityChanged(visible: Boolean) {
        val dismissed = keyboardVisible && !visible
        keyboardVisible = visible
        if (dismissed) stopMarkdownEditing()
    }

    /** @param sourceOffset cursor position in the source, the end of the body if `null` */
    private fun startBodyEditing(sourceOffset: Int? = null) {
        if (isMarkdown) {
            if (!canEdit) return
            editingMarkdown = true
            updateMarkdownPreview()
        }
        binding.EnterBody.apply {
            requestFocus()
            if (canEdit) {
                setSelection(sourceOffset?.coerceIn(0, length()) ?: length())
                showKeyboard(this)
            }
        }
    }

    /**
     * Maps the tapped position in the rendered preview to the matching position in the Markdown
     * source: the tapped word's occurrence closest to the proportional position wins.
     */
    private fun previewTapToSourceOffset(): Int? {
        val (x, y) = lastPreviewTouch ?: return null
        val rendered = binding.MarkdownPreview.text?.toString().orEmpty()
        val source = notallyModel.body.toString()
        if (rendered.isEmpty() || source.isEmpty()) return null
        val offset = binding.MarkdownPreview.getOffsetForPosition(x, y).coerceIn(0, rendered.length)
        val estimate = (source.length.toLong() * offset / rendered.length).toInt()
        val wordStart =
            rendered.lastIndexOfAny(charArrayOf(' ', '\n', '\u00A0'), offset - 1).let { it + 1 }
        val wordEnd =
            rendered.indexOfAny(charArrayOf(' ', '\n', '\u00A0'), offset).let {
                if (it < 0) rendered.length else it
            }
        val word = rendered.substring(wordStart, wordEnd)
        if (word.isBlank()) return estimate
        val matches =
            generateSequence(source.indexOf(word)) { previous ->
                    source.indexOf(word, previous + 1).takeIf { it >= 0 }
                }
                .takeWhile { it >= 0 }
                .take(MAX_TAP_MATCHES)
        val match = matches.minByOrNull { kotlin.math.abs(it - estimate) } ?: return estimate
        return match + (offset - wordStart).coerceIn(0, word.length)
    }

    private fun stopMarkdownEditing() {
        if (!editingMarkdown) return
        editingMarkdown = false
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

    override suspend fun highlightSearchResults(search: String): Int {
        binding.EnterBody.clearHighlights()
        val inPreview = binding.MarkdownPreview.isVisible
        // Code in the preview keeps its spaces as NBSPs; match them like regular spaces
        val text =
            if (inPreview) renderedMarkdown.toString().replace('\u00A0', ' ')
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
                    binding.ScrollView.scrollTo(
                        0,
                        binding.MarkdownPreview.top +
                            layout.getLineTop(layout.getLineForOffset(start)),
                    )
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
        binding.MarkdownPreview.apply {
            text =
                SpannableString(renderedMarkdown).apply {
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
        binding.EnterBody.setOnFocusChangeListener { _, hasFocus ->
            if (!hasFocus) stopMarkdownEditing()
        }
        binding.EnterBody.initHistory(changeHistory) { text ->
            val textChanged = !notallyModel.body.toString().contentEquals(text)
            notallyModel.body = text
            if (textChanged) {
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
        updateEditText()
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

    private fun updateEditText() {
        binding.EnterBody.text = notallyModel.body
        setupEditor()
        updateMarkdownPreview()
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
                val shown = isTableOfContentsEnabled
                Action(
                    if (shown) R.string.hide_table_of_contents else R.string.show_table_of_contents,
                    R.drawable.toc,
                ) {
                    toggleTableOfContents(!shown)
                    true
                }
            } else null,
        )

    private val isTableOfContentsEnabled: Boolean
        get() =
            notallyModel.id != 0L &&
                notallyModel.id.toString() in preferences.markdownTocNotes.value

    private fun toggleTableOfContents(show: Boolean) {
        lifecycleScope.launch {
            // A new note needs its ID before the setting can be remembered for it
            if (notallyModel.id == 0L) {
                try {
                    saveNote()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log("EditNoteActivity", throwable = e)
                    showToast(R.string.note_save_failed)
                    return@launch
                }
            }
            val id = notallyModel.id.toString()
            val notes = preferences.markdownTocNotes.value
            preferences.markdownTocNotes.save(if (show) notes + id else notes - id)
            updateTableOfContents()
            WidgetProvider.sendBroadcast(application, longArrayOf(notallyModel.id))
        }
    }

    /** Shows the top two heading levels of the rendered Markdown above the note's text. */
    private fun updateTableOfContents() {
        val toc = binding.TableOfContents
        val headings =
            if (binding.MarkdownPreview.isVisible && isTableOfContentsEnabled) {
                renderedMarkdown.markdownHeadings()
            } else emptyList()
        val entries = headings.tableOfContents()
        val topLevel = entries.minOfOrNull { it.level }
        toc.isVisible = entries.isNotEmpty()
        if (entries.isEmpty()) {
            toc.text = null
            return
        }
        val text = SpannableStringBuilder()
        text.append(getString(R.string.table_of_contents))
        text.setSpan(StyleSpan(Typeface.BOLD), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        entries.forEach { heading ->
            text.append('\n')
            val start = text.length
            text.append(heading.title)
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
            if (heading.level > topLevel!!) {
                text.setSpan(
                    LeadingMarginSpan.Standard(16.dp),
                    start,
                    text.length,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                )
            }
        }
        toc.text = text
        toc.movementMethod = android.text.method.LinkMovementMethod.getInstance()
    }

    private fun scrollToPreviewOffset(offset: Int) {
        val layout = binding.MarkdownPreview.layout ?: return
        val line = layout.getLineForOffset(offset.coerceIn(0, layout.text.length))
        binding.ScrollView.smoothScrollTo(0, binding.MarkdownPreview.top + layout.getLineTop(line))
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
        val showPreview = isMarkdown && !editingMarkdown
        val visibilityChanged = binding.MarkdownPreview.isVisible != showPreview
        binding.EnterBody.isVisible = !showPreview
        binding.MarkdownPreview.isVisible = showPreview
        if (showPreview) {
            val source = notallyModel.body.toString()
            val blankLineScale = preferences.markdownBlankLineScale
            if (source == markdownPreviewSource && blankLineScale == markdownPreviewScale) {
                if (!visibilityChanged) return
                // Unchanged source: show the cached rendering at once so the scroll position stays
                markdownPreviewJob?.cancel()
                binding.MarkdownPreview.text = renderedMarkdown
                updateTableOfContents()
                if (isInSearchMode()) updateSearchResults(search.query)
                binding.MarkdownPreview.doOnLayout { updateJumpButtonsVisibility() }
                return
            }
            markdownPreviewJob?.cancel()
            markdownPreviewSource = null
            val scrollY = binding.ScrollView.scrollY
            // Keep the previous rendering until the new one is ready, so the content does not
            // collapse and reset the scroll position
            markdownPreviewJob = lifecycleScope.launch {
                val rendered =
                    withContext(Dispatchers.IO) { renderMarkdown(source, blankLineScale) }
                markdownPreviewSource = source
                markdownPreviewScale = blankLineScale
                renderedMarkdown = rendered
                searchResultIndices = emptyList()
                binding.MarkdownPreview.text = rendered
                updateTableOfContents()
                if (isInSearchMode()) updateSearchResults(search.query)
                binding.MarkdownPreview.doOnLayout {
                    binding.ScrollView.scrollTo(0, scrollY)
                    updateJumpButtonsVisibility()
                }
            }
        } else if (visibilityChanged) {
            markdownPreviewJob?.cancel()
            updateTableOfContents()
            if (isInSearchMode()) updateSearchResults(search.query)
            binding.EnterBody.doOnLayout { updateJumpButtonsVisibility() }
        }
    }

    private fun setupEditor() {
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
                false
            }
            setOnClickListener(
                if (canEdit)
                    View.OnClickListener {
                        if (previewLinkTapped) previewLinkTapped = false
                        else startBodyEditing(previewTapToSourceOffset())
                    }
                else null
            )
        }
        setupMovementMethod()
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
            binding.EnterBody.setOnSelectionChange { _, _ -> }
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
        // Detected plain text URLs are no span of the text and cannot be edited or removed
        val spanInText = (text as? Spanned)?.getSpanStart(span)?.let { it >= 0 } == true
        val editable = canEdit && !fromPreview && spanInText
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
                if (editable) {
                    arrayOf(
                        getString(R.string.open_link),
                        getString(R.string.copy),
                        getString(R.string.remove_link),
                        getString(R.string.edit),
                    )
                } else arrayOf(getString(R.string.open_link), getString(R.string.copy))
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
                span.navigateToNote()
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

    private fun URLSpan.navigateToNote() {
        openNote(this.url.getNoteIdFromUrl(), this.url.getNoteTypeFromUrl())
    }

    companion object {
        private const val EXTRA_SELECTION_START = "notallyx.intent.extra.EXTRA_SELECTION_START"
        private const val EXTRA_EDITING_MARKDOWN = "notallyx.intent.extra.EXTRA_EDITING_MARKDOWN"
        private const val MAX_TAP_MATCHES = 200
        private const val EXTRA_SELECTION_END = "notallyx.intent.extra.EXTRA_SELECTION_END"
    }
}
