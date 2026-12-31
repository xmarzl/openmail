import Foundation
import Security
import OpenMailKern

/// Ablage der Anmeldung im iOS-Schlüsselbund. Ein Eintrag, als JSON.
/// - `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`: lesbar nach dem ersten Entsperren (nötig für die
///   Hintergrundabfrage), nie in iCloud, nie in einem Backup auf ein anderes Gerät.
/// - `kSecAttrSynchronizable` ist aus.
/// Kein eigenes Verschlüsseln: das macht der Schlüsselbund. Nichts davon landet in UserDefaults, Dateien oder Logs.
final class KeychainStore: SecretStore, @unchecked Sendable {
    private let service: String
    private let account = "sitzung"
    private let lock = NSLock()
    /// Ergebnis des letzten Schreibens (Systemcode). Nur für die Fehlersuche, enthält nichts Geheimes.
    private(set) var lastWriteStatus: OSStatus = errSecSuccess

    init(service: String = "de.openmail.ios.sitzung") {
        self.service = service
    }

    private var query: [String: Any] {
        [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: account,
            kSecAttrSynchronizable as String: false,
        ]
    }

    func load() -> StoredSession? {
        lock.lock(); defer { lock.unlock() }
        var q = query
        q[kSecReturnData as String] = true
        q[kSecMatchLimit as String] = kSecMatchLimitOne
        var item: CFTypeRef?
        guard SecItemCopyMatching(q as CFDictionary, &item) == errSecSuccess, let data = item as? Data else { return nil }
        return try? JSONDecoder().decode(StoredSession.self, from: data)
    }

    func save(_ session: StoredSession) {
        lock.lock(); defer { lock.unlock() }
        guard let data = try? JSONEncoder().encode(session) else { return }
        let update: [String: Any] = [
            kSecValueData as String: data,
            kSecAttrAccessible as String: kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        ]
        var status = SecItemUpdate(query as CFDictionary, update as CFDictionary)
        if status == errSecItemNotFound {
            var add = query
            add.merge(update) { _, new in new }
            status = SecItemAdd(add as CFDictionary, nil)
        }
        lastWriteStatus = status
    }

    func clear() {
        lock.lock(); defer { lock.unlock() }
        SecItemDelete(query as CFDictionary)
    }

    #if DEBUG
    /// Nur Debug-Build: prüft Speichern, Lesen und Löschen mit einem eigenen Eintrag und erfundenen Werten.
    /// Der Eintrag der echten Anmeldung wird nicht berührt.
    static func selfTest() -> String {
        let store = KeychainStore(service: "de.openmail.ios.selbsttest")
        store.clear()
        let probe = StoredSession(serverUrl: "https://mail.example.test/", issuerUrl: "https://mail.example.test/", clientId: "selbsttest",
                                  accessToken: "probe-a", refreshToken: "probe-r")
        store.save(probe)
        let read = store.load() == probe
        store.clear()
        let gone = store.load() == nil
        let status = store.lastWriteStatus
        return "Selbsttest Schlüsselbund: gespeichert und gelesen \(read ? "ja" : "NEIN"), gelöscht \(gone ? "ja" : "NEIN"). Systemcode beim Schreiben: \(status)."
    }
    #endif
}
