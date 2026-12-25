package com.philkes.notallyx.presentation.view.note

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ImageSpan
import android.util.Log
import androidx.core.graphics.drawable.RoundedBitmapDrawableFactory
import com.bumptech.glide.Glide
import com.philkes.notallyx.data.model.FileAttachment
import com.philkes.notallyx.presentation.dp
import com.philkes.notallyx.utils.SUBFOLDER_IMAGES
import com.philkes.notallyx.utils.resolveAttachmentFile
import java.io.File
import java.util.Locale
import java.util.concurrent.ExecutionException

/**
 * An image shown inside the note text. The body only holds a Markdown-like marker on its own line,
 * `![](img:<localName>?w=<percent>&crop=<left>,<top>,<right>,<bottom>)`, the crop given as
 * fractions of the original. Cropping never changes the file. The file itself is an ordinary image
 * attachment of the note, copied into the app's image folder, so backups, cleanup and deleting the
 * note handle it as before.
 *
 * @param widthPercent width relative to the width of the text
 * @param crop visible part as fractions of the original image, `null` for all of it
 * @param occurrence index among the markers of the same image, to find it again in the source
 */
data class InlineImage(
    val name: String,
    val widthPercent: Int,
    val start: Int,
    val end: Int,
    val occurrence: Int,
    val crop: RectF? = null,
)

/** Shows an [InlineImage] in place of its marker. */
class InlineImageSpan(drawable: Drawable, val image: InlineImage) :
    ImageSpan(drawable, ALIGN_BOTTOM)

object InlineImages {
    /**
     * Images inside the text have this prefix in their file name. The strip above the title, the
     * image viewer and the overview only show the others, so neither kind turns into the other.
     */
    const val FILE_PREFIX = "inline-"

    fun isInline(name: String) = name.startsWith(FILE_PREFIX)

    /** The images shown above the title, without those inside the text. */
    fun <T : FileAttachment> attachedOnly(images: List<T>): List<T> = images.filterNot {
        isInline(it.localName)
    }

    const val DEFAULT_WIDTH_PERCENT = 100
    const val MIN_WIDTH_PERCENT = 10
    private const val SCHEME = "img:"
    private val MARKER = Regex("""!\[[^\]\n]*]\(img:([\w.-]+)(?:\?([\w=&.,]*))?\)""")
    private const val MIN_CROP = 0.02f

    fun marker(name: String, widthPercent: Int = DEFAULT_WIDTH_PERCENT, crop: RectF? = null) =
        buildString {
            append("![](").append(SCHEME).append(name)
            append("?w=").append(widthPercent.coerceIn(MIN_WIDTH_PERCENT, 100))
            crop?.let { rect ->
                append("&crop=")
                append(
                    listOf(rect.left, rect.top, rect.right, rect.bottom).joinToString(",") {
                        String.format(Locale.ROOT, "%.4f", it)
                    }
                )
            }
            append(')')
        }

    /** The marker for the destination of a Markdown image, `null` if it is no inline image. */
    fun markerOfDestination(destination: String): String? {
        if (!destination.startsWith(SCHEME)) return null
        val name = destination.removePrefix(SCHEME).substringBefore('?')
        val params = parseParams(destination.substringAfter('?', ""))
        return marker(name, params.first, params.second)
    }

