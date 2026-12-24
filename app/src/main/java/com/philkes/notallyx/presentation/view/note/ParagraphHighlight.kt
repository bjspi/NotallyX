package com.philkes.notallyx.presentation.view.note

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.core.view.isVisible
import com.philkes.notallyx.presentation.dp

/**
 * Colors the paragraph at [offset] of [textView]. Meant as background of its parent: it is behind
 * the text, and fading it does not draw a long text again for every frame.
 */
internal class ParagraphHighlight(
    private val textView: TextView,
    private val offset: Int,
    @ColorInt color: Int,
) : Drawable() {
    // The offset means nothing in another text, for example once a chapter is folded
    private val text = textView.text
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val colorAlpha = paint.alpha

    override fun draw(canvas: Canvas) {
        val layout = textView.layout ?: return
        if (!textView.isVisible || textView.text !== text || offset > text.length) return
        val start = text.lastIndexOf('\n', offset - 1) + 1
        val end = text.indexOf('\n', offset).let { if (it < 0) text.length else it }
        val textTop = (textView.top + textView.totalPaddingTop).toFloat()
        canvas.drawRoundRect(
            (textView.left + INSET_DP.dp).toFloat(),
            textTop + layout.getLineTop(layout.getLineForOffset(start)),
            (textView.right - INSET_DP.dp).toFloat(),
            textTop + layout.getLineBottom(layout.getLineForOffset(end)),
            RADIUS_DP.dp.toFloat(),
            RADIUS_DP.dp.toFloat(),
            paint,
        )
    }

    override fun setAlpha(alpha: Int) {
        paint.alpha = colorAlpha * alpha / 255
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {}

    @Deprecated("Required by Drawable") override fun getOpacity() = PixelFormat.TRANSLUCENT

    private companion object {
        const val INSET_DP = 10
        const val RADIUS_DP = 6
    }
}
