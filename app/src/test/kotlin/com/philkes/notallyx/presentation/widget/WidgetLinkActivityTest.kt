package com.philkes.notallyx.presentation.widget

import android.content.DialogInterface
import android.content.Intent
import android.os.Looper
import androidx.appcompat.app.AlertDialog
import androidx.test.core.app.ApplicationProvider
import com.philkes.notallyx.NotallyXApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WidgetLinkActivityTest {

    private val url = "https://example.com/page"

    private fun open(): Pair<WidgetLinkActivity, AlertDialog> {
        val intent = WidgetLinkActivity.intent(ApplicationProvider.getApplicationContext(), url)
        val activity =
            Robolectric.buildActivity(WidgetLinkActivity::class.java, intent).setup().get()
        shadowOf(Looper.getMainLooper()).idle()
        return activity to ShadowDialog.getLatestDialog() as AlertDialog
    }

    @Test
    fun `opens the link only after confirming`() {
        val (activity, dialog) = open()
        val app = shadowOf(ApplicationProvider.getApplicationContext<NotallyXApplication>())
        assertNull(app.nextStartedActivity)

        dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        val started = app.nextStartedActivity
        assertEquals(Intent.ACTION_VIEW, started.action)
        assertEquals(url, started.dataString)
        assertTrue(activity.isFinishing)
    }

    @Test
    fun `cancelling opens nothing and closes the dialog`() {
        val (activity, dialog) = open()
        dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()

        assertNull(shadowOf(activity.application).nextStartedActivity)
        assertTrue(activity.isFinishing)
    }
}