    private fun parseParams(query: String): Pair<Int, RectF?> {
        val params =
            query
                .split('&')
                .mapNotNull { param ->
                    param.split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] }
                }
                .toMap()
        val width =
            params["w"]?.toIntOrNull()?.coerceIn(MIN_WIDTH_PERCENT, 100) ?: DEFAULT_WIDTH_PERCENT
        val crop =
            params["crop"]
                ?.split(',')
                ?.mapNotNull { it.toFloatOrNull()?.coerceIn(0f, 1f) }
                ?.takeIf { it.size == 4 }
                ?.let { RectF(it[0], it[1], it[2], it[3]) }
                ?.takeIf { it.width() >= MIN_CROP && it.height() >= MIN_CROP }
                ?.takeUnless { it.left == 0f && it.top == 0f && it.right == 1f && it.bottom == 1f }
        return width to crop
    }

    fun find(text: CharSequence): List<InlineImage> {
        if (!text.contains(SCHEME)) return emptyList()
        val occurrences = HashMap<String, Int>()
        return MARKER.findAll(text)
            .map { match ->
                val name = match.groupValues[1]
                val occurrence = occurrences.getOrDefault(name, 0)
                occurrences[name] = occurrence + 1
                val (width, crop) = parseParams(match.groupValues[2])
                InlineImage(name, width, match.range.first, match.range.last + 1, occurrence, crop)
            }
            .toList()
    }

    /** The marker of [name] with the given [occurrence] in [text], see [InlineImage.occurrence]. */
    fun find(text: CharSequence, name: String, occurrence: Int): InlineImage? =
        find(text).firstOrNull { it.name == name && it.occurrence == occurrence }

    /** Whether the line of [text] from [start] to [end] holds nothing but one image marker. */
    fun lineImage(text: CharSequence, start: Int, end: Int): InlineImage? {
        val line = text.subSequence(start, end)
        val match = MARKER.matchEntire(line.trim()) ?: return null
        return find(match.value).firstOrNull()?.let {
            it.copy(start = start, end = end, occurrence = 0)
        }
    }

    /**
     * Where and what to insert so that every one of [markers] gets a line of its own. A cursor in
     * the middle of a line inserts after that line, so no heading or paragraph is cut in two.
     *
     * @param cursor position in [text], `null` appends to the end
     * @return the insert position and the text to insert there
     */
    fun insertion(text: CharSequence, cursor: Int?, markers: List<String>): Pair<Int, String> {
        var position = cursor?.coerceIn(0, text.length) ?: text.length
        if (position > 0 && text[position - 1] != '\n') {
            position = text.indexOf('\n', position).let { if (it < 0) text.length else it }
        }
        val lines = markers.joinToString("\n")
        val insertion =
            when {
                position > 0 && text[position - 1] != '\n' -> "\n" + lines
                position < text.length -> lines + "\n"
                else -> lines
            }
        return position to insertion
    }

    /** Lets the markers in [text] show their images under a new name. */
    fun renameImages(text: String, newNames: Map<String, String>): String =
        if (newNames.isEmpty()) text
        else
            MARKER.replace(text) { match ->
                val name = match.groupValues[1]
                newNames[name]?.let { match.value.replace(SCHEME + name, SCHEME + it) }
                    ?: match.value
            }

    /** Removes every marker of the given images, together with the line it occupies. */
    fun removeMarkers(text: CharSequence, names: Collection<String>): CharSequence? {
        val images = find(text).filter { it.name in names }
        if (images.isEmpty()) return null
        val builder = SpannableStringBuilder(text)
        images.asReversed().forEach { image ->
            var end = image.end
            if (end < builder.length && builder[end] == '\n') end++
            builder.delete(image.start, end)
        }
        return builder
    }

    /** Hides markers in text that cannot show images, such as the note preview. */
    fun withoutMarkers(text: CharSequence): CharSequence =
        removeMarkers(text, allNames(text)) ?: text

    private fun allNames(text: CharSequence) = find(text).map { it.name }.toSet()

    fun file(context: Context, name: String): File? =
        (context.applicationContext as ContextWrapper).resolveAttachmentFile(SUBFOLDER_IMAGES, name)

    /**
     * Loads an image scaled to [width] pixels, respecting its orientation. Blocks, call it off the
     * main thread.
     *
     * @param crop part of the image to show, see [InlineImage.crop]
     * @param maxPixels upper bound of the bitmap's pixel count, keeps widget updates small
     */
    fun load(
        context: Context,
        name: String,
        width: Int,
        crop: RectF? = null,
        maxPixels: Int? = null,
    ): Bitmap? {
        val file = file(context, name)
        if (width <= 0 || file == null || !file.exists()) return null
        return try {
            // Load the whole image large enough that the cropped part gets the requested width
            val fullWidth =
                if (crop == null) width
                else (width / crop.width()).toInt().coerceAtMost(MAX_FULL_WIDTH)
            val full =
                Glide.with(context.applicationContext)
                    .asBitmap()
                    .load(file)
                    .fitCenter()
                    .submit(fullWidth, fullWidth * MAX_ASPECT_RATIO)
                    .get()
            val bitmap = crop?.let { full.crop(it) } ?: full
            if (maxPixels == null || bitmap.width * bitmap.height <= maxPixels) bitmap
            else {
                val scale = kotlin.math.sqrt(maxPixels.toDouble() / (bitmap.width * bitmap.height))
                Bitmap.createScaledBitmap(
                    bitmap,
                    (bitmap.width * scale).toInt().coerceAtLeast(1),
                    (bitmap.height * scale).toInt().coerceAtLeast(1),
                    true,
                )
            }
        } catch (e: ExecutionException) {
            Log.w(TAG, "Could not load inline image '$name'", e)
            null
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            null
        }
    }

    /**
     * Shows the images of [text] in place of their markers. Blocks, call it off the main thread.
     *
     * @param textWidth width of the text in pixels, the images are sized relative to it
     */
    fun render(context: Context, text: CharSequence, textWidth: Int): CharSequence {
        val images = find(text)
        if (images.isEmpty() || textWidth <= 0) return text
        val result = text as? Spannable ?: SpannableStringBuilder(text)
        images.forEach { image -> span(context, image, textWidth)?.let { result.setImage(it) } }
        return result
    }

    private fun Bitmap.crop(rect: RectF): Bitmap {
        val left = (rect.left * width).toInt().coerceIn(0, width - 1)
        val top = (rect.top * height).toInt().coerceIn(0, height - 1)
        val right = (rect.right * width).toInt().coerceIn(left + 1, width)
        val bottom = (rect.bottom * height).toInt().coerceIn(top + 1, height)
        return Bitmap.createBitmap(this, left, top, right - left, bottom - top)
    }

    /** Loads the span for [image], blocks. */
    fun span(context: Context, image: InlineImage, textWidth: Int): InlineImageSpan? {
        val bitmap =
            load(context, image.name, textWidth * image.widthPercent / 100, image.crop)
                ?: return null
        val drawable =
            RoundedBitmapDrawableFactory.create(context.resources, bitmap).apply {
                cornerRadius = CORNER_RADIUS_DP.dp.toFloat()
                setBounds(0, 0, bitmap.width, bitmap.height)
            }
        return InlineImageSpan(drawable, image)
    }

    fun Spannable.setImage(span: InlineImageSpan) {
        val image = span.image
        if (image.end > length) return
        getSpans(image.start, image.end, InlineImageSpan::class.java).forEach { removeSpan(it) }
        setSpan(span, image.start, image.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /** The image at [offset] of the text, if any. */
    fun Spanned.imageAt(offset: Int): InlineImageSpan? =
        getSpans(offset, offset, InlineImageSpan::class.java).firstOrNull()
            ?: getSpans((offset - 1).coerceAtLeast(0), offset, InlineImageSpan::class.java)
                .firstOrNull()

    const val CORNER_RADIUS_DP = 12
    private const val MAX_ASPECT_RATIO = 4
    private const val MAX_FULL_WIDTH = 2048
    private const val TAG = "InlineImages"
}
