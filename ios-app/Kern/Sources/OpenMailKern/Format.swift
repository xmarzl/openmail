import Foundation

private let german = Locale(identifier: "de_DE")

func decimal(_ value: Double, digits: Int) -> String {
    String(format: "%.\(digits)f", value).replacingOccurrences(of: ".", with: ",")
}

/// Lesbare Größe, zum Beispiel "1,5 MB".
public func formatSize(_ bytes: Int) -> String {
    if bytes < 1024 { return "\(bytes) B" }
    let kb = Double(bytes) / 1024.0
    if kb < 1024 { return decimal(kb, digits: 0) + " KB" }
    return decimal(kb / 1024.0, digits: 1) + " MB"
}

/// ISO-8601-Zeit des Servers (mit oder ohne Sekundenbruchteile, mit Zeitzone). Unlesbares: nil.
public func parseISODate(_ iso: String) -> Date? {
    let plain = ISO8601DateFormatter()
    plain.formatOptions = [.withInternetDateTime]
    if let d = plain.date(from: iso) { return d }
    let fraction = ISO8601DateFormatter()
    fraction.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
    return fraction.date(from: iso)
}

func dateFormatter(_ pattern: String, _ zone: TimeZone) -> DateFormatter {
    let f = DateFormatter()
    f.locale = Locale(identifier: "en_US_POSIX")
    f.calendar = Calendar(identifier: .gregorian)
    f.timeZone = zone
    f.dateFormat = pattern
    return f
}

/// ISO-8601-Zeit des Servers in lokaler Kurzform ("14.12.2026, 11:30"). Unlesbares bleibt unverändert.
public func formatDate(_ iso: String, zone: TimeZone = .current) -> String {
    guard let d = parseISODate(iso) else { return iso }
    return dateFormatter("dd.MM.yyyy, HH:mm", zone).string(from: d)
}

/// Dateiname ohne Pfadteile und Steuerzeichen. Schützt vor Pfad-Tricks beim Speichern von Anhängen.
public func safeFileName(_ name: String) -> String {
    var last = name
    if let i = last.lastIndex(of: "/") { last = String(last[last.index(after: i)...]) }
    if let i = last.lastIndex(of: "\\") { last = String(last[last.index(after: i)...]) }
    let forbidden: Set<Character> = [":", "*", "?", "\"", "<", ">", "|"]
    var cleaned = String(String.UnicodeScalarView(last.unicodeScalars.filter { $0.value >= 32 && $0.value != 127 }))
    cleaned = String(cleaned.filter { !forbidden.contains($0) }).trimmingCharacters(in: .whitespacesAndNewlines)
    while cleaned.hasPrefix(".") { cleaned.removeFirst() }
    if cleaned.isEmpty { return "anhang" }
    return String(cleaned.prefix(100))
}

extension Array where Element == Address {
    public func display() -> String { map { $0.display() }.joined(separator: ", ") }
}

/// Entwurf für eine Antwort auf `original`. `me` ist die eigene Adresse (wird bei "Allen antworten" ausgelassen).
public func buildReply(_ original: EmailDetail, me: String, all: Bool, zone: TimeZone = .current) -> OutgoingMail {
    let primary = original.replyTo.isEmpty ? original.from : original.replyTo
    let others = !all ? [] : (original.to + original.cc).filter { a in
        a.email.lowercased() != me.lowercased() && !primary.contains { $0.email.lowercased() == a.email.lowercased() }
    }
    let subject = original.subject.lowercased().hasPrefix("re:") ? original.subject : "Re: \(original.subject)"
    let who = original.from.first?.full() ?? "Unbekannt"
    let quoted = (original.text ?? "").components(separatedBy: "\n").map { "> \($0)" }.joined(separator: "\n")
    return OutgoingMail(
        to: primary,
        cc: others,
        subject: subject,
        body: "\n\nAm \(formatDate(original.receivedAt, zone: zone)) schrieb \(who):\n\(quoted)\n",
        inReplyTo: original.messageId,
        references: original.references + (original.messageId.map { [$0] } ?? [])
    )
}

private let emailPattern = try! NSRegularExpression(pattern: "^[^@\\s<>,;]+@[^@\\s<>,;]+\\.[^@\\s<>,;]+$")
private let namedPattern = try! NSRegularExpression(pattern: "^(?:\"?([^\"<]*?)\"?\\s*)?<([^<>\\s]+)>$")

func isMailAddress(_ s: String) -> Bool {
    emailPattern.firstMatch(in: s, range: NSRange(location: 0, length: (s as NSString).length)) != nil
}

/// Zerlegt eine Eingabe wie "Anna <a@x.de>, b@y.de" in Adressen. Ungültige Einträge werden gemeldet.
public func parseAddresses(_ input: String) -> (ok: [Address], bad: [String]) {
    var ok: [Address] = []
    var bad: [String] = []
    let parts = input.split(whereSeparator: { $0 == "," || $0 == ";" || $0 == "\n" })
        .map { $0.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }
    for part in parts {
        let ns = part as NSString
        var email = part
        var name: String?
        if let m = namedPattern.firstMatch(in: part, range: NSRange(location: 0, length: ns.length)) {
            email = ns.substring(with: m.range(at: 2))
            if m.range(at: 1).location != NSNotFound {
                let n = ns.substring(with: m.range(at: 1)).trimmingCharacters(in: .whitespacesAndNewlines)
                name = n.isEmpty ? nil : n
            }
        }
        if isMailAddress(email) { ok.append(Address(name, email)) } else { bad.append(part) }
    }
    return (ok, bad)
}
