package de.openmail.mail

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLDecoder

/*
 * Aufbereitung des Textteils einer Mail für die Anzeige. Reine Logik ohne Android und ohne Compose,
 * damit Android- und Desktop-App sie teilen und Unit-Tests sie prüfen.
 *
 * Warum: Der Textteil ist oft hart auf etwa 72 Zeichen umbrochen. Auf einem schmalen Bildschirm entstehen
 * daraus zerhackte Zeilen. Zitate stehen als ">"-Zeilen im Text, Links als Fußnoten ("Text [1]" plus Block "Links:").
 */

/** Anklickbare Stelle im Text: [start, end) und das Ziel (https://..., http://..., mailto:...). */
data class LinkSpan(val start: Int, val end: Int, val url: String)

/**
 * Ein Absatz der Mail. quoteLevel 0 = eigener Text, 1+ = Zitat-Ebene (">"). Text ist neu umbrochen (weiche Umbrüche entfernt).
 * [links] sind die anklickbaren Stellen in [text]: erkannte Adressen und aufgelöste Fußnoten.
 */
data class TextBlock(val quoteLevel: Int, val text: String, val links: List<LinkSpan> = emptyList())

// --- Links ------------------------------------------------------------------------------------------------------

private val LINK = Regex(
    "\\b(https?://[^\\s<>\"]+)" +
        "|(?<![\\w@./-])(www\\.[^\\s<>\"]+)" +
        "|\\b(mailto:[^\\s<>\"]+)" +
        "|(?<![\\w.+-])([a-z0-9][a-z0-9._%+-]*@[a-z0-9-]+(?:\\.[a-z0-9-]+)+)",
    RegexOption.IGNORE_CASE,
)
private val WWW_OK = Regex("^www\\.[a-z0-9-]+\\.[a-z0-9].*", RegexOption.IGNORE_CASE)
private val MAIL_OK = Regex("^[^@\\s<>,;]+@[^@\\s<>,;]+\\.[^@\\s<>,;]+$")
private const val TRAILING = ".,;:!?'\"»«“”„…*_"
private const val MAX_LINK_LENGTH = 2000

/** Nur diese Ziele öffnet die App: http, https und mailto. Keine Steuerzeichen, keine Leerzeichen. */
fun isAllowedLink(url: String): Boolean {
    if (url.length > MAX_LINK_LENGTH || url.any { it.isWhitespace() || it.isISOControl() }) return false
    val lower = url.lowercase()
    return when {
        lower.startsWith("https://") -> url.length > 8 && url.toHttpUrlOrNull() != null
        lower.startsWith("http://") -> url.length > 7 && url.toHttpUrlOrNull() != null
        lower.startsWith("mailto:") -> url.length > 7
        else -> false
    }
}

/** Host eines http(s)-Ziels, so wie der Browser ihn auflöst (Sonderzeichen-Domains als Punycode). Sonst null. */
fun linkHost(url: String): String? = if (url.startsWith("mailto:", ignoreCase = true)) null else url.toHttpUrlOrNull()?.host

/** Adressen aus einem `mailto:`-Ziel (ohne Betreff und andere Zusätze). Ungültiges fällt weg. */
fun mailtoAddresses(url: String): List<String> {
    if (!url.startsWith("mailto:", ignoreCase = true)) return emptyList()
    val raw = url.substring(7).substringBefore('?')
    val decoded = try {
        URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8")
    } catch (e: Exception) {
        return emptyList()
    }
    return decoded.split(',').map { it.trim() }.filter { MAIL_OK.matches(it) }
}

/**
 * Findet anklickbare Stellen: http/https-Adressen, `www.`-Adressen (als https) und E-Mail-Adressen (als mailto).
 * Abschließende Satzzeichen und schließende Klammern ohne Gegenstück gehören nicht zum Link. Nichts außer http, https, mailto.
 */
