package com.philkes.notallyx.presentation.view.misc

import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper

/**
 * Cursor that is never lower than a line of regular text. Android makes it as high as its line, so
 * it would look cut off on the low blank lines of Markdown notes.
 *
 * @param spaceAbove empty space in the line of the cursor above its text, which it leaves out
 */
class FullHeightCursorDrawable(
    cursor: Drawable,
    private val spaceAbove: () -> Int = { 0 },
    private val textHeight: () -> Int,
) : DrawableWrapper(cursor) {

    private val padding = Rect()

    override fun setBounds(left: Int, top: Int, right: Int, bottom: Int) {
        getPadding(padding)
        val textTop = top + spaceAbove()
        val height = bottom - textTop - padding.top - padding.bottom
        val missing = (textHeight() - height).coerceAtLeast(0)
        super.setBounds(left, textTop - missing / 2, right, bottom + missing - missing / 2)
    }
}
