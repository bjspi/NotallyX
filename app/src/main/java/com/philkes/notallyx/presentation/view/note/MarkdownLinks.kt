package com.philkes.notallyx.presentation.view.note

import java.net.URLDecoder
import java.util.Locale
import org.commonmark.renderer.html.DefaultUrlSanitizer

/** Also keeps links to other notes, see [com.philkes.notallyx.data.model.createNoteUrl]. */
internal val markdownUrlSanitizer = DefaultUrlSanitizer(listOf("http", "https", "mailto", "note"))

private const val CHAPTER_LINK_PREFIX = "#"
private val WHITESPACE = Regex("""[\s\u00A0]+""")
private val NOT_IN_ANCHOR = Regex("""[^\p{L}\p{M}\p{N}_ -]""")
private val LINK_TEXT_SYNTAX = Regex("""[\\\[\]`*<]""")
private const val OPENING_CHARACTERS = "([{\"'„“‚‘«»"

/** Names the headings of one note in their order as GitHub does, for links to them. */
internal class HeadingAnchors {
    private val used = HashSet<String>()

    fun next(title: String): String {
        val name =
            title
                .trim()
                .replace(WHITESPACE, " ")
                .lowercase(Locale.ROOT)
                .replace(NOT_IN_ANCHOR, "")
                .replace(' ', '-')
                .ifEmpty { "section" }
        var anchor = name
        var count = 0
        while (!used.add(anchor)) anchor = "$name-${++count}"
        return anchor
    }
}

/** Whether this leads to a heading of the same note, such as `#packing-list`. */
internal fun String.isChapterLink() = startsWith(CHAPTER_LINK_PREFIX)

/** The links to each of these headings, which must be all those of a note. */
internal fun List<MarkdownHeading>.chapterLinks(): List<String> {
    val anchors = HeadingAnchors()
    return map { CHAPTER_LINK_PREFIX + anchors.next(it.title) }
}

/** The heading that [link] leads to, `null` if there is none, as after renaming it. */
internal fun List<MarkdownHeading>.linkedBy(link: String): MarkdownHeading? {
    val decoded =
        try {
            // Not a form: a plus sign is no space here
            URLDecoder.decode(link.replace("+", "%2B"), "UTF-8")
        } catch (_: IllegalArgumentException) {
            link
        }
    val index = chapterLinks().indexOf(decoded.lowercase(Locale.ROOT))
    return getOrNull(index)
}

/**
 * Where to insert a link into [source] and what to insert.
 *
 * @param cursor `null` to add the link at the end in its own paragraph
 */
internal fun markdownLinkInsertion(
    source: CharSequence,
    cursor: Int?,
    text: String,
    url: String,
): Pair<Int, String> {
    val position = cursor?.coerceIn(0, source.length) ?: source.length
    val before = source.getOrNull(position - 1)
    val separator =
        when {
            before == null || before.isWhitespace() -> ""
            cursor == null -> "\n\n"
            before in OPENING_CHARACTERS -> ""
            else -> " "
        }
    val linkText =
        text.trim().replace(WHITESPACE, " ").replace(LINK_TEXT_SYNTAX) { "\\" + it.value }
    return position to "$separator[$linkText]($url)"
}