fun findLinks(text: String): List<LinkSpan> {
    val out = mutableListOf<LinkSpan>()
    for (m in LINK.findAll(text)) {
        val shown = trimLinkEnd(m.value)
        if (shown.isEmpty()) continue
        val url = when {
            m.groups[1] != null -> shown.substring(0, shown.indexOf(':')).lowercase() + shown.substring(shown.indexOf(':'))
            m.groups[2] != null -> if (WWW_OK.matches(shown)) "https://$shown" else continue
            m.groups[3] != null -> if (mailtoAddresses(shown).isNotEmpty()) "mailto:" + shown.substring(7) else continue
            else -> if (MAIL_OK.matches(shown)) "mailto:$shown" else continue
        }
        if (!isAllowedLink(url)) continue
        out += LinkSpan(m.range.first, m.range.first + shown.length, url)
    }
    return out
}

private fun trimLinkEnd(raw: String): String {
    var s = raw
    while (s.isNotEmpty()) {
        val last = s.last()
        val drop = when (last) {
            ')' -> s.count { it == '(' } < s.count { it == ')' }
            ']' -> s.count { it == '[' } < s.count { it == ']' }
            '}' -> s.count { it == '{' } < s.count { it == '}' }
            '-' -> '@' in s && "://" !in s
            else -> last in TRAILING
        }
        if (!drop) break
        s = s.dropLast(1)
    }
    return s
}

// --- Text neu umbrechen -----------------------------------------------------------------------------------------

private class Line(val level: Int, val content: String, val flowed: Boolean, val rawLength: Int)

private val QUOTE_PREFIX = Regex("^(?:>[ \\t]?)+")
private val BULLET_ONLY = setOf("*", "-", "•", "·")
private val BULLET_START = Regex("^[-*•·] +\\S")
private val LIST_START = Regex("^(?:[-*•·–]\\s*\\S|\\d{1,3}[.)]\\s+\\S)")
private val FOOTNOTE_ENTRY = Regex("^\\[(\\d{1,3})]\\s+(\\S+)$")
private val FOOTNOTE_MARK = Regex("[ \\t]*\\[(\\d{1,3})]")
private val DASHES = Regex("^-{2,}$")
private const val MIN_WRAP = 50
private const val MAX_WRAP = 100
private const val FULL_LINE_SHARE = 0.6
private const val TOKEN_LEAD = "(„“\"'«»"
private const val TOKEN_TAIL = ").,;:!?“”\"'«»"

/**
 * Zerlegt den Textteil einer Mail in Absätze.
 * - Leerzeilen trennen Absätze. Mehrere Leerzeilen zählen wie eine.
 * - Harte Umbrüche im Absatz werden zusammengefügt: immer bei Zeilen mit Leerzeichen am Ende (format=flowed),
 *   sonst nur, wenn die Mail erkennbar fest umbrochen ist und die Zeile „fast voll“ war.
 * - Kurze, bewusste Zeilen bleiben eigene Zeilen: Listen, Grußformel, Signatur (`-- `).
 * - `>` am Zeilenanfang wird entfernt und als [TextBlock.quoteLevel] geführt.
 * - Fußnoten `[1]` mit Block `Links:` am Ende: Der Verweis wird aufgelöst und der Block entfällt.
 *   Ist der Block nicht eindeutig, bleibt der Text unverändert.
 */
fun parseMailText(raw: String): List<TextBlock> {
    val all = raw.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val (bodyLines, notes) = splitFootnotes(all)
    val lines = mergeLoneBullets(bodyLines.map(::parseLine))
    val hardWrapped = lines.none { it.rawLength > MAX_WRAP && ' ' in it.content.trim() }
    val widths = if (!hardWrapped) emptyMap() else lines.filter { ' ' in it.content.trim() }
        .groupBy { it.level }.mapValues { (_, l) -> l.maxOf { it.rawLength } }.filterValues { it >= MIN_WRAP }

    val blocks = mutableListOf<TextBlock>()
    val paragraph = mutableListOf<Line>()
    fun flush() {
        if (paragraph.isEmpty()) return
        blocks += buildBlock(paragraph, widths[paragraph.first().level], notes)
        paragraph.clear()
    }
    for (line in lines) {
        if (line.content.isBlank()) { flush(); continue }
        if (paragraph.isNotEmpty() && paragraph.last().level != line.level) flush()
        paragraph += line
    }
    flush()
    return blocks
}

