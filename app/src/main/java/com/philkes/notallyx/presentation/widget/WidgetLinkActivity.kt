package com.philkes.notallyx.presentation.widget

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import com.philkes.notallyx.presentation.view.note.confirmOpenLink

/** Asks above the home screen before a link tapped in a widget opens. */
class WidgetLinkActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(FrameLayout(this))
        val url = intent.getStringExtra(EXTRA_URL)
        if (url == null) finish() else confirmOpenLink(url).setOnDismissListener { finish() }.show()
    }

    companion object {
        private const val EXTRA_URL = "com.philkes.notallyx.EXTRA_LINK_URL"

        internal fun intent(context: Context, url: String) =
            Intent(context, WidgetLinkActivity::class.java)
                .putExtra(EXTRA_URL, url)
                // Its own task, so the open app stays as it is
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }
}
