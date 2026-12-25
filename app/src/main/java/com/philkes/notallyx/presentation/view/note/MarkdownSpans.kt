package com.philkes.notallyx.presentation.view.note

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.Spannable
import android.text.Spanned
import android.text.TextPaint
import android.text.style.LeadingMarginSpan
import android.text.style.LineHeightSpan
import android.text.style.MetricAffectingSpan
import android.text.style.UpdateLayout
import androidx.annotation.ColorInt
import androidx.core.graphics.ColorUtils
import androidx.core.graphics.withClip
import com.philkes.notallyx.presentation.dp
import kotlin.math.roundToInt

// Faint grey, visible on light and dark backgrounds alike
private const val BOX_COLOR = 0x1F888888
// Neutral half-transparent grey that reads as a subtle accent on light and dark backgrounds
internal const val QUOTE_STRIPE_COLOR = 0x80888888.toInt()
private const val RULE_COLOR = 0x80888888.toInt()
private const val RADIUS_DP = 8
/** Between the baselines of a wrapped heading, relative to its text size. */
internal const val HEADING_LINE_HEIGHT = 1.12f
private const val STRIPE_DP = 3

/** The box of a quote. Its text starts where it does with the stripe that widgets show. */
internal fun quoteBox(look: MarkdownLook) =
    MarkdownBoxSpan(15.dp, 4.dp, look.style, stripe = look.accent ?: QUOTE_STRIPE_COLOR)

internal fun codeBox(look: MarkdownLook) = MarkdownBoxSpan(12.dp, 8.dp, look.style)

private fun Any.startsIn(text: Spanned, start: Int, end: Int) =
    text.getSpanStart(this) in start until end

private fun Any.endsIn(text: Spanned, start: Int, end: Int) =
    text.getSpanEnd(this) in start + 1..end

/**
 * Puts whole lines on a rounded box, both in the preview and in the editor.
 *
 * @param margin between the edge of the box and the text
 * @param space above the first and below the last line
 * @param stripe color of the stripe at the start, if any
 */
internal class MarkdownBoxSpan(
    private val margin: Int,
    private val space: Int,
    style: NoteStyle,
    @ColorInt private val stripe: Int? = null,
) : LeadingMarginSpan, LineHeightSpan, UpdateLayout, MarkdownLiveSpan {
    // Line spacing is only added below a line, about this much keeps the text centered
    private val spaceAbove = space + ((style.lineSpacing - 1) * 20).dp
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun chooseHeight(
        text: CharSequence,
        start: Int,
        end: Int,
        spanstartv: Int,
        lineHeight: Int,
        fm: Paint.FontMetricsInt,
    ) {
        if (text !is Spanned) return
        if (startsIn(text, start, end)) {
            fm.ascent -= spaceAbove
            fm.top -= spaceAbove
        }
        if (endsIn(text, start, end)) {
            fm.descent += space
            fm.bottom += space
        }
    }

    override fun getLeadingMargin(first: Boolean) = margin

    override fun drawLeadingMargin(
        canvas: Canvas,
        paint: Paint,
        x: Int,
        dir: Int,
        top: Int,
        baseline: Int,
        bottom: Int,
        text: CharSequence?,
        start: Int,
        end: Int,
        first: Boolean,
        layout: Layout?,
    ) {
        if (text !is Spanned || layout == null) return
        val left = if (dir > 0) x else 0
        val right = if (dir > 0) layout.width else x
        // Each line draws its part of the box, only the outer ones have its corners
        val radius = RADIUS_DP.dp.toFloat()
        val boxTop = if (startsIn(text, start, end)) top.toFloat() else top - radius
        val boxBottom = if (endsIn(text, start, end)) bottom.toFloat() else bottom + radius
        fun drawBox(from: Int, to: Int, color: Int) =
            canvas.withClip(from, top, to, bottom) {
                this@MarkdownBoxSpan.paint.color = color
                drawRoundRect(
                    left.toFloat(),
                    boxTop,
                    right.toFloat(),
                    boxBottom,
                    radius,
                    radius,
                    this@MarkdownBoxSpan.paint,
                )
            }
        drawBox(left, right, BOX_COLOR)
        if (stripe != null) {
            val inner = x + dir * STRIPE_DP.dp
            drawBox(minOf(x, inner), maxOf(x, inner), stripe)
        }
    }
}

/** Shows a horizontal rule as a line across the note, in place of its text. */
internal class MarkdownRuleSpan : LiveHideSpan(), LeadingMarginSpan {
    override fun getLeadingMargin(first: Boolean) = 0

    override fun drawLeadingMargin(
        canvas: Canvas,
        paint: Paint,
        x: Int,
        dir: Int,
        top: Int,
        baseline: Int,
        bottom: Int,
        text: CharSequence?,
        start: Int,
        end: Int,
        first: Boolean,
        layout: Layout?,
    ) {
        if (layout == null) return
        val color = paint.color
        paint.color = RULE_COLOR
        val y = (top + bottom) / 2f
        val left = if (dir > 0) x else 0
        val right = if (dir > 0) layout.width else x
        canvas.drawRect(left.toFloat(), y, right.toFloat(), y + 1.dp, paint)
        paint.color = color
    }
}

/** A font of the app, unlike a TypefaceSpan on every version of Android. */
internal class FontSpan(private val font: Typeface) : MetricAffectingSpan() {
    override fun updateDrawState(paint: TextPaint) = apply(paint)

    override fun updateMeasureState(paint: TextPaint) = apply(paint)

    private fun apply(paint: TextPaint) {
        paint.typeface = Typeface.create(font, paint.typeface?.style ?: Typeface.NORMAL)
    }
}

/**
 * Puts a rounded box behind code within a line. Unlike a BackgroundColorSpan it is only as high as
 * the text, not as the line.
 */