private fun parseLine(raw: String): Line {
    val prefix = QUOTE_PREFIX.find(raw)?.value.orEmpty()
    val rest = raw.substring(prefix.length)
    val lead = rest.takeWhile { it == ' ' || it == '\t' || it == '\u00A0' }
    // Tabs und geschützte Leerzeichen am Anfang sind Reste der HTML-Umwandlung: weg damit. Einfache Leerzeichen bleiben.
    val body = if (lead.any { it != ' ' }) rest.substring(lead.length) else rest
    val flowed = body.endsWith(" ") && body.trim() != "--"
    return Line(prefix.count { it == '>' }, body.trimEnd(), flowed, raw.trimEnd().length)
}

/** Ein Aufzählungszeichen allein auf einer Zeile (Rest der HTML-Umwandlung) gehört zur nächsten Textzeile. */
private fun mergeLoneBullets(lines: List<Line>): List<Line> {
    val out = mutableListOf<Line>()
    var i = 0
    while (i < lines.size) {
        val line = lines[i]
        if (line.content.trim() in BULLET_ONLY) {
            var j = i + 1
            while (j < lines.size && lines[j].content.isBlank() && lines[j].level == line.level) j++
            val next = lines.getOrNull(j)
            if (next != null && next.level == line.level && next.content.isNotBlank() && next.content.trim() !in BULLET_ONLY) {
                out += Line(next.level, "• " + next.content.trimStart(), next.flowed, next.rawLength)
                i = j + 1
                continue
            }
        }
        out += line
        i++
    }
    return out
}

private fun joins(a: Line, b: Line, width: Int?): Boolean {
    if (a.content.trim() == "--") return false
    if (a.flowed) return !BULLET_START.containsMatchIn(b.content)
    if (width == null) return false
    if (b.content.startsWith(" ") || LIST_START.containsMatchIn(b.content)) return false
    val firstWord = b.content.trimStart().takeWhile { !it.isWhitespace() }
    return a.rawLength >= width * FULL_LINE_SHARE && a.rawLength + 1 + firstWord.length > width
}

private fun buildBlock(lines: List<Line>, width: Int?, notes: Map<Int, String>): TextBlock {
    val sb = StringBuilder()
    lines.forEachIndexed { i, line ->
        val content = if (BULLET_START.containsMatchIn(line.content)) "• " + line.content.substring(1).trimStart() else line.content
        if (i == 0) {
            sb.append(content)
        } else if (joins(lines[i - 1], line, width)) {
            sb.append(' ').append(content.trimStart())
        } else {
            sb.append('\n').append(content)
        }
    }
    val (text, noteLinks) = resolveFootnotes(sb.toString(), notes)
    val found = findLinks(text).filter { f -> noteLinks.none { n -> f.start < n.end && n.start < f.end } }
    return TextBlock(lines.first().level, text, (noteLinks + found).sortedBy { it.start })
}

/**
 * Trennt einen Fußnotenblock am Ende ab: Zeile `Links:`, optional Striche, dann nur Zeilen `[n] Adresse`.
 * Liefert die übrigen Zeilen und die Zuordnung. Nicht eindeutig (fremde Zeile, unerlaubtes Ziel, doppelte Nummer,
 * Nummer ohne Verweis im Text): alles bleibt, die Zuordnung ist leer.
 */
