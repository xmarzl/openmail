import Foundation

/// Speicher der schon gemeldeten Mail-IDs je Konto. Nur IDs, nie Mailinhalt.
public protocol NotifiedStore {
    /// Nil = für dieses Konto wurde noch nie ein Zustand gemerkt (erster Lauf).
    func load(accountId: String) -> [String]?
    func save(accountId: String, ids: [String])
    func clear()
}

/// Entscheidet, welche ungelesenen Mails neu sind. Merkt je Konto die IDs, für die schon benachrichtigt wurde
/// (die letzten `maxIds`). Der erste Lauf je Konto merkt nur den Zustand und meldet nichts, damit nach der
/// Anmeldung nicht alle alten ungelesenen Mails aufpoppen.
public struct NewMailDetector {
    public static let maxIds = 200
    private let store: NotifiedStore

    public init(store: NotifiedStore) {
        self.store = store
    }

    /// Reine Auswahl: ungelesen und noch nicht gemeldet. Reihenfolge der Eingabe bleibt erhalten.
    public func newOnes(unread: [EmailSummary], alreadyNotified: Set<String>) -> [EmailSummary] {
        var seen = Set<String>()
        return unread.filter { !$0.seen && !alreadyNotified.contains($0.id) && seen.insert($0.id).inserted }
    }

    /// Neue Mails dieses Kontos. Erster Lauf (noch kein Zustand): merkt alle aktuell ungelesenen und liefert nichts.
    /// Sonst: liefert die neuen, merkt sie aber erst mit `markNotified`, wenn die Benachrichtigung angezeigt wurde.
    public func check(accountId: String, unread: [EmailSummary]) -> [EmailSummary] {
        guard let known = store.load(accountId: accountId) else {
            markNotified(accountId: accountId, ids: unread.filter { !$0.seen }.map { $0.id })
            return []
        }
        return newOnes(unread: unread, alreadyNotified: Set(known))
    }

    /// Hängt die IDs an und kürzt auf die letzten `maxIds`. Ein leerer Aufruf legt den Zustand des Kontos an.
    public func markNotified(accountId: String, ids: [String]) {
        var seen = Set<String>()
        let merged = ((store.load(accountId: accountId) ?? []) + ids).filter { seen.insert($0).inserted }
        store.save(accountId: accountId, ids: Array(merged.suffix(NewMailDetector.maxIds)))
    }

    /// Vergisst alles (Abmeldung). Beim nächsten Lauf gilt wieder „erster Lauf“.
    public func clear() {
        store.clear()
    }
}

/// Text der Systemmeldung. Nennt nur die Anzahl, nie Absender, Betreff oder Inhalt.
public func newMailNotificationText(count: Int) -> String {
    count == 1 ? "Neue Nachricht" : "\(count) neue Nachrichten"
}
