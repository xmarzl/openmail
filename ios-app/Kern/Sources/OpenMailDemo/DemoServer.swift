import Foundation
import OpenMailKern

/// Eine Mail des Schein-Servers. Nur Testdaten.
public struct DemoMail {
    public var id: String
    public var subject: String
    public var fromName: String?
    public var fromEmail: String
    public var to: [String]
    public var cc: [String] = []
    public var receivedAt: String
    public var text: String?
    public var html: String?
    public var seen = false
    public var boxes: Set<String> = ["inbox"]
    public var attachment: (name: String, data: Data)?

    public init(id: String, subject: String, fromName: String?, fromEmail: String, to: [String], cc: [String] = [], receivedAt: String,
                text: String? = nil, html: String? = nil, seen: Bool = false, boxes: Set<String> = ["inbox"], attachment: (name: String, data: Data)? = nil) {
        self.id = id
        self.subject = subject
        self.fromName = fromName
        self.fromEmail = fromEmail
        self.to = to
        self.cc = cc
        self.receivedAt = receivedAt
        self.text = text
        self.html = html
        self.seen = seen
        self.boxes = boxes
        self.attachment = attachment
    }
}

/// Schein-Server im Arbeitsspeicher: OAuth-Geräteanmeldung und JMAP so, wie der Kern sie gegen Stalwart nutzt.
/// Kein Netz, nur Testdaten (`example.test`). Hält den Zustand, damit Abläufe (lesen, löschen, senden) echt wirken.
/// Gegenstück zu `FakeMailServer.kt` der Desktop-App. Dient dem Demo-Modus, den Bildschirmfotos und den Tests.
public final class DemoServer: HTTPTransport, @unchecked Sendable {
    public static let base = URL(string: "https://mail.example.test/")!
    public let user = "alice@example.test"
    public let shared = "team@example.test"

    private let lock = NSLock()
    private var mails: [String: [DemoMail]] = ["a1": [], "a2": []]
    private let boxNames = [("inbox", "Inbox"), ("drafts", "Drafts"), ("sent", "Sent Items"), ("archive", "Archive"), ("junk", "Junk Mail"), ("trash", "Deleted Items")]
    /// So viele Abfragen des Geräte-Codes werden mit „noch nicht bestätigt“ beantwortet. -1: nie bestätigen.
    public var pendingPolls = 0
    public var revoked = false
    public var quota: (used: Int, limit: Int)?
    public private(set) var registeredNames: [String] = []
    public private(set) var sent: [[String: Any]] = []
    public private(set) var paths: [String] = []
    private var tokenNo = 0
    private var validAccess = Set<String>()
    private var nextId = 1000

    public init() {}

    /// Macht alle ausgegebenen Access-Tokens ungültig (wie ein abgelaufenes Token). Refresh geht weiter.
    public func expireAccessTokens() {
        lock.lock(); defer { lock.unlock() }
        validAccess.removeAll()
    }

    public func deliver(_ mail: DemoMail, account: String = "a1") {
        lock.lock(); defer { lock.unlock() }
        mails[account, default: []].append(mail)
    }

    public func mailsOf(_ account: String) -> [DemoMail] {
        lock.lock(); defer { lock.unlock() }
        return mails[account] ?? []
    }

    /// Eine gültige Anmeldung ohne den Weg über den Geräte-Code (für Bildschirmfotos und Tests).
    public func issueSession() -> StoredSession {
        lock.lock(); defer { lock.unlock() }
        tokenNo += 1
        validAccess.insert("access-\(tokenNo)")
        let base = DemoServer.base.absoluteString
        return StoredSession(serverUrl: base, issuerUrl: base, clientId: "client-demo", accessToken: "access-\(tokenNo)", refreshToken: "refresh-\(tokenNo)")
    }

    public func send(_ request: HTTPRequest) async throws -> HTTPResponse {
        handle(request)
    }

