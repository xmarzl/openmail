import Foundation
import Security
import OpenMailKern

/// Ablage der Anmeldung im iOS-Schlüsselbund. Ein Eintrag, als JSON.
/// - `kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly`: lesbar nach dem ersten Entsperren (nötig für die
///   Hintergrundabfrage), nie in iCloud, nie in einem Backup auf ein anderes Gerät.
/// - `kSecAttrSynchronizable` ist aus.
/// Kein eigenes Verschlüsseln: das macht der Schlüsselbund. Nichts davon landet in UserDefaults, Dateien oder Logs.
final class KeychainStore: SecretStore, @unchecked Sendable {
    private let service = "de.openmail.ios.sitzung"
    private let account = "sitzung"
    private let lock = NSLock()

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
        let status = SecItemUpdate(query as CFDictionary, update as CFDictionary)
        if status == errSecItemNotFound {
            var add = query
            add.merge(update) { _, new in new }
            SecItemAdd(add as CFDictionary, nil)
        }
    }

    func clear() {
        lock.lock(); defer { lock.unlock() }
        SecItemDelete(query as CFDictionary)
    }
}
