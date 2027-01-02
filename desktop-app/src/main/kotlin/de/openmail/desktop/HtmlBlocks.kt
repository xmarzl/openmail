package de.openmail.desktop

import de.openmail.mail.isAllowedLink
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/*
 * Formatierte Ansicht einer HTML-Mail ohne Browser. Die Mail wird in Absätze zerlegt, die die App selbst zeichnet:
 * Überschriften, fett, kursiv, Listen, Zitate, Tabellenzeilen, Links.
 *
 * Bewusst nicht dabei: JavaScript, Farben und Schriften des Absenders, Hintergrundbilder.
 * Bilder stehen als eigener Absatz mit ihrer Quelle da. Die Ansicht lädt hier nichts: eingebettete Bilder holt der
 * Controller vom eigenen Mailserver, Bilder aus dem Internet erst nach „Bilder laden“. Zählpixel (1 bis 2 Punkte groß)
 * und Bilder über HTTP fallen weg. Nichts wird ausgeführt. Links öffnen erst nach Bestätigung.
 */

enum class Mark { BOLD, ITALIC, UNDERLINE, STRIKE, CODE }

/** Ausgezeichnete Stelle im Text eines Absatzes: [start, end). [link] ist ein geprüftes Ziel (http, https, mailto). */
data class RichSpan(val start: Int, val end: Int, val marks: Set<Mark> = emptySet(), val link: String? = null)

enum class BlockKind { PARAGRAPH, HEADING, LIST_ITEM, PREFORMATTED, RULE, IMAGE }

data class RichBlock(
    val kind: BlockKind,
    val text: String,
    val spans: List<RichSpan> = emptyList(),
    /** Ebene der Überschrift, 1 bis 3 (h4 bis h6 zählen als 3). */
    val level: Int = 0,
    /** Tiefe des Zitats (`blockquote`). */
    val quote: Int = 0,
    /** Tiefe der Liste, ab 1. */
    val indent: Int = 0,
    /** Zeichen vor einem Listenpunkt: „•“ oder „1.“. */
    val bullet: String? = null,
    /** Nur [BlockKind.IMAGE]: Quelle des Bildes, `cid:<id>` (eingebettet) oder eine `https://`-Adresse. [text] ist der Ersatztext. */
    val image: String? = null,
    /** Nur [BlockKind.IMAGE]: geprüftes Linkziel, wenn das Bild in einem Link steht. */
    val link: String? = null,
)

/** Bilder der Mail, die aus dem Internet kämen (nur HTTPS). Die App lädt sie erst nach „Bilder laden“. */
fun remoteImageUrls(blocks: List<RichBlock>): List<String> =
    blocks.filter { it.kind == BlockKind.IMAGE }.mapNotNull { it.image }.filter { it.startsWith("https://") }.distinct()

private const val MAX_HTML_CHARS = 2_000_000
private const val MAX_BLOCKS = 5_000
private val SKIPPED = setOf("script", "style", "head", "title", "meta", "link", "noscript", "template", "svg", "iframe", "object", "embed", "form", "input", "button", "select", "textarea", "video", "audio", "canvas")
private val BLOCK_TAGS = setOf("p", "div", "section", "article", "header", "footer", "main", "aside", "nav", "address", "figure", "figcaption", "center", "dl", "dt", "dd", "tbody", "thead", "tfoot", "table", "body", "html")
private val HIDDEN = Regex("display\\s*:\\s*none|visibility\\s*:\\s*hidden|mso-hide\\s*:\\s*all|max-height\\s*:\\s*0(px)?\\s*(;|$)|font-size\\s*:\\s*0(px)?\\s*(;|$)", RegexOption.IGNORE_CASE)

fun htmlToBlocks(html: String): List<RichBlock> {
    val doc = Jsoup.parse(html.take(MAX_HTML_CHARS))
    val walker = HtmlWalker()
    walker.walk(doc.body())
    walker.flush()
    return walker.blocks
}

private class HtmlWalker {
    val blocks = mutableListOf<RichBlock>()
    private val text = StringBuilder()
    private val spans = mutableListOf<RichSpan>()
    private val marks = ArrayDeque<Mark>()
    private var link: String? = null
    private var quote = 0
    private val lists = ArrayDeque<IntArray>() // je Liste: [0] = nächste Nummer, 0 bei ungeordnet
    private var kind = BlockKind.PARAGRAPH
    private var level = 0
    private var bullet: String? = null
    private var pre = false

    fun flush() {
        // Leerraum am Rand entfernen und die Stellen mitverschieben.
        var start = 0
        var end = text.length
        while (start < end && text[start].isWhitespace()) start++
        while (end > start && text[end - 1].isWhitespace()) end--
        if (end > start && blocks.size < MAX_BLOCKS) {
            val kept = spans.mapNotNull { s ->
                val a = maxOf(s.start, start) - start
                val b = minOf(s.end, end) - start
                if (b > a) s.copy(start = a, end = b) else null
            }
            blocks += RichBlock(kind, text.substring(start, end), kept, level, quote, if (kind == BlockKind.LIST_ITEM) lists.size.coerceAtLeast(1) else 0, bullet)
        }
        text.setLength(0)
        spans.clear()
        kind = if (pre) BlockKind.PREFORMATTED else BlockKind.PARAGRAPH
        level = 0
        bullet = null
    }

