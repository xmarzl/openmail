import Foundation

/// JMAP (RFC 8620, RFC 8621) gegen Stalwart. Alle Aufrufe mit Bearer-Token, bei 401 genau ein Refresh-Versuch.
public actor JmapClient {
    public static let core = "urn:ietf:params:jmap:core"
    public static let mail = "urn:ietf:params:jmap:mail"
    public static let submission = "urn:ietf:params:jmap:submission"
    public static let quotaCapability = "urn:ietf:params:jmap:quota"
    /// Ohne Angabe des Servers rechnen wir vorsichtig (RFC 8620 verlangt mindestens 16).
    public static let defaultMaxCalls = 8
    public static let defaultMaxObjectsInSet = 100
    public static let maxBodyBytes = 512 * 1024
    public static let maxDownloadBytes = 50 * 1024 * 1024
    private static let summaryProperties = ["id", "subject", "from", "receivedAt", "preview", "keywords", "hasAttachment", "mailboxIds"]

    private let http: HTTPTransport
    private let base: URL
    private let tokens: TokenSource
    private let policy: ServerPolicy
    private var cached: JmapSession?

    /// Gewähltes Konto (eigenes oder geteiltes Postfach). Nil heißt: das primäre Mail-Konto der Sitzung.
    public private(set) var activeAccount: String?

    public init(http: HTTPTransport, base: URL, tokens: TokenSource, policy: ServerPolicy) {
        self.http = http
        self.base = base
        self.tokens = tokens
        self.policy = policy
    }

    public func setActiveAccount(_ id: String?) {
        activeAccount = id
    }

    private func acct(_ s: JmapSession) -> String { activeAccount ?? s.accountId }

    // --- Sitzung -------------------------------------------------------------------------------------------------

    public func session() async throws -> JmapSession {
        if let cached { return cached }
        let r = try await authed(HTTPRequest(url: base.replacingPath("/.well-known/jmap")))
        if r.status != 200 { throw ServerError("JMAP-Sitzung nicht lesbar (HTTP \(r.status))") }
        let j = try parseObject(r)
        let caps = j.obj("capabilities")
        let coreCaps = caps?.obj(JmapClient.core)
        guard let accountId = j.obj("primaryAccounts")?.str(JmapClient.mail) else { throw ServerError("Kein Mail-Konto in der JMAP-Sitzung") }
        guard let api = j.str("apiUrl") else { throw ServerError("apiUrl fehlt") }
        guard let download = j.str("downloadUrl") else { throw ServerError("downloadUrl fehlt") }
        guard let upload = j.str("uploadUrl") else { throw ServerError("uploadUrl fehlt") }
        let s = JmapSession(
            apiUrl: try policy.adopt(api, base: base),
            downloadUrl: download,
            uploadUrl: upload,
            accountId: accountId,
            username: j.str("username") ?? "",
            accounts: accountsOf(j.obj("accounts"), primary: accountId),
            capabilities: Set((caps ?? [:]).keys),
            maxCallsInRequest: coreCaps?.int("maxCallsInRequest").flatMap { $0 > 0 ? $0 : nil },
            maxObjectsInSet: coreCaps?.int("maxObjectsInSet").flatMap { $0 > 0 ? $0 : nil }
        )
        cached = s
        return s
    }

    // --- Lesen ---------------------------------------------------------------------------------------------------

    public func mailboxes() async throws -> [Mailbox] {
        let s = try await session()
        let r = try await call([JmapClient.core, JmapClient.mail], [
            ("Mailbox/get", [
                "accountId": acct(s),
                "properties": ["id", "name", "role", "parentId", "totalEmails", "unreadEmails", "sortOrder"],
            ]),
        ])
        return r[0].args.arr("list").compactMap { $0 as? JSONObject }.map { o in
            Mailbox(
                id: o.str("id") ?? "",
                name: o.str("name") ?? "",
                role: o.str("role"),
                parentId: o.str("parentId"),
                total: o.int("totalEmails") ?? 0,
                unread: o.int("unreadEmails") ?? 0,
                sortOrder: o.int("sortOrder") ?? 0
            )
        }
    }

    public func emails(mailboxId: String, position: Int = 0, limit: Int = 50) async throws -> EmailPage {
        let s = try await session()
        let r = try await call([JmapClient.core, JmapClient.mail], [
            ("Email/query", [
                "accountId": acct(s),
                "filter": ["inMailbox": mailboxId],
                "sort": [["property": "receivedAt", "isAscending": false] as JSONObject],
                "position": position,
                "limit": limit,
                "calculateTotal": true,
            ]),
            ("Email/get", [
                "accountId": acct(s),
                "#ids": ["resultOf": "c0", "name": "Email/query", "path": "/ids"],
                "properties": JmapClient.summaryProperties,
            ]),
        ])
        let items = r[1].args.arr("list").compactMap { $0 as? JSONObject }.map(summary)
        return EmailPage(items: items, total: r[0].args.int("total") ?? items.count, position: r[0].args.int("position") ?? position)
    }

    public func email(id: String) async throws -> EmailDetail {
        let s = try await session()
        let r = try await call([JmapClient.core, JmapClient.mail], [
            ("Email/get", [
                "accountId": acct(s),
                "ids": [id],
                "properties": [
                    "id", "subject", "from", "replyTo", "to", "cc", "receivedAt", "messageId", "references",
                    "keywords", "mailboxIds", "textBody", "htmlBody", "attachments", "bodyValues",
                ],
                "fetchTextBodyValues": true,
                "fetchHTMLBodyValues": true,
                "maxBodyValueBytes": JmapClient.maxBodyBytes,
            ]),
        ])
        guard let o = r[0].args.arr("list").first as? JSONObject else { throw ServerError("Nachricht nicht gefunden") }
        let values = o.obj("bodyValues") ?? [:]
        func body(_ parts: String) -> String? {
            guard let list = o[parts] as? [Any] else { return nil }
            let text = list.compactMap { ($0 as? JSONObject)?.str("partId") }.compactMap { values.obj($0)?.str("value") }.joined(separator: "\n")
            return text.isEmpty ? nil : text
        }
        let textType = (o.arr("textBody").first as? JSONObject)?.str("type")
        let htmlType = (o.arr("htmlBody").first as? JSONObject)?.str("type")
        return EmailDetail(
            id: o.str("id") ?? "",
            subject: o.str("subject") ?? "",
            from: addresses(o["from"]),
            replyTo: addresses(o["replyTo"]),
            to: addresses(o["to"]),
            cc: addresses(o["cc"]),
            receivedAt: o.str("receivedAt") ?? "",
            messageId: o.arr("messageId").first as? String,
            references: o.arr("references").compactMap { $0 as? String },
            seen: keywordSet(o["keywords"], "$seen"),
            mailboxIds: Set((o.obj("mailboxIds") ?? [:]).keys),
            text: textType == "text/plain" ? body("textBody") : nil,
            html: htmlType == "text/html" ? body("htmlBody") : nil,
            attachments: o.arr("attachments").compactMap { $0 as? JSONObject }.compactMap { a in
                guard let blob = a.str("blobId") else { return nil }
                return Attachment(blobId: blob, name: a.str("name") ?? "anhang", type: a.str("type") ?? "application/octet-stream", size: a.int("size") ?? 0)
            }
        )
    }

    // --- Ändern --------------------------------------------------------------------------------------------------

    public func setSeen(id: String, seen: Bool) async throws {
        let s = try await session()
        let r = try await call([JmapClient.core, JmapClient.mail], [
            ("Email/set", ["accountId": acct(s), "update": [id: ["keywords/$seen": seen ? true : NSNull()] as JSONObject]]),
        ])
        try requireUpdated(r[0].args, id)
    }

    /// Verschiebt in den Papierkorb. Liegt die Mail schon dort, wird sie endgültig gelöscht.
    public func delete(id: String, mailboxIds: Set<String>, trashId: String?) async throws {
        let s = try await session()
        if let trashId, !mailboxIds.contains(trashId) {
            let r = try await call([JmapClient.core, JmapClient.mail], [
                ("Email/set", ["accountId": acct(s), "update": [id: ["mailboxIds": [trashId: true]] as JSONObject]]),
            ])
            try requireUpdated(r[0].args, id)
        } else {
            let r = try await call([JmapClient.core, JmapClient.mail], [("Email/set", ["accountId": acct(s), "destroy": [id]])])
            let destroyed = r[0].args.arr("destroyed").compactMap { $0 as? String }
            if !destroyed.contains(id) { throw ServerError("Löschen abgelehnt (\(notType(r[0].args, "notDestroyed", id)))") }
        }
    }

    /// Legt die Mail in Entwürfe an und sendet sie in einem Request. Danach liegt sie in Gesendet.
    public func send(_ mail: OutgoingMail) async throws {
        let s = try await session()
        let boxes = try await mailboxes()
        guard let drafts = boxes.first(where: { $0.role == "drafts" })?.id else { throw ServerError("Ordner Entwürfe fehlt am Server") }
        guard let sent = boxes.first(where: { $0.role == "sent" })?.id else { throw ServerError("Ordner Gesendet fehlt am Server") }
        let identities = try await call([JmapClient.core, JmapClient.submission], [("Identity/get", ["accountId": acct(s)])])[0]
            .args.arr("list").compactMap { $0 as? JSONObject }
        guard let identity = identities.first(where: { ($0.str("email") ?? "").lowercased() == s.username.lowercased() }) ?? identities.first else {
            throw ServerError("Keine Absender-Identität am Server")
        }
        func addr(_ name: String?, _ email: String) -> JSONObject {
            var o: JSONObject = ["email": email]
            if let name, !name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { o["name"] = name }
            return o
        }
        var email: JSONObject = [
            "from": [addr(identity.str("name"), identity.str("email") ?? "")],
            "to": mail.to.map { addr($0.name, $0.email) },
            "subject": mail.subject,
            "mailboxIds": [drafts: true],
            "keywords": ["$draft": true, "$seen": true],
            "textBody": [["partId": "t", "type": "text/plain"]],
            "bodyValues": ["t": ["value": mail.body]],
        ]
        if !mail.cc.isEmpty { email["cc"] = mail.cc.map { addr($0.name, $0.email) } }
        if let reply = mail.inReplyTo { email["inReplyTo"] = [reply] }
        if !mail.references.isEmpty { email["references"] = mail.references }
        let r = try await call([JmapClient.core, JmapClient.mail, JmapClient.submission], [
            ("Email/set", ["accountId": acct(s), "create": ["e1": email]]),
            ("EmailSubmission/set", [
                "accountId": acct(s),
                "create": ["s1": ["emailId": "#e1", "identityId": identity.str("id") ?? ""]],
                "onSuccessUpdateEmail": ["#s1": ["keywords/$draft": NSNull(), "mailboxIds/\(drafts)": NSNull(), "mailboxIds/\(sent)": true] as JSONObject],
            ]),
        ])
        if r[0].args.obj("created")?["e1"] == nil {
            throw ServerError("Anlegen der Nachricht abgelehnt (\(notType(r[0].args, "notCreated", "e1")))")
        }
        if r.count < 2 || r[1].args.obj("created")?["s1"] == nil {
            throw ServerError("Senden abgelehnt (\(r.count < 2 ? "unbekannt" : notType(r[1].args, "notCreated", "s1")))")
        }
    }

    /// Sammel-Update für das aktive Konto. Bei Teilfehlern wirft es `ServerError` mit Anzahl und Fehlertyp.
    public func setSeen(ids: [String], seen: Bool) async throws {
        let patch: JSONObject = ["keywords/$seen": seen ? true : NSNull()]
        try await emailSet(updates: unique(ids).map { ($0, patch) }, destroy: [])
    }

    /// Ein Email/set: Mails im Papierkorb (oder ohne bekannten Papierkorb) werden endgültig gelöscht,
    /// alle anderen in den Papierkorb verschoben. Bei Teilfehlern wirft es `ServerError` mit Anzahl und Fehlertyp.
    public func trashOrDestroy(_ items: [EmailSummary], trashId: String?) async throws {
        var updates: [(String, JSONObject)] = []
        var destroy: [String] = []
        for m in uniqueById(items) {
            if let trashId, !m.mailboxIds.contains(trashId) {
                updates.append((m.id, ["mailboxIds": [trashId: true]]))
            } else {
                destroy.append(m.id)
            }
        }
        try await emailSet(updates: updates, destroy: destroy)
    }

    /// „Rückgängig“: setzt die Postfächer jeder Mail auf die ursprünglichen (`EmailSummary.mailboxIds`).
    public func restore(_ items: [EmailSummary]) async throws {
        let updates: [(String, JSONObject)] = uniqueById(items).map { m in
            (m.id, ["mailboxIds": Dictionary(uniqueKeysWithValues: m.mailboxIds.map { ($0, true) })])
        }
        try await emailSet(updates: updates, destroy: [])
    }

    // --- Konten übergreifend -------------------------------------------------------------------------------------

    private struct InboxInfo {
        let id: String
        let unread: Int
    }

    /// Posteingang je Konto (eine Anfrage je Block). Konten mit Fehler oder ohne Posteingang fehlen.
    private func inboxes(_ accounts: [JmapAccount]) async throws -> [String: InboxInfo] {
        var result: [String: InboxInfo] = [:]
        if accounts.isEmpty { return result }
        let s = try await session()
        for chunk in chunked(uniqueAccounts(accounts), accountsPerRequest(s, 1)) {
            let r = try await callRaw([JmapClient.core, JmapClient.mail], chunk.map { a in
                ("Mailbox/get", ["accountId": a.id, "properties": ["id", "role", "unreadEmails"]])
            })
            for (i, a) in chunk.enumerated() {
                guard let resp = r.first(where: { $0.id == "c\(i)" }), !resp.isError else { continue }
                let inbox = resp.args.arr("list").compactMap { $0 as? JSONObject }.first { $0.str("role") == "inbox" }
                guard let id = inbox?.str("id") else { continue }
                result[a.id] = InboxInfo(id: id, unread: inbox?.int("unreadEmails") ?? 0)
            }
        }
        return result
    }

    /// Konto-ID -> ungelesene Mails im Posteingang. Konten, die der Server mit Fehler beantwortet, fehlen.
    public func unreadByAccount(_ accounts: [JmapAccount]) async throws -> [String: Int] {
        try await inboxes(accounts).mapValues { $0.unread }
    }

    /// Ungelesene Mails aller Konten, neueste zuerst. Konten mit Fehler fehlen (siehe `scanUnread`).
    public func unreadMails(_ accounts: [JmapAccount], perAccount: Int = 10) async throws -> [UnreadMail] {
        try await scanUnread(accounts, perAccount: perAccount).mails
    }

    /// Wie `unreadMails`, meldet aber zusätzlich, welche Konten fehlerfrei beantwortet wurden.
    /// Ein Konto ohne ungelesene Mails steht in `UnreadScan.checked`, ein Konto mit Fehler nicht.
    public func scanUnread(_ accounts: [JmapAccount], perAccount: Int = 10) async throws -> UnreadScan {
        let boxes = try await inboxes(accounts)
        let targets = uniqueAccounts(accounts).filter { boxes[$0.id] != nil }
        if targets.isEmpty { return UnreadScan(mails: [], checked: []) }
        let s = try await session()
        var mails: [UnreadMail] = []
        var checked = Set<String>()
        for chunk in chunked(targets, accountsPerRequest(s, 2)) {
            var calls: [(String, JSONObject)] = []
            for (i, a) in chunk.enumerated() {
                calls.append(("Email/query", [
                    "accountId": a.id,
                    "filter": ["inMailbox": boxes[a.id]!.id, "notKeyword": "$seen"],
                    "sort": [["property": "receivedAt", "isAscending": false] as JSONObject],
                    "limit": max(perAccount, 1),
                ]))
                calls.append(("Email/get", [
                    "accountId": a.id,
                    "#ids": ["resultOf": "c\(2 * i)", "name": "Email/query", "path": "/ids"],
                    "properties": JmapClient.summaryProperties,
                ]))
            }
            let r = try await callRaw([JmapClient.core, JmapClient.mail], calls)
            for (i, a) in chunk.enumerated() {
                guard let q = r.first(where: { $0.id == "c\(2 * i)" }), let g = r.first(where: { $0.id == "c\(2 * i + 1)" }),
                      !q.isError, !g.isError else { continue }
                checked.insert(a.id)
                for e in g.args.arr("list").compactMap({ $0 as? JSONObject }) {
                    mails.append(UnreadMail(accountId: a.id, accountName: a.name, mail: summary(e)))
                }
            }
        }
        // Stabil sortieren: bei gleicher Zeit bleibt die Reihenfolge der Konten.
        let sorted = mails.enumerated().sorted { l, r in
            let a = parseISODate(l.element.mail.receivedAt) ?? .distantPast
            let b = parseISODate(r.element.mail.receivedAt) ?? .distantPast
            return a == b ? l.offset < r.offset : a > b
        }.map { $0.element }
        return UnreadScan(mails: sorted, checked: checked)
    }

    /// Speichernutzung des aktiven Kontos (RFC 9425, Typ `octets`, Eintrag mit Bereich `account`).
    /// Nil, wenn der Server kein Quota anbietet oder keinen passenden Eintrag liefert.
    public func quota() async throws -> QuotaInfo? {
        let s = try await session()
        if !s.capabilities.contains(JmapClient.quotaCapability) { return nil }
        guard let resp = try await callRaw([JmapClient.core, JmapClient.quotaCapability], [("Quota/get", ["accountId": acct(s)])]).first,
              !resp.isError else { return nil }
        let entries = resp.args.arr("list").compactMap { $0 as? JSONObject }
            .filter { $0.str("resourceType") == "octets" && ($0.str("scope") ?? "account") == "account" }
        guard let entry = entries.first(where: { $0.arr("types").contains { ($0 as? String) == "Email" } }) ?? entries.first,
              let used = entry.int("used") else { return nil }
        // Grenze 0 oder fehlend heißt unbegrenzt/unbekannt, nie „voll“.
        let limit = (entry.int("hardLimit") ?? entry.int("softLimit")).flatMap { $0 > 0 ? $0 : nil }
        return QuotaInfo(usedBytes: used, limitBytes: limit)
    }

    // --- Anhänge -------------------------------------------------------------------------------------------------

    /// Lädt den Anhang in den Speicher. Bricht bei mehr als `maxDownloadBytes` ab.
    public func download(_ attachment: Attachment) async throws -> Data {
        let s = try await session()
        let raw = s.downloadUrl
            .replacingOccurrences(of: "{accountId}", with: formEncode(acct(s)))
            .replacingOccurrences(of: "{blobId}", with: formEncode(attachment.blobId))
            .replacingOccurrences(of: "{name}", with: formEncode(attachment.name))
            .replacingOccurrences(of: "{type}", with: formEncode(attachment.type))
        let url = try policy.adopt(raw, base: base)
        let r: HTTPResponse
        do {
            r = try await authed(HTTPRequest(url: url, maxBytes: JmapClient.maxDownloadBytes))
        } catch let e as ServerError where e.message == "Antwort zu groß" {
            throw ServerError("Anhang zu groß")
        }
        if r.status != 200 { throw ServerError("Download fehlgeschlagen (HTTP \(r.status))") }
        if r.body.count > JmapClient.maxDownloadBytes { throw ServerError("Anhang zu groß") }
        return r.body
    }

    /// Lädt den Anhang in die Datei `target`. Bei einem Fehler bleibt keine Teildatei zurück.
    public func download(_ attachment: Attachment, to target: URL) async throws {
        let data = try await download(attachment)
        do {
            try data.write(to: target, options: .atomic)
        } catch {
            try? FileManager.default.removeItem(at: target)
            throw ServerError("Anhang nicht speicherbar")
        }
    }

    // --- Intern --------------------------------------------------------------------------------------------------

    private struct Resp {
        let id: String
        let name: String
        let args: JSONObject
        var isError: Bool { name == "error" }
    }

    /// Wie `callRaw`, wirft aber bei dem ersten Methodenfehler einen `ServerError`.
    private func call(_ using: [String], _ calls: [(String, JSONObject)]) async throws -> [Resp] {
        let all = try await callRaw(using, calls)
        if let e = all.first(where: { $0.isError }) { throw ServerError("JMAP-Fehler: \(e.args.str("type") ?? "")") }
        if all.isEmpty { throw ServerError("methodResponses fehlt") }
        return all
    }

    /// Eine Anfrage. Methodenfehler stehen als Antwort `error` in der Liste, damit ein Konto die anderen nicht mitreißt.
    private func callRaw(_ using: [String], _ calls: [(String, JSONObject)]) async throws -> [Resp] {
        let s = try await session()
        let body: JSONObject = [
            "using": using,
            "methodCalls": calls.enumerated().map { i, c in [c.0, c.1, "c\(i)"] as [Any] },
        ]
        let r = try await authed(try HTTPRequest.json(s.apiUrl, body))
        if r.status != 200 { throw ServerError("JMAP-Aufruf fehlgeschlagen (HTTP \(r.status))") }
        guard let responses = try parseObject(r)["methodResponses"] as? [Any] else { throw ServerError("methodResponses fehlt") }
        return try responses.map {
            guard let a = $0 as? [Any], a.count >= 3, let name = a[0] as? String, let args = a[1] as? JSONObject, let id = a[2] as? String else {
                throw ServerError("Serverantwort unlesbar")
            }
            return Resp(id: id, name: name, args: args)
        }
    }

    /// Mehrere Email/set in Blöcken (maxObjectsInSet). Alle Blöcke werden versucht, Fehler am Ende gemeldet.
    private func emailSet(updates: [(String, JSONObject)], destroy: [String]) async throws {
        let work: [(String, JSONObject?)] = updates.map { ($0.0, Optional($0.1)) } + destroy.map { ($0, nil) }
        if work.isEmpty { return }
        let s = try await session()
        var failed = 0
        var types = Set<String>()
        for chunk in chunked(work, max(s.maxObjectsInSet ?? JmapClient.defaultMaxObjectsInSet, 1)) {
            var args: JSONObject = ["accountId": acct(s)]
            var upd: JSONObject = [:]
            var del: [String] = []
            for (id, patch) in chunk {
                if let patch { upd[id] = patch } else { del.append(id) }
            }
            if !upd.isEmpty { args["update"] = upd }
            if !del.isEmpty { args["destroy"] = del }
            let a = try await call([JmapClient.core, JmapClient.mail], [("Email/set", args)])[0].args
            let updated = Set((a.obj("updated") ?? [:]).keys)
            let destroyed = Set(a.arr("destroyed").compactMap { $0 as? String })
            for (id, patch) in chunk {
                let ok = patch != nil ? updated.contains(id) : destroyed.contains(id)
                if !ok {
                    failed += 1
                    types.insert(notType(a, patch != nil ? "notUpdated" : "notDestroyed", id))
                }
            }
        }
        if failed > 0 { throw ServerError("\(failed) von \(work.count) Nachrichten abgelehnt (\(types.sorted().joined(separator: ", ")))") }
    }

    /// Wie viele Konten in eine Anfrage passen, wenn jedes `callsPerAccount` Methodenaufrufe braucht.
    private func accountsPerRequest(_ s: JmapSession, _ callsPerAccount: Int) -> Int {
        max((s.maxCallsInRequest ?? JmapClient.defaultMaxCalls) / callsPerAccount, 1)
    }

    /// Führt eine Anfrage mit Bearer-Token aus. Bei 401: Token erneuern und genau einmal wiederholen.
    private func authed(_ request: HTTPRequest) async throws -> HTTPResponse {
        var token = try await tokens.token(stale: nil)
        var retried = false
        while true {
            var r = request
            r.headers["Authorization"] = "Bearer \(token)"
            let response = try await http.send(r)
            if response.status == 401 {
                if retried { throw SessionRevokedError() }
                token = try await tokens.token(stale: token)
                retried = true
                continue
            }
            return response
        }
    }

    private func parseObject(_ r: HTTPResponse) throws -> JSONObject {
        guard let j = parseJSONObject(r.body) else { throw ServerError("Serverantwort unlesbar") }
        return j
    }

    /// Konten der Sitzung, die Mail können. Das primäre Konto steht vorn. Geteilte Postfächer haben `isPersonal=false`.
    private func accountsOf(_ accounts: JSONObject?, primary: String) -> [JmapAccount] {
        var list: [JmapAccount] = []
        for id in (accounts ?? [:]).keys.sorted() {
            guard let o = accounts?[id] as? JSONObject else { continue }
            if let caps = o.obj("accountCapabilities"), caps[JmapClient.mail] == nil { continue }
            let name = o.str("name") ?? ""
            list.append(JmapAccount(id: id, name: name.isEmpty ? id : name, isPersonal: o.bool("isPersonal") ?? true, isReadOnly: o.bool("isReadOnly") ?? false))
        }
        if list.isEmpty { return [JmapAccount(id: primary, name: primary, isPersonal: true, isReadOnly: false)] }
        return list.filter { $0.id == primary } + list.filter { $0.id != primary }
    }

    private func summary(_ o: JSONObject) -> EmailSummary {
        EmailSummary(
            id: o.str("id") ?? "",
            subject: o.str("subject") ?? "",
            from: addresses(o["from"]),
            receivedAt: o.str("receivedAt") ?? "",
            preview: o.str("preview") ?? "",
            seen: keywordSet(o["keywords"], "$seen"),
            hasAttachment: o.bool("hasAttachment") ?? false,
            mailboxIds: Set((o.obj("mailboxIds") ?? [:]).keys)
        )
    }

    private func addresses(_ e: Any?) -> [Address] {
        ((e as? [Any]) ?? []).compactMap { $0 as? JSONObject }.compactMap { o in
            guard let email = o.str("email") else { return nil }
            return Address(o.str("name"), email)
        }
    }

    private func keywordSet(_ e: Any?, _ keyword: String) -> Bool {
        (e as? JSONObject)?.bool(keyword) == true
    }

    private func requireUpdated(_ args: JSONObject, _ id: String) throws {
        if args.obj("updated")?[id] == nil { throw ServerError("Änderung abgelehnt (\(notType(args, "notUpdated", id)))") }
    }

    private func notType(_ args: JSONObject, _ field: String, _ id: String) -> String {
        args.obj(field)?.obj(id)?.str("type") ?? "unbekannt"
    }

    private func unique(_ ids: [String]) -> [String] {
        var seen = Set<String>()
        return ids.filter { seen.insert($0).inserted }
    }

    private func uniqueById(_ items: [EmailSummary]) -> [EmailSummary] {
        var seen = Set<String>()
        return items.filter { seen.insert($0.id).inserted }
    }

    private func uniqueAccounts(_ items: [JmapAccount]) -> [JmapAccount] {
        var seen = Set<String>()
        return items.filter { seen.insert($0.id).inserted }
    }

    private func chunked<T>(_ items: [T], _ size: Int) -> [[T]] {
        stride(from: 0, to: items.count, by: max(size, 1)).map { Array(items[$0..<min($0 + size, items.count)]) }
    }
}
