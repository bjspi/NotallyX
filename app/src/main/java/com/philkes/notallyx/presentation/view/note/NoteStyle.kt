package com.philkes.notallyx.presentation.view.note

import android.content.Context
import android.graphics.Typeface
import androidx.annotation.ColorInt
import androidx.annotation.FontRes
import androidx.annotation.LayoutRes
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.philkes.notallyx.R
import com.philkes.notallyx.presentation.dp
import com.philkes.notallyx.presentation.getColorFromAttr
import com.philkes.notallyx.presentation.getContrastFontColor
import com.philkes.notallyx.presentation.viewmodel.preference.StaticTextProvider

/**
 * What is drawn at the headings of the two upper levels.
 *
 * @param spaceBelow the last line of the heading, in dp
 */
enum class HeadingDecoration(val spaceBelow: Int = 0) {
    NONE,
    /** A thin line below, across the note. */
    LINE(spaceBelow = 8),
    /** A short bar above. */
    BAR,
}

/** Stands for the accent color of the theme. */
private const val THEME_ACCENT = 0

private fun font(@FontRes id: Int): (Context) -> Typeface? = { ResourcesCompat.getFont(it, id) }

/**
 * How a Markdown note looks. Widgets follow it as far as the launcher can show it.
 *
 * @param font of the note, `null` for the one of the app
 * @param headingFont if it differs from [font]
 * @param textScale evens out how large fonts look at the same size
 * @param lineSpacing multiplies the line height of the font, which is larger for serifs
 * @param margin beside the text, in dp
 * @param headingSizes by level, relative to the text
 * @param headingSpace above the two upper heading levels, in dp
 * @param accent color of bullets, quotes and headings, `null` for neutral ones
 * @param colorHeadings whether [accent] also colors the text of headings
 * @param widgetLayout of a text row, also sets [widgetLineSpacing] and [widgetFont]
 * @param widgetFont font family of the platform, as widgets cannot show those of the app
 * @param widgetHeadingFont if it differs from [widgetFont]
 */
enum class NoteStyle(
    override val textResId: Int,
    private val font: ((Context) -> Typeface?)? = null,
    private val headingFont: ((Context) -> Typeface?)? = null,
    val textScale: Float = 1f,
    val lineSpacing: Float,
    val margin: Int,
    private val headingSizes: List<Float>,
    private val headingSpace: Int = 0,
    private val decoration: HeadingDecoration = HeadingDecoration.NONE,
    private val accent: Int? = null,
    val colorHeadings: Boolean = true,
    private val boldTitle: Boolean = true,
    @LayoutRes val widgetLayout: Int,
    val widgetLineSpacing: Float,
    val widgetTextScale: Float = 1f,
    val widgetFont: String? = null,
    val widgetHeadingFont: String? = null,
) : StaticTextProvider {
    STANDARD(
        R.string.note_style_standard,
        lineSpacing = 1f,
        margin = 18,
        headingSizes = listOf(1.85f, 1.35f, 1.2f, 1.1f, 1.05f),
        widgetLayout = R.layout.widget_note,
        widgetLineSpacing = 1.1f,
    ),
    COMPACT(
        R.string.note_style_compact,
        textScale = 0.92f,
        lineSpacing = 1f,
        margin = 14,
        headingSizes = listOf(1.35f, 1.2f, 1.1f),
        widgetLayout = R.layout.widget_note,
        widgetLineSpacing = 1.1f,
        widgetTextScale = 0.92f,
    ),
    BOOK(
        R.string.note_style_book,
        font = { Typeface.SERIF },
        lineSpacing = 1.2f,
        margin = 26,
        headingSizes = listOf(1.6f, 1.3f, 1.15f, 1.05f),
        headingSpace = 10,
        boldTitle = false,
        widgetLayout = R.layout.widget_note_book,
        widgetLineSpacing = 1.2f,
        widgetFont = "serif",
    ),
    MODERN(
        R.string.note_style_modern,
        font = font(R.font.inter),
        lineSpacing = 1.3f,
        margin = 20,
        headingSizes = listOf(1.7f, 1.35f, 1.15f, 1.05f),
        headingSpace = 16,
        accent = THEME_ACCENT,
        widgetLayout = R.layout.widget_note_modern,
        widgetLineSpacing = 1.3f,
    ),
    MAGAZINE(
        R.string.note_style_magazine,
        font = font(R.font.inter),
        headingFont = font(R.font.fraunces_bold),
        lineSpacing = 1.35f,
        margin = 24,
        headingSizes = listOf(2.1f, 1.55f, 1.25f, 1.1f),
        headingSpace = 24,
        decoration = HeadingDecoration.BAR,
        accent = 0xFFD32F2F.toInt(),
        colorHeadings = false,
        widgetLayout = R.layout.widget_note_modern,
        widgetLineSpacing = 1.3f,
        widgetHeadingFont = "serif",
    ),
    TERMINAL(
        R.string.note_style_terminal,
        font = font(R.font.jetbrains_mono),
        textScale = 0.9f,
        lineSpacing = 1.15f,
        margin = 18,
        headingSizes = listOf(1.4f, 1.2f, 1.1f),
        headingSpace = 12,
        decoration = HeadingDecoration.LINE,
        accent = 0xFF2E9E4F.toInt(),
        widgetLayout = R.layout.widget_note_terminal,
        widgetLineSpacing = 1.2f,
        widgetTextScale = 0.9f,
        widgetFont = "monospace",
    );

    fun headingSize(level: Int) = headingSizes.getOrElse(level - 1) { 1f }

    /** In pixels. */
    fun headingSpace(level: Int) = (if (level <= 2) headingSpace else headingSpace / 2).dp

    fun decoration(level: Int) = if (level <= 2) decoration else HeadingDecoration.NONE

    fun font(context: Context): Typeface? = font?.invoke(context)

    fun titleFont(context: Context): Typeface? =
        (headingFont ?: font)?.invoke(context)?.let {
            if (boldTitle) Typeface.create(it, Typeface.BOLD) else it
        }

    /** @param context has the theme of the app */
    fun look(context: Context, @ColorInt background: Int, drawn: Boolean) =
        MarkdownLook(
            this,
            accent?.let {
                val color =
                    if (it != THEME_ACCENT) it
                    else context.getColorFromAttr(androidx.appcompat.R.attr.colorPrimary)
                readable(color, context.getContrastFontColor(background), background)
            },
            if (drawn) headingFont?.invoke(context) else null,
            drawn,
        )
}

/**
 * A [NoteStyle] on the background of a note.
 *
 * @param accent see [NoteStyle], readable on that background
 * @param drawn whether the note shows spans that draw themselves or have a font of the app. Widgets
 *   only show those of the platform.
 */
data class MarkdownLook(
    val style: NoteStyle = NoteStyle.STANDARD,
    val accent: Int? = null,
    val headingFont: Typeface? = null,
    val drawn: Boolean = false,
) {
    val headingColor: Int?
        get() = accent.takeIf { style.colorHeadings }
}

/** [accent] moved towards the [text] color until it can be read. */
@ColorInt
private fun readable(@ColorInt accent: Int, @ColorInt text: Int, @ColorInt background: Int): Int {
    val opaque = ColorUtils.setAlphaComponent(background, 255)
    return (0..4)
        .map { ColorUtils.blendARGB(accent, text, it / 5f) }
        .firstOrNull { ColorUtils.calculateContrast(it, opaque) >= MIN_CONTRAST } ?: text
}

private const val MIN_CONTRAST = 4.5