internal fun Spannable.setInlineCodeBox(start: Int, end: Int) {
    val part = InlineBoxPart()
    setSpan(part, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    // Android only draws spans of whole paragraphs
    val from = lastIndexOf('\n', start - 1) + 1
    val to = indexOf('\n', end).let { if (it < 0) length else it + 1 }
    setSpan(InlineBoxSpan(part), from, to, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
}

private class InlineBoxPart : MarkdownLiveSpan

/** @param part spans the text to draw the box behind */
private class InlineBoxSpan(private val part: InlineBoxPart) : LeadingMarginSpan, MarkdownLiveSpan {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = CODE_BACKGROUND_COLOR }

    override fun getLeadingMargin(first: Boolean) = 0

    override fun drawLeadingMargin(
        canvas: Canvas,
        paint: Paint,
        x: Int,
        dir: Int,
        top: Int,
        baseline: Int,
        bottom: Int,
        text: CharSequence?,
        start: Int,
        end: Int,
        first: Boolean,
        layout: Layout?,
    ) {
        if (text !is Spanned || layout == null) return
        val from = maxOf(text.getSpanStart(part), start)
        var to = minOf(text.getSpanEnd(part), end)
        while (to > from && text[to - 1].isWhitespace()) to--
        if (from < 0 || from >= to) return
        val fromX = layout.getPrimaryHorizontal(from)
        // The position after the last character of a wrapped line is in the next line
        val toX =
            if (to < end) layout.getPrimaryHorizontal(to)
            else layout.getLineRight(layout.getLineForOffset(from))
        val padding = 2.dp
        val heading = text.getSpans(from, to, HeadingSpan::class.java).firstOrNull()
        val size = heading?.textSize(paint) ?: paint.textSize
        canvas.drawRoundRect(
            minOf(fromX, toX) - padding,
            baseline - size * 0.95f,
            maxOf(fromX, toX) + padding,
            baseline + size * 0.28f,
            4.dp.toFloat(),
            4.dp.toFloat(),
            this.paint,
        )
    }
}

/**
 * Sets a heading apart from the text above it, keeps its own lines close together and draws the
 * decoration of the style.
 */
internal class HeadingSpan(private val level: Int, private val look: MarkdownLook) :
    LineHeightSpan.WithDensity, LeadingMarginSpan, UpdateLayout, MarkdownLiveSpan {
    private val style = look.style
    private val decoration = style.decoration(level)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** @param paint of the text around the heading */
    fun textSize(paint: Paint) = paint.textSize * style.headingSize(level)

    /** The space above the text in the line of [text] from [start] to [end]. */
    fun above(text: Spanned, start: Int, end: Int): Int {
        // Not at the start of the note, except if something is drawn there
        val needed = start > 0 || decoration == HeadingDecoration.BAR
        return if (needed && startsIn(text, start, end)) style.headingSpace(level) else 0
    }

    override fun chooseHeight(
        text: CharSequence,
        start: Int,
        end: Int,
        spanstartv: Int,
        lineHeight: Int,
        fm: Paint.FontMetricsInt,
    ) {}

    override fun chooseHeight(
        text: CharSequence,
        start: Int,
        end: Int,
        spanstartv: Int,
        lineHeight: Int,
        fm: Paint.FontMetricsInt,
        paint: TextPaint,
    ) {
        if (text !is Spanned) return
        val size = textSize(paint)
        val nextAscent = minOf(-fm.ascent.toFloat(), size * WRAPPED_ASCENT)
        if (!startsIn(text, start, end)) {
            fm.ascent = -nextAscent.roundToInt()
            fm.top = fm.ascent
        }
        val above = above(text, start, end)
        fm.ascent -= above
        fm.top -= above
        if (!endsIn(text, start, end)) {
            // The line spacing gets added to the height of this line, so take it off beforehand
            val spacing = style.lineSpacing
            val descent =
                (size * HEADING_LINE_HEIGHT - nextAscent + fm.ascent * (spacing - 1)) / spacing
            fm.descent = minOf(fm.descent, descent.roundToInt())
            fm.bottom = fm.descent
        } else {
            fm.descent += decoration.spaceBelow.dp
            fm.bottom += decoration.spaceBelow.dp
        }
    }

    override fun getLeadingMargin(first: Boolean) = 0

    override fun drawLeadingMargin(
        canvas: Canvas,
        paint: Paint,
        x: Int,
        dir: Int,
        top: Int,
        baseline: Int,
        bottom: Int,
        text: CharSequence?,
        start: Int,
        end: Int,
        first: Boolean,
        layout: Layout?,
    ) {
        if (decoration == HeadingDecoration.NONE || text !is Spanned || layout == null) return
        val accent = look.accent ?: return
        fun drawRect(width: Int, top: Float, bottom: Float, alpha: Int) {
            this.paint.color = ColorUtils.setAlphaComponent(accent, alpha)
            val left = (if (dir > 0) x else x - width).toFloat()
            canvas.drawRect(left, top, left + width, bottom, this.paint)
        }
        when (decoration) {
            HeadingDecoration.NONE -> Unit
            HeadingDecoration.LINE ->
                if (endsIn(text, start, end)) {
                    val y = bottom - decoration.spaceBelow.dp / 2f
                    drawRect(if (dir > 0) layout.width - x else x, y, y + 1.dp, 128)
                }
            HeadingDecoration.BAR ->
                if (startsIn(text, start, end)) {
                    val y = top + style.headingSpace(level) * 0.4f
                    if (level == 1) drawRect(40.dp, y, y + 4.dp, 255)
                    else drawRect(24.dp, y, y + 3.dp, 255)
                }
        }
    }

    companion object {
        private const val WRAPPED_ASCENT = 0.9f
    }
}