    private func handle(_ request: HTTPRequest) -> HTTPResponse {
        lock.lock(); defer { lock.unlock() }
        let path = request.url.path
        paths.append(path)
        let base = DemoServer.base.absoluteString
        switch path {
        case "/.well-known/oauth-authorization-server":
            return json([
                "issuer": String(base.dropLast()),
                "registration_endpoint": base + "auth/register",
                "device_authorization_endpoint": base + "auth/device",
                "token_endpoint": base + "auth/token",
                "scopes_supported": ["urn:ietf:params:oauth:scope:mail"],
            ])
        case "/auth/register":
            let body = (try? JSONSerialization.jsonObject(with: request.body ?? Data())) as? [String: Any]
            registeredNames.append(body?["client_name"] as? String ?? "")
            return json(["client_id": "client-\(registeredNames.count)"], 201)
        case "/auth/device":
            return json([
                "device_code": "geheimer-geraetecode",
                "user_code": "WDJB-MJHT",
                "verification_uri": base + "geraet",
                "verification_uri_complete": base + "geraet?code=WDJB-MJHT",
                "interval": 1,
                "expires_in": 10_000_000,
            ])
        case "/auth/token":
            return token(request.bodyText)
        case "/.well-known/jmap":
            return authed(request) { json(session()) }
        case "/jmap", "/jmap/":
            return authed(request) {
                let body = (try? JSONSerialization.jsonObject(with: request.body ?? Data())) as? [String: Any] ?? [:]
                return json(api(body))
            }
        default:
            if path.hasPrefix("/download/") {
                return authed(request) {
                    let parts = path.split(separator: "/").map(String.init)
                    let blob = parts.count > 2 ? parts[2] : ""
                    let data = mails.values.joined().first { $0.attachment != nil && "blob-\($0.id)" == blob }?.attachment?.data
                    return data.map { HTTPResponse(status: 200, body: $0) } ?? HTTPResponse(status: 404)
                }
            }
            return HTTPResponse(status: 404)
        }
    }

    private func json(_ object: [String: Any], _ status: Int = 200) -> HTTPResponse {
        HTTPResponse(status: status, body: (try? JSONSerialization.data(withJSONObject: object)) ?? Data())
    }

    private func authed(_ request: HTTPRequest, _ handle: () -> HTTPResponse) -> HTTPResponse {
        let header = request.headers["Authorization"] ?? ""
        let token = header.hasPrefix("Bearer ") ? String(header.dropFirst(7)) : ""
        return revoked || !validAccess.contains(token) ? HTTPResponse(status: 401) : handle()
    }

    private func token(_ form: String) -> HTTPResponse {
        if revoked { return json(["error": "invalid_grant"], 400) }
        if form.contains("device_code") {
            if pendingPolls != 0 {
                if pendingPolls > 0 { pendingPolls -= 1 }
                return json(["error": "authorization_pending"], 400)
            }
        } else if !form.contains("refresh_token=refresh-") {
            return json(["error": "invalid_grant"], 400)
        }
        tokenNo += 1
        validAccess.insert("access-\(tokenNo)")
        return json(["access_token": "access-\(tokenNo)", "refresh_token": "refresh-\(tokenNo)"])
    }

    private func session() -> [String: Any] {
        let base = DemoServer.base.absoluteString
        let mailCap: [String: Any] = ["urn:ietf:params:jmap:mail": [String: Any]()]
        return [
            "username": user,
            "apiUrl": base + "jmap/",
            "downloadUrl": base + "download/{accountId}/{blobId}/{name}?accept={type}",
            "uploadUrl": base + "upload/{accountId}/",
            "capabilities": [
                "urn:ietf:params:jmap:core": ["maxCallsInRequest": 16, "maxObjectsInSet": 500],
                "urn:ietf:params:jmap:mail": [String: Any](),
                "urn:ietf:params:jmap:submission": [String: Any](),
                "urn:ietf:params:jmap:quota": [String: Any](),
            ] as [String: Any],
            "primaryAccounts": ["urn:ietf:params:jmap:mail": "a1"],
            "accounts": [
                "a1": ["name": user, "isPersonal": true, "accountCapabilities": mailCap] as [String: Any],
                "a2": ["name": shared, "isPersonal": false, "accountCapabilities": mailCap] as [String: Any],
            ],
        ]
    }

