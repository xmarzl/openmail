import Foundation

public struct OAuthEndpoints: Equatable, Sendable {
    /// Fehlt bei Anbietern ohne dynamische Registrierung (zum Beispiel Authelia).
    public let registration: URL?
    public let device: URL
    public let token: URL
    /// `scopes_supported` der Discovery, falls angegeben.
    public let scopes: [String]?

    public init(registration: URL?, device: URL, token: URL, scopes: [String]?) {
        self.registration = registration
        self.device = device
        self.token = token
        self.scopes = scopes
    }
}

/// Alles, was für den Start der Geräte-Anmeldung nötig ist.
public struct OAuthSetup: Equatable, Sendable {
    public let endpoints: OAuthEndpoints
    public let clientId: String
    public let scope: String
}

public struct DeviceCode: Equatable, Sendable, CustomStringConvertible {
    public let deviceCode: String
    public let userCode: String
    public let verificationUri: String
    public let verificationUriComplete: String?
    public let intervalSeconds: Int
    public let expiresInSeconds: Int

    public init(deviceCode: String, userCode: String, verificationUri: String, verificationUriComplete: String?, intervalSeconds: Int, expiresInSeconds: Int) {
        self.deviceCode = deviceCode
        self.userCode = userCode
        self.verificationUri = verificationUri
        self.verificationUriComplete = verificationUriComplete
        self.intervalSeconds = intervalSeconds
        self.expiresInSeconds = expiresInSeconds
    }

    // Der Geräte-Code ist geheim und darf nie in Logs oder Meldungen landen.
    public var description: String { "DeviceCode(userCode=\(userCode))" }
}

public struct Tokens: Equatable, Sendable, CustomStringConvertible, CustomDebugStringConvertible, CustomReflectable {
    public let access: String
    public let refresh: String?

    public init(access: String, refresh: String?) {
        self.access = access
        self.refresh = refresh
    }

    public var description: String { "Tokens(***)" }
    public var debugDescription: String { "Tokens(***)" }
    public var customMirror: Mirror { Mirror(self, children: []) }
}

/// OAuth 2.0 für ein Gerät gegen Stalwart: Discovery (RFC 8414), dynamische Client-Registrierung (RFC 7591),
/// Device Flow (RFC 8628), Refresh mit Rotation. Der Client ist öffentlich (kein Client-Geheimnis).
public struct OAuthClient: Sendable {
    public typealias Pause = @Sendable (_ milliseconds: Int) async throws -> Void

    private let http: HTTPTransport
    private let policy: ServerPolicy
    private let pause: Pause

    public init(http: HTTPTransport, policy: ServerPolicy, pause: @escaping Pause = { try await Task.sleep(nanoseconds: UInt64($0) * 1_000_000) }) {
        self.http = http
        self.policy = policy
        self.pause = pause
    }

    public static let mailScope = "urn:ietf:params:oauth:scope:mail"
    public static let oidcScopes = ["openid", "profile", "email", "offline_access"]
    public static let deviceGrant = "urn:ietf:params:oauth:grant-type:device_code"
    private static let discoveryPaths = ["/.well-known/oauth-authorization-server", "/.well-known/openid-configuration"]

    /// Discovery beim Anmeldeserver (Issuer), nie beim Mailserver. Erst RFC 8414, sonst OpenID Connect.
    /// Der gemeldete `issuer` muss zur eingegebenen Adresse passen (Schutz vor vertauschten Anbietern).
    public func discover(issuer: URL) async throws -> OAuthEndpoints {
        var lastCode = 0
        for path in OAuthClient.discoveryPaths {
            let r = try await http.send(HTTPRequest(url: issuer.replacingPath(path)))
            if r.status != 200 {
                lastCode = r.status
                continue
            }
            let j = try parse(r)
            if !OAuthClient.issuerMatches(reported: j.str("issuer"), expected: issuer.absoluteString) && !policy.isLocalDev(issuer) {
                throw ServerError("Der Anmeldeserver meldet eine andere Adresse als eingegeben")
            }
            func field(_ name: String) throws -> URL {
                guard let raw = j.str(name) else { throw ServerError("OAuth-Discovery: \(name) fehlt") }
                return try policy.adopt(raw, base: issuer)
            }
            let scopes = (j["scopes_supported"] as? [Any])?.compactMap { $0 as? String }
            return OAuthEndpoints(
                registration: try j.str("registration_endpoint").map { try policy.adopt($0, base: issuer) },
                device: try field("device_authorization_endpoint"),
                token: try field("token_endpoint"),
                scopes: scopes
            )
        }
        throw ServerError("OAuth-Discovery fehlgeschlagen (HTTP \(lastCode))")
    }

    /// Bereitet die Anmeldung vor. Mit `fixedClientId` (zum Beispiel bei Authelia) gibt es keine Registrierung.
    /// Ohne feste Client-ID wird dynamisch registriert (Stalwart). Fehlt beides, ist die Anmeldung unmöglich.
    public func prepare(issuer: URL, fixedClientId: String?, clientName: String) async throws -> OAuthSetup {
        let ep = try await discover(issuer: issuer)
        let fixed = fixedClientId?.trimmingCharacters(in: .whitespacesAndNewlines)
        let clientId: String
        if let fixed, !fixed.isEmpty {
            clientId = fixed
        } else if ep.registration != nil {
            clientId = try await register(ep, clientName: clientName)
        } else {
            throw ServerError("Der Anmeldeserver bietet keine Registrierung. Bitte eine Client-ID eintragen.")
        }
        return OAuthSetup(endpoints: ep, clientId: clientId, scope: OAuthClient.chooseScope(ep.scopes))
    }

