package com.philkes.notallyx.presentation.view.note

import com.philkes.notallyx.data.model.isNoteUrl
import com.philkes.notallyx.utils.findBareUrls
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.Code
import org.commonmark.node.Document
import org.commonmark.node.HardLineBreak
import org.commonmark.node.Heading
import org.commonmark.node.HtmlInline
import org.commonmark.node.Image
import org.commonmark.node.Link
import org.commonmark.node.ListItem
import org.commonmark.node.Node
import org.commonmark.node.Paragraph
import org.commonmark.node.SoftLineBreak
import org.commonmark.node.Text
import org.commonmark.parser.Parser
import org.commonmark.renderer.html.AttributeProvider
import org.commonmark.renderer.html.CoreHtmlNodeRenderer
import org.commonmark.renderer.html.HtmlNodeRendererContext
import org.commonmark.renderer.html.HtmlRenderer

private val parser = Parser.builder().extensions(markdownExtensions).build()
private val renderer =
    HtmlRenderer.builder()
        .extensions(markdownExtensions)
        .escapeHtml(true)
        .sanitizeUrls(true)
        .urlSanitizer(markdownUrlSanitizer)
        .attributeProviderFactory { HeadingIds() }
        .softbreak("<br />")
        .nodeRendererFactory(::WebHtmlRenderer)
        .build()

/** The look of [markdownToHtml] inside a `main` element. Paper shows no arrows for folding. */
internal const val MARKDOWN_HTML_STYLE =
    """
<style>
    main h1, main h2, main h3, main h4, main h5, main h6 { line-height: 1.2; margin: 1em 0 0.4em; }
    main h1 { font-size: 1.4em; }
    main h2 { font-size: 1.25em; }
    main h3 { font-size: 1.1em; }
    main h4, main h5, main h6 { font-size: 1em; }
    summary { cursor: pointer; margin: 1em 0 0.4em; }
    summary > * { display: inline; }
    blockquote { margin: 1em 0; padding: 0.1em 1em; border-left: 3px solid #888; font-style: italic; }
    code { background: #8883; border-radius: 4px; padding: 0.1em 0.3em; }
    pre { background: #8882; border-radius: 8px; padding: 0.8em 1em; white-space: pre-wrap; }
    pre code { background: none; padding: 0; }
    hr { border: 0; border-top: 1px solid #8888; margin: 1.5em 0; }
    li.task { list-style: none; margin-left: -1.4em; }
    li.task > p:first-of-type { display: inline; }
    @media print {
        summary { list-style: none; break-after: avoid; }
        summary::-webkit-details-marker { display: none; }
    }
</style>
"""

/** Renders [source] for browsers, where the chapter below each heading can be folded. */
internal fun markdownToHtml(source: String): String = renderer.render(parser.parse(source))

/** Lets links to a heading of the note jump there, one instance is used per rendering. */
private class HeadingIds : AttributeProvider {
    private val anchors = HeadingAnchors()

    override fun setAttributes(
        node: Node,
        tagName: String,
        attributes: MutableMap<String, String>,
    ) {
        if (node !is Heading) return
        val title = node.plainText()
        if (title.isNotBlank()) attributes["id"] = anchors.next(title)
    }

    private fun Heading.plainText() = buildString {
        accept(
            object : AbstractVisitor() {
                override fun visit(text: Text) {
                    append(text.literal)
                }

                override fun visit(code: Code) {
                    append(code.literal)
                }

                override fun visit(html: HtmlInline) {
                    append(html.literal)
                }

                override fun visit(lineBreak: SoftLineBreak) {
                    append(' ')
                }

                override fun visit(lineBreak: HardLineBreak) {
                    append(' ')
                }
            }
        )
    }
}

private class WebHtmlRenderer(context: HtmlNodeRendererContext) : CoreHtmlNodeRenderer(context) {
    private val writer = context.writer

    override fun visit(document: Document) {
        val openChapters = ArrayDeque<Int>()
        for (block in generateSequence(document.firstChild) { it.next }) {
            if (block !is Heading) {
                context.render(block)
                continue
            }
            while (openChapters.isNotEmpty() && openChapters.last() >= block.level) {
                openChapters.removeLast()
                writer.tag("/details")
            }
            if (block.hasContent) {
                openChapters.addLast(block.level)
                writer.tag("details", mapOf("open" to ""))
                writer.tag("summary")
                context.render(block)
                writer.tag("/summary")
            } else context.render(block)
        }
        repeat(openChapters.size) { writer.tag("/details") }
    }

    private val Heading.hasContent: Boolean
        get() = next?.let { it !is Heading || it.level > level } == true

    override fun visit(item: ListItem) {
        val text = (item.firstChild as? Paragraph)?.firstChild as? Text
        val task = text?.literal?.let(TASK_MARKER::find)
        if (task == null) {
            super.visit(item)
            return
        }
        text.literal = text.literal.substring(task.range.last + 1)
        writer.tag("li", mapOf("class" to "task"))
        val checked = if (task.groupValues[1] == " ") emptyMap() else mapOf("checked" to "")
        writer.tag("input", mapOf("type" to "checkbox", "disabled" to "") + checked, true)
        writer.text(" ")
        visitChildren(item)
        writer.tag("/li")
        writer.line()
    }

    /** Links URLs written as plain text, as the app does. */
    override fun visit(text: Text) {
        val literal = text.literal
        var end = 0
        if (generateSequence<Node>(text) { it.parent }.none { it is Link }) {
            literal.findBareUrls().forEach { url ->
                writer.text(literal.substring(end, url.start))
                writer.tag("a", mapOf("href" to url.url))
                writer.text(literal.substring(url.start, url.end))
                writer.tag("/a")
                end = url.end
            }
        }
        writer.text(literal.substring(end))
    }

    // Another note cannot be opened from the file, only its title is of use there
    override fun visit(link: Link) {
        if (link.destination.isNoteUrl()) visitChildren(link) else super.visit(link)
    }

    // Only its description, as in the app. The images of the note follow after the text.
    override fun visit(image: Image) = visitChildren(image)
}
