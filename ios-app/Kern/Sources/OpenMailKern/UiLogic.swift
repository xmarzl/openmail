import Foundation

/*
 * Reine Logik der Oberfläche (ohne UIKit und SwiftUI), damit sie per Unit-Test geprüft werden kann.
 * Regeln und Texte wie in der Android-App (`UiLogic.kt`).
 */

// --- Ordner ------------------------------------------------------------------------------------------------------

/// Anzeigename eines Ordners: bekannte Rollen deutsch, sonst der Name vom Server.
public func roleName(_ box: Mailbox) -> String {
    switch box.role {
    case "inbox": return "Posteingang"
    case "drafts": return "Entwürfe"
    case "sent": return "Gesendet"
    case "trash": return "Papierkorb"
    case "junk": return "Spam"
    case "archive": return "Archiv"
    default: return box.name
    }
}

/// Reihenfolge im seitlichen Menü: Posteingang, Entwürfe, Gesendet, Archiv, Spam, Papierkorb, dann die übrigen.
public func roleOrder(_ role: String?) -> Int {
    switch role {
    case "inbox": return 0
    case "drafts": return 1
    case "sent": return 2
    case "archive": return 3
    case "junk": return 4
    case "trash": return 5
    default: return 6
    }
}

public func sortMailboxes(_ boxes: [Mailbox]) -> [Mailbox] {
    boxes.sorted { a, b in
        (roleOrder(a.role), a.sortOrder, a.name) < (roleOrder(b.role), b.sortOrder, b.name)
    }
}

// --- Konten ------------------------------------------------------------------------------------------------------

/// Eine Zeile der Kontoauswahl. `unread` nil = Zahl unbekannt (Server hat dieses Konto nicht beantwortet).
public struct AccountRow: Equatable, Identifiable, Sendable {
    public let account: JmapAccount
    public let unread: Int?
    public let active: Bool
    public var id: String { account.id }
}

/// Eigenes Konto zuerst, danach geteilte Postfächer alphabetisch. Das aktive Konto steht mit in der Liste.
public func accountRows(_ accounts: [JmapAccount], unread: [String: Int], activeId: String?) -> [AccountRow] {
    var seen = Set<String>()
    return accounts.filter { seen.insert($0.id).inserted }
        .sorted { a, b in
            (a.isPersonal ? 0 : 1, a.name.lowercased(), a.id) < (b.isPersonal ? 0 : 1, b.name.lowercased(), b.id)
        }
        .map { AccountRow(account: $0, unread: unread[$0.id], active: $0.id == activeId) }
}

/// Summe der ungelesenen Mails im Posteingang über alle Konten (für die Glocke).
public func totalUnread(_ unread: [String: Int]) -> Int {
    unread.values.reduce(0) { $0 + max($1, 0) }
}

/// Plakette der Glocke: höchstens „99+“.
public func badgeText(_ count: Int) -> String {
    count > 99 ? "99+" : String(count)
}

// --- Mehrfachauswahl ---------------------------------------------------------------------------------------------

/// Zustand der Mehrfachauswahl in der Nachrichtenliste. Unveränderlich, Reihenfolge der Auswahl bleibt erhalten.
public struct MailSelection: Equatable, Sendable {
    public let ordered: [String]
    public var ids: Set<String> { Set(ordered) }
    public var active: Bool { !ordered.isEmpty }
    public var count: Int { ordered.count }

    public init(_ ids: [String] = []) {
        var seen = Set<String>()
        ordered = ids.filter { seen.insert($0).inserted }
    }

    public func contains(_ id: String) -> Bool { ordered.contains(id) }

    /// Langes Drücken: beginnt die Auswahl mit dieser Zeile (oder fügt sie hinzu).
    public func start(_ id: String) -> MailSelection { MailSelection(ordered + [id]) }

    /// Tippen in der Auswahl: an- und abwählen. Fällt die letzte Zeile weg, endet die Auswahl.
    public func toggle(_ id: String) -> MailSelection {
        contains(id) ? MailSelection(ordered.filter { $0 != id }) : MailSelection(ordered + [id])
    }

    public func selectAll(_ all: [String]) -> MailSelection { MailSelection(all) }