private fun splitFootnotes(lines: List<String>): Pair<List<String>, Map<Int, String>> {
    val notes = LinkedHashMap<Int, String>()
    var i = lines.indexOfLast { it.isNotBlank() }
    while (i >= 0) {
        val t = lines[i].trim()
        val entry = FOOTNOTE_ENTRY.matchEntire(t)
        when {
            entry != null -> {
                val n = entry.groupValues[1].toInt()
                val url = entry.groupValues[2]
                if (n in notes || !isAllowedLink(url)) return lines to emptyMap()
                notes[n] = url
            }
            t.isEmpty() || DASHES.matches(t) -> Unit
            t.equals("Links:", ignoreCase = true) -> {
                if (notes.isEmpty()) return lines to emptyMap()
                val body = lines.subList(0, i)
                val used = body.flatMap { l -> FOOTNOTE_MARK.findAll(l).map { it.groupValues[1].toInt() } }.toSet()
                return if (used.containsAll(notes.keys)) body to notes else lines to emptyMap()
            }
            else -> return lines to emptyMap()
        }
        i--
    }
    return lines to emptyMap()
}

/** Ersetzt `Wort [n]` durch `Wort` und macht das Wort zum Link auf das Ziel der Fußnote. Ohne Wort davor bleibt `[n]` als Link. */
private fun resolveFootnotes(text: String, notes: Map<Int, String>): Pair<String, List<LinkSpan>> {
    if (notes.isEmpty()) return text to emptyList()
    val out = StringBuilder()
    val links = mutableListOf<LinkSpan>()
    var pos = 0
    for (m in FOOTNOTE_MARK.findAll(text)) {
        val url = notes[m.groupValues[1].toInt()] ?: continue
        out.append(text, pos, m.range.first)
        pos = m.range.last + 1
        var end = out.length
        var start = end
        while (start > 0 && !out[start - 1].isWhitespace()) start--
        while (start < end && out[start] in TOKEN_LEAD) start++
        while (end > start && out[end - 1] in TOKEN_TAIL) end--
        if (end > start && start >= (links.lastOrNull()?.end ?: 0)) {
            links += LinkSpan(start, end, url)
        } else {
            val markStart = out.length + m.value.indexOf('[')
            out.append(m.value)
            links += LinkSpan(markStart, out.length, url)
        }
    }
    out.append(text, pos, text.length)
    return out.toString() to links
}

// --- Aufbau der Ansicht -----------------------------------------------------------------------------------------

/** Welcher Teil der Mail gezeigt wird. */
enum class BodyView { TEXT, HTML, EMPTY }

/**
 * Die HTML-Ansicht hat Vorrang (Vorgabe des Inhabers vom 31.12.2026): Die Mail erscheint so, wie der Absender sie
 * gestaltet hat. Der Textteil erscheint, wenn es kein HTML gibt oder der Nutzer die Text-Ansicht wählt ([preferText]).
 */
fun chooseBodyView(text: String?, html: String?, preferText: Boolean = false): BodyView {
    val hasText = !text.isNullOrBlank()
    val hasHtml = !html.isNullOrBlank()
    return when {
        hasHtml && !(preferText && hasText) -> BodyView.HTML
        hasText -> BodyView.TEXT
        else -> BodyView.EMPTY
    }
}

/** Beide Teile vorhanden: die Oberfläche bietet den Umschalter zwischen „Text-Ansicht“ und „Original-Ansicht (HTML)“ an. */
fun hasBothBodies(text: String?, html: String?): Boolean = !text.isNullOrBlank() && !html.isNullOrBlank()

/** Abschnitt der Textansicht: eigener Text oder ein zusammenhängendes Zitat. */
sealed interface BodySegment {
    val blocks: List<TextBlock>

    data class Own(override val blocks: List<TextBlock>) : BodySegment

    /** [collapsed]: langes Zitat (zitierte Vorgängermail), anfangs eingeklappt. */
    data class Quote(override val blocks: List<TextBlock>, val collapsed: Boolean) : BodySegment
}

const val QUOTE_COLLAPSE_CHARS = 600
const val QUOTE_COLLAPSE_BLOCKS = 5

