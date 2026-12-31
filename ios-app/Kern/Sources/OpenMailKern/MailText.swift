import Foundation

/*
 * Aufbereitung des Textteils einer Mail für die Anzeige. Reine Logik ohne UIKit und SwiftUI.
 * Gleiche Regeln wie `MailText.kt` der Android-App, damit eine Mail in allen Apps gleich aussieht.
 *
 * Warum: Der Textteil ist oft hart auf etwa 72 Zeichen umbrochen. Auf einem schmalen Bildschirm entstehen
 * daraus zerhackte Zeilen. Zitate stehen als ">"-Zeilen im Text, Links als Fußnoten ("Text [1]" plus Block "Links:").
 */

/// Anklickbare Stelle im Text: [start, end) in UTF-16-Einheiten (wie `NSString`) und das Ziel (https://..., http://..., mailto:...).
public struct LinkSpan: Equatable, Sendable {
    public let start: Int
    public let end: Int
    public let url: String

    public init(start: Int, end: Int, url: String) {
        self.start = start
        self.end = end
        self.url = url
    }
}

/// Ein Absatz der Mail. quoteLevel 0 = eigener Text, 1+ = Zitat-Ebene (">"). Text ist neu umbrochen (weiche Umbrüche entfernt).
/// `links` sind die anklickbaren Stellen in `text`: erkannte Adressen und aufgelöste Fußnoten.
public struct TextBlock: Equatable, Sendable {
    public let quoteLevel: Int
    public let text: String
    public let links: [LinkSpan]

    public init(quoteLevel: Int, text: String, links: [LinkSpan] = []) {
        self.quoteLevel = quoteLevel
        self.text = text
        self.links = links
    }

    /// Der sichtbare Text eines Links.
    public func linkText(_ span: LinkSpan) -> String {
        (text as NSString).substring(with: NSRange(location: span.start, length: span.end - span.start))
    }
}

// --- Hilfen ------------------------------------------------------------------------------------------------------

private func regex(_ pattern: String, _ options: NSRegularExpression.Options = []) -> NSRegularExpression {
    try! NSRegularExpression(pattern: pattern, options: options)
}

private extension NSRegularExpression {
    func found(in s: String) -> Bool {
        firstMatch(in: s, range: NSRange(location: 0, length: (s as NSString).length)) != nil
    }

    func all(in s: String) -> [NSTextCheckingResult] {
        matches(in: s, range: NSRange(location: 0, length: (s as NSString).length))
    }
}

private func trimmed(_ s: String) -> String { s.trimmingCharacters(in: .whitespacesAndNewlines) }

private func trimStart(_ s: String) -> String { String(s.drop(while: { $0.isWhitespace })) }

private func trimEnd(_ s: String) -> String {
    var t = Substring(s)
    while let last = t.last, last.isWhitespace { t.removeLast() }
    return String(t)
}

private func isBlank(_ s: String) -> Bool { s.allSatisfy { $0.isWhitespace } }

// --- Links -------------------------------------------------------------------------------------------------------

private let linkPattern = regex(
    "\\b(https?://[^\\s<>\"]+)" +
        "|(?<![\\w@./-])(www\\.[^\\s<>\"]+)" +
        "|\\b(mailto:[^\\s<>\"]+)" +
        "|(?<![\\w.+-])([a-z0-9][a-z0-9._%+-]*@[a-z0-9-]+(?:\\.[a-z0-9-]+)+)",
    [.caseInsensitive]
)
private let wwwOk = regex("^www\\.[a-z0-9-]+\\.[a-z0-9].*", [.caseInsensitive])
private let trailing: Set<Character> = Set(".,;:!?'\"»«“”„…*_")
private let maxLinkLength = 2000

/// Nur diese Ziele öffnet die App: http, https und mailto. Keine Steuerzeichen, keine Leerzeichen.
public func isAllowedLink(_ url: String) -> Bool {
    let length = url.utf16.count
    if length > maxLinkLength { return false }
    for u in url.unicodeScalars where u.properties.isWhitespace || u.value < 0x20 || (u.value >= 0x7F && u.value <= 0x9F) {
        return false
    }
    let lower = url.lowercased()
    if lower.hasPrefix("https://") { return length > 8 && httpHost(url) != nil }
    if lower.hasPrefix("http://") { return length > 7 && httpHost(url) != nil }
    if lower.hasPrefix("mailto:") { return length > 7 }
    return false
}