    private fun append(s: String) {
        if (s.isEmpty()) return
        val from = text.length
        text.append(s)
        if (marks.isNotEmpty() || link != null) spans += RichSpan(from, text.length, marks.toSet(), link)
    }

    private fun appendText(raw: String) {
        if (pre) return append(raw.replace("\r", ""))
        val collapsed = raw.replace('\u00A0', ' ').replace(Regex("\\s+"), " ")
        // Kein doppelter Leerraum und keiner am Zeilenanfang.
        val lead = text.isEmpty() || text.last().isWhitespace()
        append(if (lead) collapsed.trimStart() else collapsed)
    }

    private inline fun withMark(mark: Mark, body: () -> Unit) {
        marks.addLast(mark)
        body()
        marks.removeLast()
    }

    private fun children(e: Element) = e.childNodes().forEach { walk(it) }

    private fun block(e: Element) {
        flush()
        children(e)
        flush()
    }

    /** Bild als eigener Absatz, wenn die Quelle eingebettet (`cid:`) oder HTTPS ist und es kein Zählpixel ist. Sonst nur der Ersatztext. */
    private fun image(node: Element) {
        val alt = node.attr("alt").trim().takeIf { it.length <= 200 }.orEmpty()
        val src = node.attr("src").trim()
        val tiny = listOf("width", "height").any { a -> node.attr(a).trim().removeSuffix("px").toIntOrNull()?.let { it <= 2 } == true }
        val source = when {
            tiny -> null
            src.startsWith("cid:", ignoreCase = true) -> "cid:" + src.substring(4).trim().removePrefix("<").removeSuffix(">")
            src.startsWith("https://", ignoreCase = true) && src.length <= 2000 -> "https://" + src.substring(8)
            else -> null
        }
        if (source == null || source.length <= 8 && source.startsWith("https://")) {
            if (alt.isNotEmpty()) appendText("[Bild: $alt]")
            return
        }
        flush()
        if (blocks.size < MAX_BLOCKS) blocks += RichBlock(BlockKind.IMAGE, alt, quote = quote, image = source, link = link)
    }

    fun walk(node: Node) {
        if (node is TextNode) return appendText(node.wholeText)
        if (node !is Element) return
        val tag = node.normalName()
        if (tag in SKIPPED || node.hasAttr("hidden") || HIDDEN.containsMatchIn(node.attr("style"))) return
        when (tag) {
            "br" -> append("\n")
            "hr" -> { flush(); if (blocks.size < MAX_BLOCKS) blocks += RichBlock(BlockKind.RULE, "", quote = quote) }
            "h1", "h2", "h3", "h4", "h5", "h6" -> {
                flush()
                kind = BlockKind.HEADING
                level = (tag[1] - '0').coerceIn(1, 3)
                children(node)
                flush()
            }
            "blockquote" -> { flush(); quote++; children(node); flush(); quote-- }
            "ul", "ol" -> {
                flush()
                lists.addLast(intArrayOf(if (tag == "ol") (node.attr("start").toIntOrNull() ?: 1) else 0))
                children(node)
                flush()
                lists.removeLast()
            }
            "li" -> {
                flush()
                kind = BlockKind.LIST_ITEM
                val counter = lists.lastOrNull()
                bullet = if (counter != null && counter[0] > 0) "${counter[0]++}." else "•"
                children(node)
                flush()
            }
            "pre" -> { flush(); pre = true; kind = BlockKind.PREFORMATTED; children(node); flush(); pre = false; kind = BlockKind.PARAGRAPH }
            "tr" -> block(node)
            "td", "th" -> {
                // Zellen einer Zeile nebeneinander, getrennt durch Abstand. Layout-Tabellen mit einer Zelle bleiben Absätze.
                val many = node.parent()?.children()?.count { it.normalName() == "td" || it.normalName() == "th" } ?: 1
                if (many > 1 && node.select("p, div, table, ul, ol, h1, h2, h3, h4, h5, h6, blockquote").isEmpty()) {
                    if (text.isNotBlank()) append("   ")
                    if (tag == "th") withMark(Mark.BOLD) { children(node) } else children(node)
                } else {
                    block(node)
                }
            }
            "a" -> {
                val href = node.attr("href").trim()
                val outer = link
                if (isAllowedLink(href)) link = href
                children(node)
                link = outer
            }
            "b", "strong" -> withMark(Mark.BOLD) { children(node) }
            "i", "em", "cite" -> withMark(Mark.ITALIC) { children(node) }
            "u", "ins" -> withMark(Mark.UNDERLINE) { children(node) }
            "s", "strike", "del" -> withMark(Mark.STRIKE) { children(node) }
            "code", "tt", "kbd" -> withMark(Mark.CODE) { children(node) }
            "img" -> image(node)
            else -> if (tag in BLOCK_TAGS) block(node) else children(node)
        }
    }
}

/** Reiner Text der formatierten Ansicht (für Tests und Suche). Listenpunkte tragen ihr Zeichen. */
fun blocksToText(blocks: List<RichBlock>): String = blocks.joinToString("\n\n") { b ->
    when (b.kind) {
        BlockKind.RULE -> "---"
        BlockKind.IMAGE -> if (b.text.isEmpty()) "[Bild]" else "[Bild: ${b.text}]"
        BlockKind.LIST_ITEM -> "${b.bullet} ${b.text}"
        else -> b.text
    }
}