/**
 * Fasst Absätze zu Abschnitten zusammen. Ein Zitat ist anfangs eingeklappt, wenn es lang ist
 * ([QUOTE_COLLAPSE_BLOCKS] Absätze oder [QUOTE_COLLAPSE_CHARS] Zeichen) und die Mail auch eigenen Text hat.
 */
fun segmentBody(blocks: List<TextBlock>): List<BodySegment> {
    val hasOwn = blocks.any { it.quoteLevel == 0 }
    val out = mutableListOf<BodySegment>()
    var i = 0
    while (i < blocks.size) {
        val quoted = blocks[i].quoteLevel > 0
        var j = i
        while (j < blocks.size && (blocks[j].quoteLevel > 0) == quoted) j++
        val run = blocks.subList(i, j).toList()
        out += if (quoted) {
            val long = run.size >= QUOTE_COLLAPSE_BLOCKS || run.sumOf { it.text.length } >= QUOTE_COLLAPSE_CHARS
            BodySegment.Quote(run, collapsed = hasOwn && long)
        } else {
            BodySegment.Own(run)
        }
        i = j
    }
    return out
}

private const val HEADING_MAX_CHARS = 60

/** Kurze Zeile ganz in Großbuchstaben (Rest einer HTML-Überschrift): Die Oberfläche setzt sie als Zwischentitel ab. */
fun isHeadingBlock(block: TextBlock): Boolean {
    val t = block.text
    if (t.length > HEADING_MAX_CHARS || '\n' in t || block.links.isNotEmpty()) return false
    val letters = t.filter { it.isLetter() }
    return letters.length >= 3 && letters.all { it.isUpperCase() }
}

// --- HTML-Ansicht -----------------------------------------------------------------------------------------------

/** Die Richtlinie sperrt alles außer Inline-Stilen und eingebetteten Bildern (`data:`). Kein Skript, kein Netz, kein Formular. */
const val SAFE_HTML_CSP = "default-src 'none'; style-src 'unsafe-inline'; img-src data:; base-uri 'none'; form-action 'none'"

/** Wie [SAFE_HTML_CSP], zusätzlich Bilder über HTTPS. Nur nach Tipp des Nutzers auf „Bilder laden“, nur für diese Mail. */
const val SAFE_HTML_CSP_IMAGES = "default-src 'none'; style-src 'unsafe-inline'; img-src data: https:; base-uri 'none'; form-action 'none'"

/** Grenzen für eingebettete Bilder: je Bild, je Mail zusammen, Anzahl. Was darüber liegt, bleibt leer. */
const val INLINE_IMAGE_MAX_BYTES = 3L * 1024 * 1024
const val INLINE_IMAGES_TOTAL_BYTES = 10L * 1024 * 1024
const val INLINE_IMAGES_MAX_COUNT = 30

/** Bildtypen, die als `data:`-Adresse in die Ansicht dürfen. Kein SVG: das kann Skripte und Nachladen enthalten. */
private val INLINE_IMAGE_TYPES = setOf("image/png", "image/jpeg", "image/gif", "image/webp", "image/bmp")

fun isInlineImageType(type: String): Boolean = type.trim().lowercase() in INLINE_IMAGE_TYPES

private val CID_REF = Regex("""cid:([^"'\s>)]+)""", RegexOption.IGNORE_CASE)

private fun cleanCid(cid: String): String = cid.trim().removePrefix("<").removeSuffix(">")

/** Alle `cid:`-Verweise im HTML (ohne `cid:`, ohne spitze Klammern). */
fun referencedCids(html: String?): Set<String> =
    if (html == null) emptySet() else CID_REF.findAll(html).map { cleanCid(it.groupValues[1]) }.toSet()

class MailParts(val attachments: List<Attachment>, val inline: List<InlineImage>)

