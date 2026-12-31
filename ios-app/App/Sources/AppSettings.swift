import Foundation
import OpenMailKern

/// Einstellungen ohne Geheimnisse (UserDefaults): Schalter und die zuletzt benutzten Anmeldefelder.
/// Tokens liegen nie hier, nur im Schlüsselbund.
final class AppSettings: @unchecked Sendable {
    private let defaults: UserDefaults

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    var notificationsEnabled: Bool {
        get { defaults.bool(forKey: "notifications") }
        set { defaults.set(newValue, forKey: "notifications") }
    }

    var hasStoredLogin: Bool { defaults.bool(forKey: "login.saved") }

    var loginFields: LoginFields {
        LoginFields(server: defaults.string(forKey: "login.server") ?? "",
                    issuer: defaults.string(forKey: "login.issuer") ?? "",
                    clientId: defaults.string(forKey: "login.clientId") ?? "")
    }

    /// Nach erfolgreicher Anmeldung gemerkt. Bleibt nach Abmelden und Sperre: nur Adressen und Client-ID, keine Tokens.
    func saveLogin(_ fields: LoginFields) {
        defaults.set(fields.server, forKey: "login.server")
        defaults.set(fields.issuer, forKey: "login.issuer")
        defaults.set(fields.clientId, forKey: "login.clientId")
        defaults.set(true, forKey: "login.saved")
    }
}

/// Schon gemeldete Mail-IDs je Konto. Nur IDs, nie Betreff oder Absender.
final class DefaultsNotifiedStore: NotifiedStore {
    private let defaults: UserDefaults
    private let prefix = "notified.ids."

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
    }

    func load(accountId: String) -> [String]? {
        defaults.stringArray(forKey: prefix + accountId)
    }

    func save(accountId: String, ids: [String]) {
        defaults.set(ids, forKey: prefix + accountId)
    }

    func clear() {
        for key in defaults.dictionaryRepresentation().keys where key.hasPrefix(prefix) {
            defaults.removeObject(forKey: key)
        }
    }
}

/// In-Memory-Fassung für den Demo-Modus.
final class MemoryNotifiedStore: NotifiedStore {
    private var data: [String: [String]] = [:]
    func load(accountId: String) -> [String]? { data[accountId] }
    func save(accountId: String, ids: [String]) { data[accountId] = ids }
    func clear() { data.removeAll() }
}