    public func allSelected(_ all: [String]) -> Bool {
        let set = ids
        return !all.isEmpty && all.allSatisfy { set.contains($0) }
    }

    /// Entfernt Zeilen, die es nicht mehr gibt.
    public func prune(_ existing: [String]) -> MailSelection {
        let keep = Set(existing)
        return MailSelection(ordered.filter { keep.contains($0) })
    }

    public func clear() -> MailSelection { MailSelection() }
}

/// Was der Knopf „markieren“ in der Auswahl tut: sind alle schon gelesen, markiert er ungelesen, sonst gelesen.
public func markAsSeenTarget(_ selected: [EmailSummary]) -> Bool {
    selected.contains { !$0.seen }
}

/// Stellt gelöschte Zeilen an ihrer alten Stelle wieder her. `before` ist die Liste vor dem Löschen,
/// `current` die jetzige Liste (kann inzwischen länger sein, zum Beispiel durch Nachladen).
public func reinsertRows(before: [EmailSummary], current: [EmailSummary], removed: [EmailSummary]) -> [EmailSummary] {
    let present = Set(current.map { $0.id } + removed.map { $0.id })
    var byId: [String: EmailSummary] = [:]
    for m in before + current + removed { byId[m.id] = m }
    let ordered = before.map { $0.id }.filter { present.contains($0) }
    let orderedSet = Set(ordered)
    let rest = current.map { $0.id }.filter { !orderedSet.contains($0) }
    // Aktuelle Werte (zum Beispiel „gelesen“) haben Vorrang vor dem Stand von vorher.
    var now: [String: EmailSummary] = [:]
    for m in current { now[m.id] = m }
    return (ordered + rest).compactMap { now[$0] ?? byId[$0] }
}

// --- Absenderkreis -----------------------------------------------------------------------------------------------

/// Anfangsbuchstabe des Absenders (Großbuchstabe), „?“ wenn der Name keinen Buchstaben oder keine Ziffer enthält.
public func initialOf(_ name: String) -> String {
    for c in name where c.isLetter || c.isNumber {
        return String(c).uppercased()
    }
    return "?"
}

/// Anzahl der Kreisfarben. Die Oberfläche ordnet jedem Index eine Farbe zu.
public let avatarColors = 8

/// Stabiler Farbindex 0 bis `avatarColors` minus 1 aus dem Namen (Groß-/Kleinschreibung egal).
/// Gleiche Rechnung wie `String.hashCode` in Kotlin, damit ein Absender in allen Apps dieselbe Farbe hat.
public func avatarColorIndex(_ name: String) -> Int {
    var h: Int32 = 0
    for unit in name.trimmingCharacters(in: .whitespacesAndNewlines).lowercased().utf16 {
        h = h &* 31 &+ Int32(truncatingIfNeeded: Int(unit))
    }
    let m = Int(h) % avatarColors
    return m < 0 ? m + avatarColors : m
}

// --- Empfängerzeile ----------------------------------------------------------------------------------------------

/// Kurzfassung der Empfänger für die Leseansicht: „an mich“, „an mich, Ben“, „an Anna, Ben und 3 weitere“.
/// `me` ist die eigene Adresse. Ohne Empfänger: leer.
public func recipientSummary(to: [Address], cc: [Address], me: String, shown: Int = 2) -> String {
    var seen = Set<String>()
    let all = (to + cc).filter { seen.insert($0.email.lowercased()).inserted }
    if all.isEmpty { return "" }
    let raw = all.map { $0.email.lowercased() == me.lowercased() ? "mich" : $0.display() }
    let names = raw.filter { $0 == "mich" } + raw.filter { $0 != "mich" }
    let rest = names.count - shown
    let tail = rest <= 0 ? "" : rest == 1 ? " und 1 weiteren" : " und \(rest) weitere"
    return "an " + names.prefix(shown).joined(separator: ", ") + tail
}

// --- Datum -------------------------------------------------------------------------------------------------------

