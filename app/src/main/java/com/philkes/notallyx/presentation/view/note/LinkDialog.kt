package com.philkes.notallyx.presentation.view.note

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import androidx.core.view.doOnAttach
import androidx.core.view.doOnDetach
import androidx.core.view.isVisible
import com.bumptech.glide.Glide
import com.bumptech.glide.load.DataSource
import com.bumptech.glide.load.engine.GlideException
import com.bumptech.glide.load.resource.bitmap.CenterCrop
import com.bumptech.glide.load.resource.bitmap.RoundedCorners
import com.bumptech.glide.request.RequestListener
import com.bumptech.glide.request.target.Target
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textview.MaterialTextView
import com.philkes.notallyx.R
import com.philkes.notallyx.presentation.dp
import com.philkes.notallyx.presentation.setCancelButton
import com.philkes.notallyx.presentation.showToast
import com.philkes.notallyx.utils.copyToClipBoard
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject

private const val TITLE_TIMEOUT_MS = 8000

private val YOUTUBE_VIDEO =
    Regex(
        """^(?:https?://)?(?:(?:www\.|m\.|music\.)?youtube(?:-nocookie)?\.com/(?:watch/?\?(?:[^#]*&)?v=|(?:watch|shorts|live|embed|v|e)/)|(?:www\.)?youtu\.be/)([\w-]{11})(?![\w-])""",
        RegexOption.IGNORE_CASE,
    )

/** The video ID of a YouTube link, `null` for any other link. */
fun youtubeVideoId(url: String): String? = YOUTUBE_VIDEO.find(url.trim())?.groupValues?.get(1)

/**
 * Asks before leaving the app for [url], showing the preview image and title of a YouTube video.
 */
fun Context.confirmOpenLink(url: String): MaterialAlertDialogBuilder =
    MaterialAlertDialogBuilder(this)
        .setTitle(R.string.open_link)
        .setMessage(url)
        .setYoutubePreview(url)
        .setPositiveButton(R.string.open) { _, _ -> openWebLink(url) }
        .setNeutralButton(R.string.copy) { _, _ ->
            copyToClipBoard(url)
            showToast(R.string.copied_link)
        }
        .setCancelButton()

private fun Context.openWebLink(url: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
    } catch (_: ActivityNotFoundException) {
        showToast(R.string.cant_open_link)
    }
}

/**
 * Heads the dialog of a YouTube link with the video's title and preview image. They are loaded from
 * YouTube only now; offline the link itself stays as the title.
 */
fun MaterialAlertDialogBuilder.setYoutubePreview(url: String): MaterialAlertDialogBuilder {
    val id = youtubeVideoId(url) ?: return this
    val width = minOf(context.resources.displayMetrics.widthPixels, 480.dp)
    val height = width * 9 / 16
    val title =
        MaterialTextView(context).apply {
            text = url
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, 0, 12.dp)
            setTextAppearance(
                com.google.android.material.R.style.TextAppearance_Material3_TitleMedium
            )
        }
    val image =
        ImageView(context).apply {
            adjustViewBounds = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    // Takes the space of the image from the start, so the dialog does not grow when it arrives
    val placeholder =
        GradientDrawable().apply {
            setColor(CODE_BACKGROUND_COLOR)
            setSize(width, height)
            cornerRadius = 16.dp.toFloat()
        }
    Glide.with(context)
        .load("https://i.ytimg.com/vi/$id/hqdefault.jpg")
        .placeholder(placeholder)
        .override(width, height)
        .transform(CenterCrop(), RoundedCorners(16.dp))
        .listener(
            object : RequestListener<Drawable> {
                override fun onLoadFailed(
                    e: GlideException?,
                    model: Any?,
                    target: Target<Drawable>,
                    isFirstResource: Boolean,
                ): Boolean {
                    image.isVisible = false
                    return false
                }

                override fun onResourceReady(
                    resource: Drawable,
                    model: Any,
                    target: Target<Drawable>?,
                    dataSource: DataSource,
                    isFirstResource: Boolean,
                ): Boolean = false
            }
        )
        .into(image)
    val loading =
        CoroutineScope(Dispatchers.Main).launch {
            withContext(Dispatchers.IO) { loadYoutubeTitle(id) }?.let { title.text = it }
        }
    return setCustomTitle(
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24.dp, 24.dp, 24.dp, 8.dp)
            addView(title, MATCH_PARENT, WRAP_CONTENT)
            addView(image, MATCH_PARENT, WRAP_CONTENT)
            doOnAttach { doOnDetach { loading.cancel() } }
        }
    )
}

/** Title and channel from YouTube's public oEmbed service, `null` if they can't be loaded. */
private fun loadYoutubeTitle(id: String): CharSequence? {
    val video = Uri.encode("https://www.youtube.com/watch?v=$id")
    val connection =
        URL("https://www.youtube.com/oembed?format=json&url=$video").openConnection()
            as HttpURLConnection
    return try {
        connection.connectTimeout = TITLE_TIMEOUT_MS
        connection.readTimeout = TITLE_TIMEOUT_MS
        val json = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
        listOf(json.optString("title"), json.optString("author_name"))
            .filter { it.isNotBlank() }
            .joinToString("\n")
            .ifEmpty { null }
    } catch (_: IOException) {
        null
    } catch (_: JSONException) {
        null
    } finally {
        connection.disconnect()
    }
}