    private func api(_ body: [String: Any]) -> [String: Any] {
        var results: [String: [String: Any]] = [:]
        var created: [String: String] = [:]
        var responses: [[Any]] = []
        for call in body["methodCalls"] as? [[Any]] ?? [] {
            guard call.count >= 3, let name = call[0] as? String, let args = call[1] as? [String: Any], let id = call[2] as? String else { continue }
            let result = method(name, args, results, &created)
            results[id] = result
            responses.append([result["type"] as? String == "unknownMethod" ? "error" : name, result, id])
        }
        return ["methodResponses": responses]
    }

    private func method(_ name: String, _ args: [String: Any], _ results: [String: [String: Any]], _ created: inout [String: String]) -> [String: Any] {
        let account = args["accountId"] as? String ?? ""
        var list = mails[account] ?? []
        defer { if mails[account] != nil { mails[account] = list } }
        switch name {
        case "Mailbox/get":
            var boxes: [[String: Any]] = boxNames.enumerated().map { i, b in
                ["id": b.0, "name": b.1, "role": b.0, "sortOrder": i,
                 "totalEmails": list.filter { $0.boxes.contains(b.0) }.count,
                 "unreadEmails": list.filter { $0.boxes.contains(b.0) && !$0.seen }.count]
            }
            if account == "a1" { boxes.append(["id": "kunden", "name": "Kunden", "sortOrder": 9, "totalEmails": 0, "unreadEmails": 0]) }
            return ["list": boxes]
        case "Email/query":
            let filter = args["filter"] as? [String: Any] ?? [:]
            let box = filter["inMailbox"] as? String ?? ""
            let unreadOnly = filter["notKeyword"] != nil
            let all = list.filter { $0.boxes.contains(box) && !(unreadOnly && $0.seen) }.sorted { $0.receivedAt > $1.receivedAt }
            let position = args["position"] as? Int ?? 0
            let limit = args["limit"] as? Int ?? 50
            return ["total": all.count, "position": position, "ids": all.dropFirst(position).prefix(limit).map { $0.id }]
        case "Email/get":
            var ids = args["ids"] as? [String] ?? []
            if let ref = args["#ids"] as? [String: Any], let of = ref["resultOf"] as? String {
                ids = results[of]?["ids"] as? [String] ?? []
            }
            return ["list": ids.compactMap { i in list.first { $0.id == i } }.map(mailJson)]
        case "Email/set":
            var updated: [String: Any] = [:]
            for (id, patch) in args["update"] as? [String: [String: Any]] ?? [:] {
                guard let i = list.firstIndex(where: { $0.id == id }) else { continue }
                for (key, value) in patch {
                    if key == "keywords/$seen" { list[i].seen = !(value is NSNull) }
                    if key == "mailboxIds", let boxes = value as? [String: Any] { list[i].boxes = Set(boxes.keys) }
                }
                updated[id] = NSNull()
            }
            var destroyed: [String] = []
            for id in args["destroy"] as? [String] ?? [] where list.contains(where: { $0.id == id }) {
                list.removeAll { $0.id == id }
                destroyed.append(id)
            }
            var made: [String: Any] = [:]
            for (key, e) in args["create"] as? [String: [String: Any]] ?? [:] {
                let newId = "m\(nextId)"
                nextId += 1
                created[key] = newId
                let to = (e["to"] as? [[String: Any]] ?? []).compactMap { $0["email"] as? String }
                let text = ((e["bodyValues"] as? [String: Any])?["t"] as? [String: Any])?["value"] as? String
                list.append(DemoMail(id: newId, subject: e["subject"] as? String ?? "", fromName: nil, fromEmail: user, to: to,
                                     receivedAt: DemoServer.iso(Date()), text: text, seen: true,
                                     boxes: Set((e["mailboxIds"] as? [String: Any] ?? [:]).keys)))
                sent.append(e)
                made[key] = ["id": newId]
            }
            return ["updated": updated, "destroyed": destroyed, "created": made]
        case "Identity/get":
            return ["list": [["id": "i1", "name": "Alice Beispiel", "email": user]]]
        case "EmailSubmission/set":
            var made: [String: Any] = [:]
            for (key, s) in args["create"] as? [String: [String: Any]] ?? [:] {
                let ref = (s["emailId"] as? String ?? "").replacingOccurrences(of: "#", with: "")
                let mailId = created[ref] ?? ""
                if let i = list.firstIndex(where: { $0.id == mailId }) { list[i].boxes = ["sent"] }
                made[key] = ["id": "s-\(mailId)"]
            }
            return ["created": made]
        case "Quota/get":
            guard let q = quota else { return ["list": [Any]()] }
            return ["list": [["resourceType": "octets", "scope": "account", "used": q.used, "hardLimit": q.limit, "types": ["Email"]] as [String: Any]]]
        default:
            return ["type": "unknownMethod"]
        }
    }