/**
 * Trennt die Teile einer Mail in echte Anhänge und eingebettete Bilder. Eingebettet ist ein Teil nur, wenn die Mail
 * einen HTML-Teil hat, der Teil ein Bild mit Content-ID ist und das HTML ihn zeigt oder er als „inline“ markiert ist.
 * Alles andere bleibt Anhang: lieber ein Bild zu viel in der Liste als ein Anhang, den niemand sieht.
 */
fun splitParts(parts: List<BodyPart>, html: String?): MailParts {
    val shown = referencedCids(html)
    val attachments = mutableListOf<Attachment>()
    val inline = mutableListOf<InlineImage>()
    for (p in parts) {
        val cid = p.cid?.let(::cleanCid)?.takeIf { it.isNotEmpty() }
        val embedded = html != null && cid != null && p.type.trim().lowercase().startsWith("image/") &&
            (cid in shown || p.disposition?.trim()?.lowercase() == "inline")
        if (embedded) inline += InlineImage(cid!!, p.blobId, p.type, p.size)
        else attachments += Attachment(p.blobId, p.name ?: "anhang", p.type, p.size)
    }
    return MailParts(attachments, inline)
}

/**
 * Ersetzt `cid:`-Verweise durch die geladenen Bilder ([data]: Content-ID zu fertiger `data:`-Adresse).
 * Unbekannte Verweise bleiben stehen und zeigen dann nichts.
 */
fun embedInlineImages(html: String, data: Map<String, String>): String =
    if (data.isEmpty()) html else CID_REF.replace(html) { m -> data[cleanCid(m.groupValues[1])] ?: m.value }

private val REMOTE_IMAGE = Regex(
    """<img\b[^>]*\ssrc\s*=\s*["']?\s*https?:|\sbackground\s*=\s*["']?\s*https?:|url\(\s*["']?\s*https?:""",
    RegexOption.IGNORE_CASE,
)

/** Die Mail will Bilder aus dem Internet laden. Dann zeigt die Oberfläche den Hinweis mit „Bilder laden“. */
fun hasRemoteImages(html: String?): Boolean = html != null && REMOTE_IMAGE.containsMatchIn(html)

/**
 * Rahmen für eine HTML-Mail in der gehärteten Ansicht: Richtlinie zuerst, dann ein lesbares Grund-Layout.
 * [dark] erzwingt helle Schrift auf durchsichtigem Grund, weil Mails ihre Farben oft fest vorgeben.
 * Der Rahmen schützt nicht allein: JavaScript und Netzzugriff schaltet die Ansicht selbst ab.
 * [remoteImages] erlaubt zusätzlich Bilder über HTTPS (nur nach Tipp des Nutzers). Skripte, Schriften, Rahmen bleiben gesperrt.
 */
fun safeHtmlDocument(html: String, dark: Boolean, remoteImages: Boolean = false): String {
    val text = if (dark) "#E6E1E5" else "#1C1B1F"
    val link = if (dark) "#D0BCFF" else "#6750A4"
    val line = if (dark) "#49454F" else "#CAC4D0"
    val base = "html,body{margin:0;padding:0;background:transparent;color:$text}" +
        "body{font-family:sans-serif;font-size:16px;line-height:1.5;overflow-wrap:anywhere;word-wrap:break-word}" +
        "img,table,video{max-width:100%!important;height:auto}pre{white-space:pre-wrap}" +
        "a{color:$link}blockquote{margin:8px 0 8px 4px;padding-left:12px;border-left:3px solid $line}"
    val force = if (!dark) "" else
        "*{color:$text!important;background-color:transparent!important;background-image:none!important;border-color:$line!important}" +
            "a,a *{color:$link!important}"
    return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" +
        "<meta http-equiv=\"Content-Security-Policy\" content=\"${if (remoteImages) SAFE_HTML_CSP_IMAGES else SAFE_HTML_CSP}\">" +
        "<meta name=\"referrer\" content=\"no-referrer\">" +
        "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
        "<style>$base$force</style></head><body>$html</body></html>"
}