    /// Registriert die App als öffentlichen Client. Gibt die Client-ID zurück.
    public func register(_ ep: OAuthEndpoints, clientName: String) async throws -> String {
        guard let target = ep.registration else { throw ServerError("Keine Registrierung möglich") }
        let body: [String: Any] = [
            "client_name": clientName,
            "redirect_uris": ["http://127.0.0.1/callback"],
            "token_endpoint_auth_method": "none",
            "grant_types": ["authorization_code", "refresh_token", OAuthClient.deviceGrant],
            "response_types": ["code"],
            "scope": OAuthClient.mailScope,
        ]
        let r = try await http.send(try HTTPRequest.json(target, body))
        if r.status != 200 && r.status != 201 { throw ServerError("Registrierung abgelehnt (HTTP \(r.status))") }
        guard let id = try parse(r).str("client_id") else { throw ServerError("Registrierung: client_id fehlt") }
        return id
    }

    public func startDevice(_ ep: OAuthEndpoints, clientId: String, scope: String) async throws -> DeviceCode {
        let r = try await http.send(HTTPRequest.form(ep.device, [("client_id", clientId), ("scope", scope)]))
        let j = parseJSONObject(r.body) ?? [:]
        if r.status != 200 { throw ServerError("Geräte-Anmeldung abgelehnt (HTTP \(r.status) \(j.str("error") ?? ""))") }
        func need(_ n: String) throws -> String {
            guard let v = j.str(n) else { throw ServerError("Geräte-Anmeldung: \(n) fehlt") }
            return v
        }
        return DeviceCode(
            deviceCode: try need("device_code"),
            userCode: try need("user_code"),
            verificationUri: try need("verification_uri"),
            verificationUriComplete: j.str("verification_uri_complete"),
            intervalSeconds: max(j.int("interval") ?? 5, 1),
            expiresInSeconds: j.int("expires_in") ?? 600
        )
    }

    /// Fragt im vorgegebenen Abstand ab, bis der Nutzer bestätigt, ablehnt oder der Code abläuft.
    public func awaitDevice(_ ep: OAuthEndpoints, clientId: String, code: DeviceCode) async throws -> Tokens {
        var interval = code.intervalSeconds
        var waited = 0
        while waited < code.expiresInSeconds {
            try await pause(interval * 1000)
            try Task.checkCancellation()
            waited += interval
            let r = try await http.send(HTTPRequest.form(ep.token, [
                ("grant_type", OAuthClient.deviceGrant),
                ("device_code", code.deviceCode),
                ("client_id", clientId),
            ]))
            if r.status == 200 { return try tokens(try parse(r)) }
            if r.status == 429 { // Server bremst: wie slow_down behandeln
                interval += 5
                continue
            }
            let err = (parseJSONObject(r.body) ?? [:]).str("error") ?? ""
            switch err {
            case "authorization_pending": break
            case "slow_down": interval += 5
            case "access_denied": throw LoginFailedError("Anmeldung abgelehnt")
            case "expired_token": throw LoginFailedError("Anmeldecode abgelaufen. Bitte erneut anmelden")
            default: throw ServerError("Token-Abfrage fehlgeschlagen (HTTP \(r.status) \(err))")
            }
        }
        throw LoginFailedError("Anmeldecode abgelaufen. Bitte erneut anmelden")
    }

    /// Neues Access-Token. HTTP 400 oder 401 heißt: Anmeldung ungültig (widerrufen, gesperrt, abgelaufen).
    public func refresh(_ ep: OAuthEndpoints, clientId: String, refreshToken: String) async throws -> Tokens {
        let r = try await http.send(HTTPRequest.form(ep.token, [
            ("grant_type", "refresh_token"),
            ("refresh_token", refreshToken),
            ("client_id", clientId),
        ]))
        switch r.status {
        case 200: return try tokens(try parse(r))
        case 400, 401: throw SessionRevokedError()
        default: throw ServerError("Token-Erneuerung fehlgeschlagen (HTTP \(r.status))")
        }
    }

    private func tokens(_ j: JSONObject) throws -> Tokens {
        guard let access = j.str("access_token") else { throw ServerError("access_token fehlt") }
        return Tokens(access: access, refresh: j.str("refresh_token"))
    }

    private func parse(_ r: HTTPResponse) throws -> JSONObject {
        guard let j = parseJSONObject(r.body) else { throw ServerError("Serverantwort ist kein JSON (HTTP \(r.status))") }
        return j
    }

    /// Der gemeldete `issuer` muss zur eingegebenen Adresse passen. Fehlt er, wird nichts geprüft.
    public static func issuerMatches(reported: String?, expected: String) -> Bool {
        guard let reported else { return true }
        return trimSlashes(reported) == trimSlashes(expected)
    }

    /// Nur wenn der Anbieter den Mail-Scope nennt (Stalwart), wird er angefragt.
    /// Sonst gelten die OpenID-Scopes, soweit der Anbieter sie kennt (Authelia). `offline_access` liefert das Refresh-Token.
    public static func chooseScope(_ supported: [String]?) -> String {
        if let supported, supported.contains(mailScope) { return mailScope }
        guard let supported else { return oidcScopes.joined(separator: " ") }
        let usable = oidcScopes.filter { supported.contains($0) }
        return (usable.isEmpty ? oidcScopes : usable).joined(separator: " ")
    }

    private static func trimSlashes(_ s: String) -> String {
        var t = s
        while t.hasSuffix("/") { t.removeLast() }
        return t
    }
}