/// Host eines http(s)-Ziels, so wie der Browser ihn auflöst (Sonderzeichen-Domains als Punycode). Sonst nil.
public func linkHost(_ url: String) -> String? {
    url.lowercased().hasPrefix("mailto:") ? nil : httpHost(url)
}

/// Zerlegt eine http(s)-Adresse von Hand, damit das Ergebnis nicht von der Foundation-Version abhängt.
/// Angaben vor `@` zählen nicht zum Host. Liefert nil, wenn kein gültiger Host da ist.
func httpHost(_ url: String) -> String? {
    let lower = url.lowercased()
    let skip: Int
    if lower.hasPrefix("https://") { skip = 8 } else if lower.hasPrefix("http://") { skip = 7 } else { return nil }
    let rest = url.unicodeScalars.dropFirst(skip)
    var authority = String.UnicodeScalarView()
    for u in rest {
        if u == "/" || u == "?" || u == "#" || u == "\\" { break }
        authority.append(u)
    }
    var hostPort = String(authority)
    if let at = hostPort.lastIndex(of: "@") { hostPort = String(hostPort[hostPort.index(after: at)...]) }
    var host = hostPort
    if hostPort.hasPrefix("[") {
        guard let close = hostPort.firstIndex(of: "]") else { return nil }
        let after = hostPort[hostPort.index(after: close)...]
        if !after.isEmpty && !(after.hasPrefix(":") && after.dropFirst().allSatisfy { $0.isASCII && $0.isNumber }) { return nil }
        host = String(hostPort[...close])
        let inner = host.dropFirst().dropLast()
        if inner.isEmpty || !inner.allSatisfy({ $0.isHexDigit || $0 == ":" || $0 == "." }) { return nil }
        return host.lowercased()
    }
    if let colon = hostPort.lastIndex(of: ":") {
        let port = hostPort[hostPort.index(after: colon)...]
        if !port.allSatisfy({ $0.isASCII && $0.isNumber }) { return nil }
        host = String(hostPort[..<colon])
    }
    host = host.lowercased()
    if host.isEmpty { return nil }
    var labels: [String] = []
    for label in host.split(separator: ".", omittingEmptySubsequences: false) {
        if label.isEmpty { return nil }
        if label.unicodeScalars.allSatisfy({ $0.isASCII }) {
            labels.append(String(label))
        } else {
            guard let encoded = punycode(String(label)) else { return nil }
            labels.append("xn--" + encoded)
        }
    }
    let joined = labels.joined(separator: ".")
    let allowed = Set("abcdefghijklmnopqrstuvwxyz0123456789-._")
    return joined.allSatisfy { allowed.contains($0) } ? joined : nil
}

/// Punycode nach RFC 3492 (nur Kodierung) für die Anzeige von Sonderzeichen-Domains. Keine Kryptografie.
func punycode(_ label: String) -> String? {
    let base = 36, tMin = 1, tMax = 26, skew = 38, damp = 700
    let input = label.precomposedStringWithCanonicalMapping.unicodeScalars.map { Int($0.value) }
    var output = input.filter { $0 < 0x80 }.map { Character(UnicodeScalar(UInt8($0))) }
    let basic = output.count
    var handled = basic
    if basic > 0 { output.append("-") }
    var n = 0x80, delta = 0, bias = 72
    func digit(_ d: Int) -> Character { Character(UnicodeScalar(UInt8(d < 26 ? d + 97 : d - 26 + 48))) }
    func adapt(_ d: Int, _ points: Int, _ first: Bool) -> Int {
        var d = first ? d / damp : d / 2
        d += d / points
        var k = 0
        while d > ((base - tMin) * tMax) / 2 {
            d /= base - tMin
            k += base
        }
        return k + (base - tMin + 1) * d / (d + skew)
    }
    while handled < input.count {
        guard let m = input.filter({ $0 >= n }).min() else { return nil }
        let (mul, o1) = (m - n).multipliedReportingOverflow(by: handled + 1)
        let (sum, o2) = delta.addingReportingOverflow(mul)
        if o1 || o2 { return nil }
        delta = sum
        n = m
        for c in input {
            if c < n { delta += 1 }
            if c == n {
                var q = delta
                var k = base
                while true {
                    let t = k <= bias ? tMin : (k >= bias + tMax ? tMax : k - bias)
                    if q < t { break }
                    output.append(digit(t + (q - t) % (base - t)))
                    q = (q - t) / (base - t)
                    k += base
                }
                output.append(digit(q))
                bias = adapt(delta, handled + 1, handled == basic)
                delta = 0
                handled += 1
            }
        }
        delta += 1
        n += 1
    }
    return String(output)
}