    private func mailJson(_ m: DemoMail) -> [String: Any] {
        var from: [String: Any] = ["email": m.fromEmail]
        if let n = m.fromName { from["name"] = n }
        var keywords: [String: Any] = [:]
        if m.seen { keywords["$seen"] = true }
        var values: [String: Any] = [:]
        if let t = m.text { values["t"] = ["value": t] }
        if let h = m.html { values["h"] = ["value": h] }
        let preview = (m.text ?? "HTML-Nachricht").replacingOccurrences(of: "\n", with: " ")
        var attachments: [[String: Any]] = []
        if let a = m.attachment {
            attachments.append(["blobId": "blob-\(m.id)", "name": a.name, "type": "application/pdf", "size": a.data.count])
        }
        return [
            "id": m.id,
            "subject": m.subject,
            "from": [from],
            "to": m.to.map { ["email": $0] },
            "cc": m.cc.map { ["email": $0] },
            "receivedAt": m.receivedAt,
            "preview": String(preview.prefix(120)),
            "keywords": keywords,
            "hasAttachment": m.attachment != nil,
            "mailboxIds": Dictionary(uniqueKeysWithValues: m.boxes.map { ($0, true) }),
            "messageId": ["\(m.id)@example.test"],
            // Wie ein echter Server: mit beiden Teilen zeigt textBody auf den Text und htmlBody auf das HTML.
            "textBody": [["partId": m.text != nil ? "t" : "h", "type": m.text != nil ? "text/plain" : "text/html"]],
            "htmlBody": [["partId": m.html != nil ? "h" : "t", "type": m.html != nil ? "text/html" : "text/plain"]],
            "bodyValues": values,
            "attachments": attachments,
        ]
    }

