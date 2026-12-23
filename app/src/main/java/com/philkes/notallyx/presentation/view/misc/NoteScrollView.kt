package com.philkes.notallyx.presentation.view.misc

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import me.zhanghai.android.fastscroll.FastScrollNestedScrollView

/**
 * Scroll view of an opened note. A focused text field is usually taller than the screen, so moving
 * it into view as a whole, as scroll views do on focus and when the keyboard opens, makes the text
 * jump away from the tapped line.
 */
class NoteScrollView(context: Context, attrs: AttributeSet) :
    FastScrollNestedScrollView(context, attrs) {

    /** Whether to follow only the cursor and never a focused view as a whole. */
    var followsCursorOnly = false
        set(value) {
            field = value
            isSmoothScrollingEnabled = !value
        }

    /** Whether the caller places the text itself, so not even the cursor scrolls. */
    var isHeld = false

    var onTouchDown: (() -> Unit)? = null

    /** How much of the top something covers once scrolled to `y`. The cursor stays clear of it. */
    var coveredTop: ((y: Int) -> Int)? = null

    private var focusChanged = false

    private inline fun keepingScroll(keep: Boolean, block: () -> Unit) {
        val y = scrollY
        block()
        if (keep && scrollY != y) scrollTo(0, y)
    }

    override fun requestChildFocus(child: View?, focused: View?) {
        // Before a layout, the focused view is only scrolled to in onLayout
        focusChanged = isLayoutRequested
        keepingScroll(followsCursorOnly) { super.requestChildFocus(child, focused) }
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val keep = followsCursorOnly && focusChanged
        focusChanged = false
        keepingScroll(keep) { super.onLayout(changed, l, t, r, b) }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        keepingScroll(followsCursorOnly) { super.onSizeChanged(w, h, oldw, oldh) }
    }

    override fun requestChildRectangleOnScreen(
        child: View,
        rectangle: Rect,
        immediate: Boolean,
    ): Boolean {
        if (isHeld) return false
        val uncovered =
            Rect(rectangle).apply { top -= coveredTop?.invoke(child.top + rectangle.top) ?: 0 }
        // An animated scroll would go on after the text was placed and move it again
        return super.requestChildRectangleOnScreen(child, uncovered, immediate || followsCursorOnly)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) onTouchDown?.invoke()
        return super.dispatchTouchEvent(event)
    }
}
