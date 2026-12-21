package com.philkes.notallyx.utils

import android.graphics.RectF
import android.text.Selection
import android.text.Spannable
import android.text.method.ArrowKeyMovementMethod
import android.text.style.ClickableSpan
import android.text.style.URLSpan
import android.view.MotionEvent
import android.widget.TextView

/**
 * Inspired by https://github.com/saket/Better-Link-Movement-Method Intercepts touch events on links
 * and dispatches them accordingly
 *
 * @param detectBareUrls whether URLs typed as plain text without a link are tappable as well
 */
class LinkMovementMethod(
    private val detectBareUrls: () -> Boolean = { false },
    private val onClick: (span: URLSpan) -> Unit,
) : ArrowKeyMovementMethod() {

    /** A link under the finger: an attached [URLSpan] or one detected in plain text. */
    private data class LinkHit(val span: ClickableSpan, val start: Int, val end: Int)

    private val touchedLineBounds = RectF()
    private var isUrlHighlighted = false

    private var linkUnderTouchOnActionDown: LinkHit? = null

    override fun onTouchEvent(textView: TextView, text: Spannable, event: MotionEvent): Boolean {
        textView.autoLinkMask = 0

        val linkUnderTouch = findLinkUnderTouch(textView, text, event)

        if (event.action == MotionEvent.ACTION_DOWN) {
            linkUnderTouchOnActionDown = linkUnderTouch
        }

        val touchStartedOverALink = linkUnderTouchOnActionDown != null

        return when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                if (linkUnderTouch != null) {
                    highlightUrl(linkUnderTouch, text)
                }
                touchStartedOverALink
            }
            MotionEvent.ACTION_UP -> {
                val linkOnDown = linkUnderTouchOnActionDown
                if (linkOnDown != null && linkUnderTouch.isSameLinkAs(linkOnDown)) {
                    val span = linkOnDown.span
                    if (span is URLSpan) onClick(span) else span.onClick(textView)
                }
                cleanupOnTouchUp(textView)
                touchStartedOverALink
            }
            MotionEvent.ACTION_CANCEL -> {
                cleanupOnTouchUp(textView)
                false
            }
            MotionEvent.ACTION_MOVE -> {
                if (linkUnderTouch != null) {
                    highlightUrl(linkUnderTouch, text)
                } else removeUrlHighlightColor(textView)
                touchStartedOverALink
            }
            else -> false
        }
    }

    // Detected links are new objects on every event, so they match by position
    private fun LinkHit?.isSameLinkAs(other: LinkHit): Boolean =
        this != null && (span === other.span || (start == other.start && end == other.end))

    private fun cleanupOnTouchUp(textView: TextView) {
        linkUnderTouchOnActionDown = null
        removeUrlHighlightColor(textView)
    }

    private fun findLinkUnderTouch(
        textView: TextView,
        text: Spannable,
        event: MotionEvent,
    ): LinkHit? {
        val layout = textView.layout ?: return null
        var touchX = event.x.toInt()
        var touchY = event.y.toInt()

        touchX -= textView.totalPaddingLeft
        touchY -= textView.totalPaddingTop

        touchX += textView.scrollX
        touchY += textView.scrollY

        val touchedLine = layout.getLineForVertical(touchY)
        val touchOffset = layout.getOffsetForHorizontal(touchedLine, touchX.toFloat())

        touchedLineBounds.left = layout.getLineLeft(touchedLine)
        touchedLineBounds.top = layout.getLineTop(touchedLine).toFloat()
        touchedLineBounds.right = layout.getLineWidth(touchedLine) + touchedLineBounds.left
        touchedLineBounds.bottom = layout.getLineBottom(touchedLine).toFloat()

        if (!touchedLineBounds.contains(touchX.toFloat(), touchY.toFloat())) return null
        text.getSpans(touchOffset, touchOffset, ClickableSpan::class.java).firstOrNull()?.let {
            return LinkHit(it, text.getSpanStart(it), text.getSpanEnd(it))
        }
        if (!detectBareUrls()) return null
        // Only the touched paragraph is searched, a URL never spans a line break
        val paragraphStart = text.lastIndexOf('\n', (touchOffset - 1).coerceAtLeast(0)) + 1
        val paragraphEnd = text.indexOf('\n', touchOffset).let { if (it < 0) text.length else it }
        return text
            .findBareUrls(paragraphStart until paragraphEnd)
            .firstOrNull { touchOffset in it.start until it.end }
            ?.let { LinkHit(URLSpan(it.url), it.start, it.end) }
    }

    private fun removeUrlHighlightColor(textView: TextView) {
        if (isUrlHighlighted) {
            isUrlHighlighted = false
            Selection.removeSelection(textView.text as Spannable)
        }
    }

    private fun highlightUrl(link: LinkHit, text: Spannable) {
        if (!isUrlHighlighted && link.start >= 0 && link.end <= text.length) {
            isUrlHighlighted = true
            Selection.setSelection(text, link.start, link.end)
        }
    }
}
