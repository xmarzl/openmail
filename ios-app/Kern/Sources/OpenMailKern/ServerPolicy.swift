import Foundation

/// Regeln für Server-Adressen. Standard: nur HTTPS.
/// Klartext-HTTP nur, wenn `allowCleartext` gesetzt ist (nur Tests) und der Host Loopback ist.
/// Zugangsdaten in der Adresse sind nie erlaubt.
public struct ServerPolicy: Sendable {
    public let allowCleartext: Bool

    public init(allowCleartext: Bool) {
        self.allowCleartext = allowCleartext
    }

    /// Nutzereingabe zur Basisadresse. Ohne Schema gilt HTTPS (mit `allowCleartext` bei lokalen Hosts HTTP).
    public func normalize(_ input: String) throws -> URL {
        var text = input.trimmingCharacters(in: .whitespacesAndNewlines)
        while text.hasSuffix("/") { text.removeLast() }
        if text.isEmpty { throw InvalidServerError("Serveradresse fehlt") }
        let withScheme: String
        if text.contains("://") {
            withScheme = text
        } else {
            let hostPort = text.split(separator: "/", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? ""
            let host = hostPort.split(separator: ":", maxSplits: 1, omittingEmptySubsequences: false).first.map(String.init) ?? ""
            withScheme = (allowCleartext && ServerPolicy.isLocalHost(host) ? "http://" : "https://") + text
        }
        guard let url = parseHttpURL(withScheme) else { throw InvalidServerError("Serveradresse unlesbar") }
        return try check(url)
    }

    /// Prüft Schema und Zugangsdaten.
    @discardableResult
    public func check(_ url: URL) throws -> URL {
        let c = URLComponents(url: url, resolvingAgainstBaseURL: false)
        if !(c?.user ?? "").isEmpty || !(c?.password ?? "").isEmpty {
            throw InvalidServerError("Zugangsdaten in der Adresse sind nicht erlaubt")
        }
        switch url.scheme?.lowercased() {
        case "https":
            break
        case "http":
            if !(allowCleartext && ServerPolicy.isLocalHost(url.host ?? "")) { throw InvalidServerError("Nur HTTPS ist erlaubt") }
        default:
            throw InvalidServerError("Nur HTTPS ist erlaubt")
        }
        return url
    }

    /// Adresse aus einer Serverantwort (Discovery, JMAP-Sitzung). Muss die Regeln erfüllen.
    /// Nur mit `allowCleartext` gegen einen lokalen Server: lokale Hosts in der Antwort werden auf Host und Port der Basisadresse gelegt.
    public func adopt(_ raw: String, base: URL) throws -> URL {
        guard let url = parseHttpURL(raw) else { throw InvalidServerError("Adresse in der Serverantwort unlesbar") }
        try check(url)
        let local = allowCleartext && ServerPolicy.isLocalHost(base.host ?? "") && ServerPolicy.isLocalHost(url.host ?? "")
        if local && (url.host != base.host || effectivePort(url) != effectivePort(base) || url.scheme != base.scheme) {
            var c = URLComponents(url: url, resolvingAgainstBaseURL: false)
            c?.scheme = base.scheme
            c?.host = URLComponents(url: base, resolvingAgainstBaseURL: false)?.host
            c?.port = base.port
            if let moved = c?.url { return moved }
        }
        return url
    }

    /// Test gegen einen lokalen Server. Dort weichen gemeldete Adressen absichtlich ab.
    public func isLocalDev(_ url: URL) -> Bool {
        allowCleartext && ServerPolicy.isLocalHost(url.host ?? "")
    }

    public static func isLocalHost(_ host: String) -> Bool {
        host == "127.0.0.1" || host == "localhost" || host == "[::1]" || host == "::1"
    }
}

func effectivePort(_ url: URL) -> Int {
    url.port ?? (url.scheme?.lowercased() == "http" ? 80 : 443)
}

/// Liest eine http- oder https-Adresse. Schema und Host klein, leerer Pfad wird "/". Alles andere: nil.
func parseHttpURL(_ text: String) -> URL? {
    guard var c = URLComponents(string: text), let scheme = c.scheme?.lowercased(), scheme == "http" || scheme == "https",
          let host = c.host, !host.isEmpty else { return nil }
    c.scheme = scheme
    c.host = host.lowercased()
    if c.path.isEmpty { c.path = "/" }
    return c.url
}

extension URL {
    /// Dieselbe Adresse mit anderem Pfad, ohne Abfrage und Fragment.
    func replacingPath(_ path: String) -> URL {
        var c = URLComponents(url: self, resolvingAgainstBaseURL: false)
        c?.percentEncodedPath = path
        c?.query = nil
        c?.fragment = nil
        return c?.url ?? self
    }
}

/// Eingaben der Anmeldeseite, geprüft.
/// - `mailURL`: Mailserver, spricht nur JMAP.
/// - `issuerURL`: Anmeldeserver (OIDC). Leer heißt: Der Mailserver meldet selbst an (Stalwart).
/// - `clientId`: feste Client-ID. Leer heißt: dynamisch registrieren (Stalwart).
public struct LoginConfig: Equatable, Sendable {
    public let mailURL: URL
    public let issuerURL: URL
    public let clientId: String?

    public static func resolve(mail: String, issuer: String, clientId: String, policy: ServerPolicy) throws -> LoginConfig {
        let mailURL = try policy.normalize(mail)
        let blank = issuer.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        let issuerURL = blank ? mailURL : try policy.normalize(issuer)
        let id = clientId.trimmingCharacters(in: .whitespacesAndNewlines)
        return LoginConfig(mailURL: mailURL, issuerURL: issuerURL, clientId: id.isEmpty ? nil : id)
    }
}