/// Kürzel für die Liste: heute die Uhrzeit, dieses Jahr „14.12.“, früher „14.12.25“. Unlesbares bleibt unverändert.
public func formatListDate(_ iso: String, now: Date = Date(), zone: TimeZone = .current) -> String {
    guard let t = parseISODate(iso) else { return iso }
    var cal = Calendar(identifier: .gregorian)
    cal.timeZone = zone
    let a = cal.dateComponents([.year, .month, .day], from: t)
    let b = cal.dateComponents([.year, .month, .day], from: now)
    if a == b { return dateFormatter("HH:mm", zone).string(from: t) }
    if a.year == b.year { return dateFormatter("dd.MM.", zone).string(from: t) }
    return dateFormatter("dd.MM.yy", zone).string(from: t)
}

// --- Speicheranzeige ---------------------------------------------------------------------------------------------

/// Text und Balken der Speicheranzeige. `fraction` nil = kein Balken (keine Grenze bekannt).
/// `critical` ab 90 Prozent: die Oberfläche färbt den Balken dann um.
public struct QuotaText: Equatable, Sendable {
    public let text: String
    public let fraction: Double?
    public let percent: Int?
    public let critical: Bool
}

public let quotaCriticalPercent = 90

/// Bytes als „1,2 GB“, „10 GB“, „350 MB“. Eine Nachkommastelle, „,0“ entfällt.
public func formatQuotaBytes(_ bytes: Int) -> String {
    let units = ["B", "KB", "MB", "GB", "TB"]
    var value = Double(max(bytes, 0))
    var unit = 0
    while value >= 1024 && unit < units.count - 1 {
        value /= 1024
        unit += 1
    }
    if unit == 0 { return "\(Int(value)) B" }
    let rounded = decimal(value, digits: 1)
    return (rounded.hasSuffix(",0") ? String(rounded.dropLast(2)) : rounded) + " " + units[unit]
}

public func formatQuota(_ info: QuotaInfo?) -> QuotaText {
    guard let info else { return QuotaText(text: "Für dieses Postfach ist kein Limit eingestellt. Der Platz endet erst, wenn die Festplatte des Servers voll ist.", fraction: nil, percent: nil, critical: false) }
    guard let limit = info.limitBytes, limit > 0 else {
        return QuotaText(text: "\(formatQuotaBytes(info.usedBytes)) belegt", fraction: nil, percent: nil, critical: false)
    }
    let used = Double(max(info.usedBytes, 0))
    let percent = Int((used * 100.0 / Double(limit)).rounded())
    return QuotaText(
        text: "\(formatQuotaBytes(info.usedBytes)) belegt von \(formatQuotaBytes(limit))",
        fraction: min(max(Double(info.usedBytes) / Double(limit), 0), 1),
        percent: percent,
        critical: percent >= quotaCriticalPercent
    )
}

// --- Host-Anzeige ------------------------------------------------------------------------------------------------

/// Nur der Host (mit Port, falls nicht Standard) für die Info-Zeile. Nie Pfad, nie Zugangsdaten.
public func hostOf(_ url: URL?) -> String {
    guard let url, let host = url.host else { return "" }
    guard let port = url.port, port != (url.scheme?.lowercased() == "http" ? 80 : 443) else { return host }
    return "\(host):\(port)"
}

// --- Anmeldefelder -----------------------------------------------------------------------------------------------

public struct LoginFields: Equatable, Sendable {
    public var server: String
    public var issuer: String
    public var clientId: String

    public init(server: String = "", issuer: String = "", clientId: String = "") {
        self.server = server
        self.issuer = issuer
        self.clientId = clientId
    }
}

/// Anfangswerte der Anmeldefelder (Mailserver, Anmeldeserver, Client-ID).
/// Ein gespeicherter Wert gewinnt, wenn er nicht leer ist, sonst gilt die Vorgabe aus dem Build, je Feld einzeln.
/// Ist `hasStoredLogin` gesetzt, gilt der gespeicherte Wert auch leer (z. B. Anmeldeserver bewusst leer).
public func initialLoginFields(stored: LoginFields, defaults: LoginFields, hasStoredLogin: Bool = false) -> LoginFields {
    func pick(_ s: String, _ d: String) -> String { hasStoredLogin || !s.isEmpty ? s : d }
    return LoginFields(server: pick(stored.server, defaults.server), issuer: pick(stored.issuer, defaults.issuer), clientId: pick(stored.clientId, defaults.clientId))
}