    static func iso(_ date: Date) -> String {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime]
        return f.string(from: date)
    }

    /// Ein Postfach mit Beispieldaten (für Demo-Modus, Tests und Bildschirmfotos). Zeiten relativ zu `now`.
    public static func withSampleData(now: Date = Date()) -> DemoServer {
        let s = DemoServer()
        func ago(_ hours: Double) -> String { iso(now.addingTimeInterval(-hours * 3600)) }
        s.quota = (used: 1_288_490_188, limit: 10 * 1024 * 1024 * 1024)
        s.deliver(DemoMail(id: "m1", subject: "Angebot für die neue Küche", fromName: "Schreinerei Holzmann", fromEmail: "info@holzmann.example.test", to: [s.user], receivedAt: ago(0.4),
                           text: "Guten Tag Frau Beispiel,\n\nanbei erhalten Sie unser Angebot für die besprochene Küche.\nDie Lieferzeit beträgt etwa sechs Wochen.\n\nMit freundlichen Grüßen\nKarl Holzmann",
                           attachment: (name: "Angebot-2026-118.pdf", data: Data(repeating: 1, count: 48_213))))
        s.deliver(DemoMail(id: "m2", subject: "Termin am Donnerstag", fromName: "Bernd Muster", fromEmail: "bob@example.test", to: [s.user, "carla@example.test"], receivedAt: ago(1.2),
                           text: "Hallo Alice,\n\npasst dir Donnerstag um 14 Uhr? Wir wollten den Ablauf für den Workshop \ndurchgehen und die offenen Punkte klären. Den Raum habe ich schon \nreserviert, die Unterlagen liegen bereit.\n\n- bis zu 20 Teilnehmer\n- 120 Minuten\n\nAlle Einzelheiten stehen auf unserer Seite [1].\nFragen gern an bob@example.test.\n\nGruß\nBernd\n\nAm 29.12.2026 08:49, schrieb Alice:\n\n> UNSER PLAN\n> \n> Wir laden zu einer besonderen Reise ein: einer Reise durch Atem, \n> Klang und Bewegung. Getragen von Musik und einer ruhigen Stimme \n> öffnen wir einen Raum für Wahrnehmung.\n> \n> Dauer: 90 Minuten\n> \n> Gruppengröße: 10 bis 25 Personen\n> \n> Raum: Ein ruhiger Ort genügt. Alles Weitere bringen wir mit.\n> \n> Herzliche Grüße\n> Alice\n\n\nLinks:\n------\n[1] https://workshop.example.test/ablauf\n"))
        s.deliver(DemoMail(id: "m3", subject: "Ihre Rechnung Dezember", fromName: "Stadtwerke", fromEmail: "service@stadtwerke.example.test", to: [s.user], receivedAt: ago(26),
                           html: "<html><head><style>p{color:red}</style><script>alert(1)</script></head><body><h1>Rechnung</h1><p>Ihre Rechnung für <b>Dezember</b> liegt bereit.</p><p><a href=\"https://stadtwerke.example.test/rechnung\">Zur Rechnung</a></p><img src=\"https://zaehler.example.test/pixel.gif\"></body></html>", seen: true))
        s.deliver(DemoMail(id: "m4", subject: "Fotos vom Wochenende", fromName: "Carla Test", fromEmail: "carla@example.test", to: [s.user], receivedAt: ago(50),
                           text: "Schau mal, die Bilder sind fertig.\n\nFreitag: Anreise\nSamstag: Wanderung\n\nAlles liegt im Album: https://fotos.example.test/album\n\n> Hast du die Fotos schon?\n\nGruß\nCarla",
                           html: "<div style=\"display:none\">Vorschautext</div><h2>Fotos vom Wochenende</h2><p>Schau mal, die <b>Bilder</b> sind <i>fertig</i>.</p><ul><li>Freitag: Anreise</li><li>Samstag: Wanderung</li></ul><table><tr><th>Album</th><th>Bilder</th></tr><tr><td>Berge</td><td>48</td></tr></table><p>Alles liegt im <a href=\"https://fotos.example.test/album\">Album</a>.</p><blockquote><p>Hast du die Fotos schon?</p></blockquote><p>Gruß<br>Carla</p><img src=\"https://zaehler.example.test/p.gif\">", seen: true))
        s.deliver(DemoMail(id: "m5", subject: "Willkommen bei OpenMail", fromName: "OpenMail", fromEmail: "hallo@example.test", to: [s.user], receivedAt: ago(24 * 40), text: "Ihr Postfach ist eingerichtet.", seen: true))
        s.deliver(DemoMail(id: "m6", subject: "", fromName: nil, fromEmail: "unbekannt@example.test", to: [s.user], receivedAt: ago(24 * 500), text: "Ohne Betreff.", seen: true))
        s.deliver(DemoMail(id: "m7", subject: "Alte Notiz", fromName: "Alice Beispiel", fromEmail: s.user, to: [s.user], receivedAt: ago(24 * 70), text: "Im Papierkorb.", seen: true, boxes: ["trash"]))
        s.deliver(DemoMail(id: "t1", subject: "Anfrage über das Kontaktformular", fromName: "Website", fromEmail: "formular@example.test", to: [s.shared], receivedAt: ago(2), text: "Neue Anfrage eines Kunden."), account: "a2")
        s.deliver(DemoMail(id: "t2", subject: "Lieferschein 4471", fromName: "Lager", fromEmail: "lager@example.test", to: [s.shared], receivedAt: ago(30), text: "Lieferschein anbei.", seen: true), account: "a2")
        return s
    }
}
