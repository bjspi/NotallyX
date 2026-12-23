package com.philkes.notallyx.presentation.view.misc

import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FullHeightCursorDrawableTest {
    private val cursor = FullHeightCursorDrawable(ColorDrawable()) { 40 }

    @Test
    fun cursorOnALowLineIsAsHighAsTextAndCentered() {
        cursor.setBounds(0, 100, 4, 120)
        assertEquals(Rect(0, 90, 4, 130), cursor.bounds)
        assertEquals(cursor.bounds, cursor.drawable!!.bounds)
    }

    @Test
    fun cursorOnAHighLineStaysAsHighAsTheLine() {
        cursor.setBounds(0, 100, 4, 170)
        assertEquals(Rect(0, 100, 4, 170), cursor.bounds)
    }
}
