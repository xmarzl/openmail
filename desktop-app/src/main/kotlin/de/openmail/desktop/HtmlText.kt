package de.openmail.desktop

import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Macht aus einer HTML-Mail lesbaren Text. Die App enthält keinen Browser: es läuft kein JavaScript,
 * es wird nichts aus dem Netz geladen (keine Bilder, keine Zählpixel) und kein Link wird von selbst geöffnet.
 * Linkziele stehen in Klammern hinter dem Linktext, damit man sieht, wohin ein Link wirklich führt.
 */
fun htmlToText(html: String): String {
    val doc = Jsoup.parse(html.take(MAX_HTML_CHARS))
    doc.select("script, style, head, noscript, template, svg, iframe, object, embed").remove()
    val out = StringBuilder()
    render(doc.body(), out)
    return out.toString()
        .replace('\u00A0', ' ')
        .lines().joinToString("\n") { it.trim() }
        .replace(Regex("\n{3,}"), "\n\n")
        .trim()
}

private const val MAX_HTML_CHARS = 2_000_000
private val BLOCKS = setOf(
    "p", "div", "section", "article", "header", "footer", "table", "tr", "ul", "ol", "blockquote", "pre",
    "h1", "h2", "h3", "h4", "h5", "h6", "hr",
)

private fun render(node: Node, out: StringBuilder) {
    when (node) {
        is TextNode -> out.append(node.text().replace(Regex("\\s+"), " "))
        is Element -> {
            val tag = node.normalName()
            when (tag) {
                "br" -> out.append('\n')
                "li" -> out.append("\n- ")
                "td", "th" -> out.append(' ')
            }
            if (tag in BLOCKS) out.append('\n')
            node.childNodes().forEach { render(it, out) }
            if (tag == "a") {
                val href = node.attr("href").trim()
                val text = node.text().trim()
                val shown = href.startsWith("http://") || href.startsWith("https://") || href.startsWith("mailto:")
                if (shown && href != text && href.removePrefix("mailto:") != text) out.append(" (").append(href).append(')')
            }
            if (tag in BLOCKS) out.append('\n')
        }
    }
}