/// Adressen aus einem `mailto:`-Ziel (ohne Betreff und andere Zusätze). Ungültiges fällt weg.
public func mailtoAddresses(_ url: String) -> [String] {
    guard url.lowercased().hasPrefix("mailto:") else { return [] }
    let afterScheme = String(url.unicodeScalars.dropFirst(7))
    let raw = afterScheme.split(separator: "?", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? ""
    guard let decoded = raw.removingPercentEncoding else { return [] }
    return decoded.split(separator: ",").map { trimmed(String($0)) }.filter { isMailAddress($0) }
}

/// Findet anklickbare Stellen: http/https-Adressen, `www.`-Adressen (als https) und E-Mail-Adressen (als mailto).
/// Abschließende Satzzeichen und schließende Klammern ohne Gegenstück gehören nicht zum Link. Nichts außer http, https, mailto.
public func findLinks(_ text: String) -> [LinkSpan] {
    var out: [LinkSpan] = []
    let ns = text as NSString
    for m in linkPattern.all(in: text) {
        let shown = trimLinkEnd(ns.substring(with: m.range))
        if shown.isEmpty { continue }
        let url: String
        if m.range(at: 1).location != NSNotFound {
            guard let colon = shown.firstIndex(of: ":") else { continue }
            url = shown[..<colon].lowercased() + shown[colon...]
        } else if m.range(at: 2).location != NSNotFound {
            guard wwwOk.found(in: shown) else { continue }
            url = "https://" + shown
        } else if m.range(at: 3).location != NSNotFound {
            guard !mailtoAddresses(shown).isEmpty else { continue }
            url = "mailto:" + String(shown.unicodeScalars.dropFirst(7))
        } else {
            guard isMailAddress(shown) else { continue }
            url = "mailto:" + shown
        }
        if !isAllowedLink(url) { continue }
        out.append(LinkSpan(start: m.range.location, end: m.range.location + (shown as NSString).length, url: url))
    }
    return out
}

private func trimLinkEnd(_ raw: String) -> String {
    var s = raw
    func count(_ c: Character) -> Int { s.reduce(0) { $1 == c ? $0 + 1 : $0 } }
    while let last = s.last {
        let drop: Bool
        switch last {
        case ")": drop = count("(") < count(")")
        case "]": drop = count("[") < count("]")
        case "}": drop = count("{") < count("}")
        case "-": drop = s.contains("@") && !s.contains("://")
        default: drop = trailing.contains(last)
        }
        if !drop { break }
        s.removeLast()
    }
    return s
}

// --- Text neu umbrechen ------------------------------------------------------------------------------------------

private struct Line {
    let level: Int
    let content: String
    let flowed: Bool
    let rawLength: Int
}

private let quotePrefix = regex("^(?:>[ \\t]?)+")
private let bulletOnly: Set<String> = ["*", "-", "•", "·"]
private let bulletStart = regex("^[-*•·] +\\S")
private let listStart = regex("^(?:[-*•·–]\\s*\\S|[0-9]{1,3}[.)]\\s+\\S)")
private let footnoteEntry = regex("^\\[([0-9]{1,3})\\]\\s+(\\S+)$")
private let footnoteMark = regex("[ \\t]*\\[([0-9]{1,3})\\]")
private let dashes = regex("^-{2,}$")
private let minWrap = 50
private let maxWrap = 100
private let fullLineShare = 0.6
private let tokenLead = Set("(„“\"'«»".utf16)
private let tokenTail = Set(").,;:!?“”\"'«»".utf16)

/// Zerlegt den Textteil einer Mail in Absätze.
/// - Leerzeilen trennen Absätze. Mehrere Leerzeilen zählen wie eine.
/// - Harte Umbrüche im Absatz werden zusammengefügt: immer bei Zeilen mit Leerzeichen am Ende (format=flowed),
///   sonst nur, wenn die Mail erkennbar fest umbrochen ist und die Zeile „fast voll“ war.
/// - Kurze, bewusste Zeilen bleiben eigene Zeilen: Listen, Grußformel, Signatur (`-- `).
/// - `>` am Zeilenanfang wird entfernt und als `TextBlock.quoteLevel` geführt.
/// - Fußnoten `[1]` mit Block `Links:` am Ende: Der Verweis wird aufgelöst und der Block entfällt.
///   Ist der Block nicht eindeutig, bleibt der Text unverändert.
public func parseMailText(_ raw: String) -> [TextBlock] {
    let all = raw.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n").components(separatedBy: "\n")
    let (bodyLines, notes) = splitFootnotes(all)
    let lines = mergeLoneBullets(bodyLines.map(parseLine))
    let hardWrapped = !lines.contains { $0.rawLength > maxWrap && trimmed($0.content).contains(" ") }
    var widths: [Int: Int] = [:]
    if hardWrapped {
        for l in lines where trimmed(l.content).contains(" ") {
            widths[l.level] = max(widths[l.level] ?? 0, l.rawLength)
        }
        widths = widths.filter { $0.value >= minWrap }
    }

    var blocks: [TextBlock] = []
    var paragraph: [Line] = []
    func flush() {
        if paragraph.isEmpty { return }
        blocks.append(buildBlock(paragraph, widths[paragraph[0].level], notes))
        paragraph.removeAll()
    }
    for line in lines {
        if isBlank(line.content) {
            flush()
            continue
        }
        if let last = paragraph.last, last.level != line.level { flush() }
        paragraph.append(line)
    }
    flush()
    return blocks
}

private func parseLine(_ raw: String) -> Line {
    let ns = raw as NSString
    let prefixRange = quotePrefix.firstMatch(in: raw, range: NSRange(location: 0, length: ns.length))?.range
    let prefix = prefixRange.map { ns.substring(with: $0) } ?? ""
    let rest = ns.substring(from: prefixRange?.length ?? 0)
    let lead = rest.prefix(while: { $0 == " " || $0 == "\t" || $0 == "\u{00A0}" })
    // Tabs und geschützte Leerzeichen am Anfang sind Reste der HTML-Umwandlung: weg damit. Einfache Leerzeichen bleiben.
    let body = lead.contains(where: { $0 != " " }) ? String(rest.dropFirst(lead.count)) : rest
    let flowed = body.hasSuffix(" ") && trimmed(body) != "--"
    return Line(level: prefix.filter { $0 == ">" }.count, content: trimEnd(body), flowed: flowed, rawLength: trimEnd(raw).utf16.count)
}

/// Ein Aufzählungszeichen allein auf einer Zeile (Rest der HTML-Umwandlung) gehört zur nächsten Textzeile.
private func mergeLoneBullets(_ lines: [Line]) -> [Line] {
    var out: [Line] = []
    var i = 0
    while i < lines.count {
        let line = lines[i]
        if bulletOnly.contains(trimmed(line.content)) {
            var j = i + 1
            while j < lines.count && isBlank(lines[j].content) && lines[j].level == line.level { j += 1 }
            if j < lines.count {
                let next = lines[j]
                if next.level == line.level && !isBlank(next.content) && !bulletOnly.contains(trimmed(next.content)) {
                    out.append(Line(level: next.level, content: "• " + trimStart(next.content), flowed: next.flowed, rawLength: next.rawLength))
                    i = j + 1
                    continue
                }
            }
        }
        out.append(line)
        i += 1
    }
    return out
}

private func joins(_ a: Line, _ b: Line, _ width: Int?) -> Bool {
    if trimmed(a.content) == "--" { return false }
    if a.flowed { return !bulletStart.found(in: b.content) }
    guard let width else { return false }
    if b.content.hasPrefix(" ") || listStart.found(in: b.content) { return false }
    let firstWord = trimStart(b.content).prefix(while: { !$0.isWhitespace })
    return Double(a.rawLength) >= Double(width) * fullLineShare && a.rawLength + 1 + firstWord.utf16.count > width
}

private func buildBlock(_ lines: [Line], _ width: Int?, _ notes: [Int: String]) -> TextBlock {
    var sb = ""
    for (i, line) in lines.enumerated() {
        let content = bulletStart.found(in: line.content) ? "• " + trimStart(String(line.content.dropFirst())) : line.content
        if i == 0 {
            sb += content
        } else if joins(lines[i - 1], line, width) {
            sb += " " + trimStart(content)
        } else {
            sb += "\n" + content
        }
    }
    let (text, noteLinks) = resolveFootnotes(sb, notes)
    let found = findLinks(text).filter { f in !noteLinks.contains { n in f.start < n.end && n.start < f.end } }
    return TextBlock(quoteLevel: lines[0].level, text: text, links: (noteLinks + found).sorted { $0.start < $1.start })
}

/// Trennt einen Fußnotenblock am Ende ab: Zeile `Links:`, optional Striche, dann nur Zeilen `[n] Adresse`.
/// Liefert die übrigen Zeilen und die Zuordnung. Nicht eindeutig (fremde Zeile, unerlaubtes Ziel, doppelte Nummer,
/// Nummer ohne Verweis im Text): alles bleibt, die Zuordnung ist leer.
private func splitFootnotes(_ lines: [String]) -> ([String], [Int: String]) {
    var notes: [Int: String] = [:]
    guard var i = lines.lastIndex(where: { !isBlank($0) }) else { return (lines, [:]) }
    while i >= 0 {
        let t = trimmed(lines[i])
        let ns = t as NSString
        if let entry = footnoteEntry.firstMatch(in: t, range: NSRange(location: 0, length: ns.length)) {
            guard let n = Int(ns.substring(with: entry.range(at: 1))) else { return (lines, [:]) }
            let url = ns.substring(with: entry.range(at: 2))
            if notes[n] != nil || !isAllowedLink(url) { return (lines, [:]) }
            notes[n] = url
        } else if t.isEmpty || dashes.found(in: t) {
            // Leerzeile oder Striche: gehört zum Block.
        } else if t.lowercased() == "links:" {
            if notes.isEmpty { return (lines, [:]) }
            let body = Array(lines[..<i])
            var used = Set<Int>()
            for l in body {
                let lns = l as NSString
                for m in footnoteMark.all(in: l) {
                    if let n = Int(lns.substring(with: m.range(at: 1))) { used.insert(n) }
                }
            }
            return notes.keys.allSatisfy { used.contains($0) } ? (body, notes) : (lines, [:])
        } else {
            return (lines, [:])
        }
        i -= 1
    }
    return (lines, [:])
}

private func unitIsSpace(_ u: UInt16) -> Bool {
    guard let scalar = UnicodeScalar(u) else { return false }
    return scalar.properties.isWhitespace
}

/// Ersetzt `Wort [n]` durch `Wort` und macht das Wort zum Link auf das Ziel der Fußnote. Ohne Wort davor bleibt `[n]` als Link.
private func resolveFootnotes(_ text: String, _ notes: [Int: String]) -> (String, [LinkSpan]) {
    if notes.isEmpty { return (text, []) }
    let ns = text as NSString
    let units = Array(text.utf16)
    var out: [UInt16] = []
    var links: [LinkSpan] = []
    var pos = 0
    for m in footnoteMark.all(in: text) {
        guard let n = Int(ns.substring(with: m.range(at: 1))), let url = notes[n] else { continue }
        out.append(contentsOf: units[pos..<m.range.location])
        pos = m.range.location + m.range.length
        var end = out.count
        var start = end
        while start > 0 && !unitIsSpace(out[start - 1]) { start -= 1 }
        while start < end && tokenLead.contains(out[start]) { start += 1 }
        while end > start && tokenTail.contains(out[end - 1]) { end -= 1 }
        if end > start && start >= (links.last?.end ?? 0) {
            links.append(LinkSpan(start: start, end: end, url: url))
        } else {
            let mark = Array(units[m.range.location..<pos])
            let markStart = out.count + (mark.firstIndex(of: 0x5B) ?? 0)
            out.append(contentsOf: mark)
            links.append(LinkSpan(start: markStart, end: out.count, url: url))
        }
    }
    out.append(contentsOf: units[pos...])
    return (String(decoding: out, as: UTF16.self), links)
}

// --- Aufbau der Ansicht ------------------------------------------------------------------------------------------

/// Welcher Teil der Mail gezeigt wird.
public enum BodyView: Equatable, Sendable {
    case text, html, empty
}

/// Die HTML-Ansicht hat Vorrang (Vorgabe des Inhabers vom 31.12.2026): Die Mail erscheint so, wie der Absender sie
/// gestaltet hat. Der Textteil erscheint, wenn es kein HTML gibt oder der Nutzer die Text-Ansicht wählt (`preferText`).
public func chooseBodyView(text: String?, html: String?, preferText: Bool = false) -> BodyView {
    let hasText = !isBlank(text ?? "")
    let hasHtml = !isBlank(html ?? "")
    if hasHtml && !(preferText && hasText) { return .html }
    return hasText ? .text : .empty
}

/// Beide Teile vorhanden: die Oberfläche bietet den Umschalter zwischen „Text-Ansicht“ und „Original-Ansicht (HTML)“ an.
public func hasBothBodies(text: String?, html: String?) -> Bool {
    !isBlank(text ?? "") && !isBlank(html ?? "")
}

/// Abschnitt der Textansicht: eigener Text oder ein zusammenhängendes Zitat.
public enum BodySegment: Equatable, Sendable {
    case own([TextBlock])
    /// `collapsed`: langes Zitat (zitierte Vorgängermail), anfangs eingeklappt.
    case quote([TextBlock], collapsed: Bool)

    public var blocks: [TextBlock] {
        switch self {
        case .own(let b): return b
        case .quote(let b, _): return b
        }
    }
}

public let quoteCollapseChars = 600
public let quoteCollapseBlocks = 5

/// Fasst Absätze zu Abschnitten zusammen. Ein Zitat ist anfangs eingeklappt, wenn es lang ist
/// (`quoteCollapseBlocks` Absätze oder `quoteCollapseChars` Zeichen) und die Mail auch eigenen Text hat.
public func segmentBody(_ blocks: [TextBlock]) -> [BodySegment] {
    let hasOwn = blocks.contains { $0.quoteLevel == 0 }
    var out: [BodySegment] = []
    var i = 0
    while i < blocks.count {
        let quoted = blocks[i].quoteLevel > 0
        var j = i
        while j < blocks.count && (blocks[j].quoteLevel > 0) == quoted { j += 1 }
        let run = Array(blocks[i..<j])
        if quoted {
            let long = run.count >= quoteCollapseBlocks || run.reduce(0) { $0 + $1.text.utf16.count } >= quoteCollapseChars
            out.append(.quote(run, collapsed: hasOwn && long))
        } else {
            out.append(.own(run))
        }
        i = j
    }
    return out
}

private let headingMaxChars = 60

/// Kurze Zeile ganz in Großbuchstaben (Rest einer HTML-Überschrift): Die Oberfläche setzt sie als Zwischentitel ab.
public func isHeadingBlock(_ block: TextBlock) -> Bool {
    let t = block.text
    if t.utf16.count > headingMaxChars || t.contains("\n") || !block.links.isEmpty { return false }
    let letters = t.filter { $0.isLetter }
    return letters.count >= 3 && letters.allSatisfy { $0.isUppercase }
}

// --- HTML-Ansicht ------------------------------------------------------------------------------------------------

/// Die Richtlinie sperrt alles außer Inline-Stilen und eingebetteten Bildern (`data:`). Kein Skript, kein Netz, kein Formular.
public let safeHtmlCSP = "default-src 'none'; style-src 'unsafe-inline'; img-src data:; base-uri 'none'; form-action 'none'"

/// Rahmen für eine HTML-Mail in der gehärteten Ansicht: Richtlinie zuerst, dann ein lesbares Grund-Layout.
/// `dark` erzwingt helle Schrift auf durchsichtigem Grund, weil Mails ihre Farben oft fest vorgeben.
/// Der Rahmen schützt nicht allein: JavaScript und Netzzugriff schaltet die Ansicht selbst ab.
public func safeHtmlDocument(_ html: String, dark: Bool) -> String {
    let text = dark ? "#E6E1E5" : "#1C1B1F"
    let link = dark ? "#D0BCFF" : "#6750A4"
    let line = dark ? "#49454F" : "#CAC4D0"
    let base = "html,body{margin:0;padding:0;background:transparent;color:\(text)}" +
        "body{font-family:-apple-system,sans-serif;font-size:16px;line-height:1.5;overflow-wrap:anywhere;word-wrap:break-word}" +
        "img,table,video{max-width:100%!important;height:auto}pre{white-space:pre-wrap}" +
        "a{color:\(link)}blockquote{margin:8px 0 8px 4px;padding-left:12px;border-left:3px solid \(line)}"
    let force = !dark ? "" :
        "*{color:\(text)!important;background-color:transparent!important;background-image:none!important;border-color:\(line)!important}" +
        "a,a *{color:\(link)!important}"
    return "<!DOCTYPE html><html><head><meta charset=\"utf-8\">" +
        "<meta http-equiv=\"Content-Security-Policy\" content=\"\(safeHtmlCSP)\">" +
        "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
        "<style>\(base)\(force)</style></head><body>\(html)</body></html>"
}
