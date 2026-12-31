import Foundation

/// Gespeicherte Anmeldung eines Geräts. Kein Passwort.
public struct StoredSession: Codable, Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible, CustomReflectable {
    public var serverUrl: String
    /// Anmeldeserver (Issuer). Bei Stalwart gleich dem Mailserver.
    public var issuerUrl: String
    public var clientId: String
    public var accessToken: String?
    public var refreshToken: String?

    public init(serverUrl: String, issuerUrl: String, clientId: String, accessToken: String?, refreshToken: String?) {
        self.serverUrl = serverUrl
        self.issuerUrl = issuerUrl
        self.clientId = clientId
        self.accessToken = accessToken
        self.refreshToken = refreshToken
    }

    public var description: String { "StoredSession(***)" }
    public var debugDescription: String { "StoredSession(***)" }
    public var customMirror: Mirror { Mirror(self, children: []) }
}

/// Ablage der Anmeldung. Auf dem Gerät der Schlüsselbund, im Demo-Modus und in Tests der Arbeitsspeicher.
public protocol SecretStore: Sendable {
    func load() -> StoredSession?
    func save(_ session: StoredSession)
    func clear()
}

/// Ablage nur im Arbeitsspeicher (Tests, Demo-Modus).
public final class MemorySecretStore: SecretStore, @unchecked Sendable {
    private let lock = NSLock()
    private var session: StoredSession?
    public private(set) var clears = 0

    public init(_ session: StoredSession? = nil) {
        self.session = session
    }

    public func load() -> StoredSession? {
        lock.lock(); defer { lock.unlock() }
        return session
    }

    public func save(_ session: StoredSession) {
        lock.lock(); defer { lock.unlock() }
        self.session = session
    }

    public func clear() {
        lock.lock(); defer { lock.unlock() }
        session = nil
        clears += 1
    }
}

/// Liefert das Bearer-Token. Erneuert es bei Bedarf.
public protocol TokenSource: Sendable {
    /// `stale` = Token, das der Server gerade mit 401 abgelehnt hat (oder nil beim ersten Versuch).
    /// Wirft `SessionRevokedError`, wenn der Server auch das Refresh-Token ablehnt.
    func token(stale: String?) async throws -> String
}

/// Sperre für asynchrone Abschnitte: immer nur ein Aufrufer gleichzeitig, die anderen warten in Reihenfolge.
public actor AsyncLock {
    private var locked = false
    private var waiters: [CheckedContinuation<Void, Never>] = []

    public init() {}

    public func withLock<T: Sendable>(_ body: @Sendable () async throws -> T) async throws -> T {
        if locked {
            await withCheckedContinuation { waiters.append($0) }
        } else {
            locked = true
        }
        defer {
            if waiters.isEmpty { locked = false } else { waiters.removeFirst().resume() }
        }
        return try await body()
    }
}

/// Hält Access- und Refresh-Token. Erneuert unter einer Sperre: ein ersetztes Refresh-Token zweimal zu senden
/// löscht am Server die ganze Anmeldung. Bei Sperre werden die Tokens lokal gelöscht und `onRevoked` meldet es.
///
/// Die Sperre gilt für den ganzen Prozess: Oberfläche und Hintergrundabfrage haben je eine eigene Instanz,
/// lesen aber denselben Speicher. Mit einer Sperre je Instanz könnten beide dasselbe Refresh-Token gleichzeitig senden.
public final class SessionTokenSource: TokenSource, @unchecked Sendable {
    private static let refreshLock = AsyncLock()

    private let store: SecretStore
    private let oauth: OAuthClient
    /// Anmeldeserver (Issuer). Nie der Mailserver.
    private let issuer: URL
    private let stateLock = NSLock()
    private var endpoints: OAuthEndpoints?
    private let onRevoked: @Sendable () -> Void

    public init(store: SecretStore, oauth: OAuthClient, issuer: URL, onRevoked: @escaping @Sendable () -> Void = {}) {
        self.store = store
        self.oauth = oauth
        self.issuer = issuer
        self.onRevoked = onRevoked
    }

    public func token(stale: String?) async throws -> String {
        try await SessionTokenSource.refreshLock.withLock { [self] in
            guard let current = store.load() else { throw SessionRevokedError() }
            if let access = current.accessToken, access != stale { return access }
            guard let refresh = current.refreshToken else {
                revoke()
                throw SessionRevokedError()
            }
            do {
                let ep = try await cachedEndpoints()
                let fresh = try await oauth.refresh(ep, clientId: current.clientId, refreshToken: refresh)
                // Neues Refresh-Token (Rotation) sofort sichern. Fehlt es in der Antwort, bleibt das alte gültig.
                var next = current
                next.accessToken = fresh.access
                next.refreshToken = fresh.refresh ?? refresh
                store.save(next)
                return fresh.access
            } catch let e as SessionRevokedError {
                revoke()
                throw e
            }
        }
    }

    private func cachedEndpoints() async throws -> OAuthEndpoints {
        if let known = knownEndpoints() { return known }
        let ep = try await oauth.discover(issuer: issuer)
        remember(ep)
        return ep
    }

    private func knownEndpoints() -> OAuthEndpoints? {
        stateLock.lock(); defer { stateLock.unlock() }
        return endpoints
    }

    private func remember(_ ep: OAuthEndpoints) {
        stateLock.lock(); defer { stateLock.unlock() }
        endpoints = ep
    }

    private func revoke() {
        store.clear()
        onRevoked()
    }
}
