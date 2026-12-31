import XCTest
@testable import OpenMailKern

final class JmapClientTests: XCTestCase {
    private var http: FakeTransport!
    private var tokens: FixedTokens!
    private let b = FakeTransport.base.absoluteString

    override func setUp() {
        http = FakeTransport()
        tokens = FixedTokens()
        let b = self.b
        http.on("/.well-known/jmap") { _ in
            HTTPResponse(json: "{\"apiUrl\":\"\(b)jmap\",\"downloadUrl\":\"\(b)dl/{accountId}/{blobId}/{name}?accept={type}\",\"uploadUrl\":\"\(b)up/{accountId}\",\"username\":\"alice@example.test\",\"primaryAccounts\":{\"urn:ietf:params:jmap:mail\":\"acc1\"}}")
        }
    }

    private func client(_ t: TokenSource? = nil) -> JmapClient {
        JmapClient(http: http, base: FakeTransport.base, tokens: t ?? tokens, policy: cleartextPolicy)
    }

    /// Antwortet auf /jmap mit den Methodenantworten in dieser Reihenfolge und zeichnet die Aufrufe auf.
    private func api(_ responses: [(String, String)]) -> Box<[(String, [String: Any])]> {
        let calls = Box<[(String, [String: Any])]>([])
        http.on("/jmap") { r in
            calls.value = methodCalls(r)
            let parts = responses.enumerated().map { i, p in "[\"\(p.0)\",\(p.1),\"c\(i)\"]" }
            return HTTPResponse(json: "{\"methodResponses\":[\(parts.joined(separator: ","))]}")
        }
        return calls
    }

    func test_sitzungLiestKontoUndSendetBearerToken() async throws {
        let s = try await client().session()
        XCTAssertEqual("acc1", s.accountId)
        XCTAssertEqual("alice@example.test", s.username)
        XCTAssertEqual("Bearer tok1", http.seen.first?.headers["Authorization"])
        XCTAssertEqual("/.well-known/jmap", http.seen.first?.url.path)
    }

    func test_sitzungNenntAuchGeteilteKontenUndDieAppWechseltDorthin() async throws {
        let b = self.b
        http.on("/.well-known/jmap") { _ in
            HTTPResponse(json: """
            {"apiUrl":"\(b)jmap","downloadUrl":"\(b)dl","uploadUrl":"\(b)up","username":"carol@example.test",
             "primaryAccounts":{"urn:ietf:params:jmap:mail":"acc1"},
             "accounts":{
              "acc9":{"name":"info@example.test","isPersonal":false,"isReadOnly":false,"accountCapabilities":{"urn:ietf:params:jmap:mail":{}}},
              "acc1":{"name":"carol@example.test","isPersonal":true,"isReadOnly":false,"accountCapabilities":{"urn:ietf:params:jmap:mail":{}}},
              "accX":{"name":"nur-Kontakte","isPersonal":true,"isReadOnly":false,"accountCapabilities":{"urn:ietf:params:jmap:contacts":{}}}}}
            """)
        }
        let used = Box("")
        http.on("/jmap") { r in
            used.value = methodCalls(r)[0].1["accountId"] as? String ?? ""
            return HTTPResponse(json: "{\"methodResponses\":[[\"Mailbox/get\",{\"list\":[]},\"c0\"]]}")
        }
        let c = client()
        let accounts = try await c.session().accounts
        XCTAssertEqual(["acc1", "acc9"], accounts.map { $0.id })
        XCTAssertTrue(accounts[0].isPersonal)
        XCTAssertFalse(accounts[1].isPersonal)
        _ = try await c.mailboxes()
        XCTAssertEqual("acc1", used.value)
        await c.setActiveAccount("acc9")
        _ = try await c.mailboxes()
        XCTAssertEqual("acc9", used.value)
    }

    func test_sitzungMitFremderKlartextAdresseWirdAbgelehnt() async {
        http.on("/.well-known/jmap") { _ in
            HTTPResponse(json: "{\"apiUrl\":\"http://evil.example.test/jmap\",\"downloadUrl\":\"d\",\"uploadUrl\":\"u\",\"primaryAccounts\":{\"urn:ietf:params:jmap:mail\":\"acc1\"}}")
        }
        _ = await assertThrows(InvalidServerError.self) { _ = try await self.client().session() }
    }

    func test_postfachliste() async throws {
        _ = api([("Mailbox/get", """
        {"list":[{"id":"m1","name":"Posteingang","role":"inbox","parentId":null,"totalEmails":5,"unreadEmails":2,"sortOrder":1},
                 {"id":"m2","name":"Papierkorb","role":"trash","totalEmails":0,"unreadEmails":0,"sortOrder":9}]}
        """)])
        let boxes = try await client().mailboxes()
        XCTAssertEqual(["Posteingang", "Papierkorb"], boxes.map { $0.name })
        XCTAssertEqual(2, boxes[0].unread)
        XCTAssertNil(boxes[0].parentId)
        XCTAssertEqual("trash", boxes[1].role)
    }

    func test_nachrichtenlisteSendetFilterSortierungUndRueckverweis() async throws {
        let calls = api([
            ("Email/query", "{\"ids\":[\"e1\"],\"total\":42,\"position\":0}"),
            ("Email/get", """
            {"list":[{"id":"e1","subject":"Hallo","from":[{"name":"Bob","email":"bob@example.test"}],
              "receivedAt":"2026-12-14T10:30:00Z","preview":"Vorschau","keywords":{"$seen":true},"hasAttachment":true,"mailboxIds":{"m1":true}}]}
            """),
        ])
        let page = try await client().emails(mailboxId: "m1", position: 0, limit: 50)
        XCTAssertEqual(42, page.total)
        XCTAssertEqual(1, page.items.count)
        let e = page.items[0]
        XCTAssertEqual("Hallo", e.subject)
        XCTAssertTrue(e.seen)
        XCTAssertTrue(e.hasAttachment)
        XCTAssertEqual("Bob", e.from.first?.name)
        XCTAssertEqual(["m1"], e.mailboxIds)
        let query = calls.value[0].1
        XCTAssertEqual("{\"inMailbox\":\"m1\"}", compact(query["filter"]))
        XCTAssertEqual("[{\"isAscending\":false,\"property\":\"receivedAt\"}]", compact(query["sort"]))
        XCTAssertEqual("{\"name\":\"Email/query\",\"path\":\"/ids\",\"resultOf\":\"c0\"}", compact(calls.value[1].1["#ids"]))
    }

    func test_nachrichtLesenLiefertTextHtmlUndAnhaenge() async throws {
        _ = api([("Email/get", """
        {"list":[{"id":"e1","subject":"S","from":[{"email":"bob@example.test"}],"to":[{"email":"alice@example.test"}],
          "receivedAt":"2026-12-14T10:30:00Z","messageId":["<m@x>"],"references":["<r@x>"],"keywords":{},"mailboxIds":{"m1":true},
          "textBody":[{"partId":"1","type":"text/plain"}],"htmlBody":[{"partId":"2","type":"text/html"}],
          "bodyValues":{"1":{"value":"Klartext"},"2":{"value":"<p>HTML</p>"}},
          "attachments":[{"blobId":"b1","name":"a.pdf","type":"application/pdf","size":1234}]}]}
        """)])
        let d = try await client().email(id: "e1")
        XCTAssertEqual("Klartext", d.text)
        XCTAssertEqual("<p>HTML</p>", d.html)
        XCTAssertFalse(d.seen)
        XCTAssertEqual("<m@x>", d.messageId)
        XCTAssertEqual(["<r@x>"], d.references)
        XCTAssertEqual([Attachment(blobId: "b1", name: "a.pdf", type: "application/pdf", size: 1234)], d.attachments)
    }

    func test_nurHtmlMailHatKeinenKlartext() async throws {
        _ = api([("Email/get", """
        {"list":[{"id":"e1","subject":"S","keywords":{},"mailboxIds":{},
          "textBody":[{"partId":"2","type":"text/html"}],"htmlBody":[{"partId":"2","type":"text/html"}],
          "bodyValues":{"2":{"value":"<b>x</b>"}},"attachments":[]}]}
        """)])
        let d = try await client().email(id: "e1")
        XCTAssertNil(d.text)
        XCTAssertEqual("<b>x</b>", d.html)
    }

    func test_nichtGefundeneNachricht() async {
        _ = api([("Email/get", "{\"list\":[]}")])
        let e = await assertThrows(ServerError.self) { _ = try await self.client().email(id: "e1") }
        XCTAssertEqual("Nachricht nicht gefunden", e?.message)
    }

    func test_alsGelesenMarkierenSetztDasKeyword() async throws {
        let calls = api([("Email/set", "{\"updated\":{\"e1\":null}}")])
        try await client().setSeen(id: "e1", seen: true)
        XCTAssertEqual("{\"e1\":{\"keywords/$seen\":true}}", compact(calls.value[0].1["update"]))
    }

    func test_alsUngelesenEntferntDasKeywordMitNull() async throws {
        let calls = api([("Email/set", "{\"updated\":{\"e1\":null}}")])
        try await client().setSeen(id: "e1", seen: false)
        XCTAssertEqual("{\"e1\":{\"keywords/$seen\":null}}", compact(calls.value[0].1["update"]))
    }

    func test_abgelehnteAenderungWirftServerError() async {
        _ = api([("Email/set", "{\"notUpdated\":{\"e1\":{\"type\":\"notFound\"}}}")])
        let e = await assertThrows(ServerError.self) { try await self.client().setSeen(id: "e1", seen: true) }
        XCTAssertEqual("Änderung abgelehnt (notFound)", e?.message)
    }

    func test_loeschenVerschiebtInDenPapierkorb() async throws {
        let calls = api([("Email/set", "{\"updated\":{\"e1\":null}}")])
        try await client().delete(id: "e1", mailboxIds: ["m1"], trashId: "trash")
        XCTAssertEqual("{\"e1\":{\"mailboxIds\":{\"trash\":true}}}", compact(calls.value[0].1["update"]))
        XCTAssertNil(calls.value[0].1["destroy"])
    }

    func test_loeschenImPapierkorbIstEndgueltig() async throws {
        let calls = api([("Email/set", "{\"destroyed\":[\"e1\"]}")])
        try await client().delete(id: "e1", mailboxIds: ["trash"], trashId: "trash")
        XCTAssertEqual("[\"e1\"]", compact(calls.value[0].1["destroy"]))
        XCTAssertNil(calls.value[0].1["update"])
    }

    func test_sendenLegtEntwurfAnUndReichtIhnEin() async throws {
        let sendCall = Box<[(String, [String: Any])]>([])
        let n = Box(0)
        http.on("/jmap") { r in
            n.update { $0 += 1 }
            let calls = methodCalls(r)
            switch calls[0].0 {
            case "Mailbox/get":
                return HTTPResponse(json: "{\"methodResponses\":[[\"Mailbox/get\",{\"list\":[{\"id\":\"d\",\"name\":\"Entwürfe\",\"role\":\"drafts\"},{\"id\":\"s\",\"name\":\"Gesendet\",\"role\":\"sent\"}]},\"c0\"]]}")
            case "Identity/get":
                return HTTPResponse(json: "{\"methodResponses\":[[\"Identity/get\",{\"list\":[{\"id\":\"i0\",\"email\":\"other@example.test\"},{\"id\":\"i1\",\"name\":\"Alice\",\"email\":\"alice@example.test\"}]},\"c0\"]]}")
            default:
                sendCall.value = calls
                return HTTPResponse(json: "{\"methodResponses\":[[\"Email/set\",{\"created\":{\"e1\":{\"id\":\"x\"}}},\"c0\"],[\"EmailSubmission/set\",{\"created\":{\"s1\":{\"id\":\"y\"}}},\"c1\"]]}")
            }
        }
        try await client().send(OutgoingMail(to: [Address("Bob", "bob@example.test")], subject: "Hi", body: "Text", inReplyTo: "<m@x>", references: ["<m@x>"]))
        XCTAssertEqual(3, n.value)
        let email = (sendCall.value[0].1["create"] as? [String: Any])?["e1"] as? [String: Any] ?? [:]
        XCTAssertEqual("{\"d\":true}", compact(email["mailboxIds"]))
        XCTAssertEqual("[{\"email\":\"alice@example.test\",\"name\":\"Alice\"}]", compact(email["from"]))
        XCTAssertEqual("[{\"email\":\"bob@example.test\",\"name\":\"Bob\"}]", compact(email["to"]))
        XCTAssertEqual("[\"<m@x>\"]", compact(email["inReplyTo"]))
        XCTAssertEqual("{\"t\":{\"value\":\"Text\"}}", compact(email["bodyValues"]))
        XCTAssertEqual("{\"$draft\":true,\"$seen\":true}", compact(email["keywords"]))
        XCTAssertNil(email["cc"])
        let sub = sendCall.value[1].1
        XCTAssertEqual("{\"s1\":{\"emailId\":\"#e1\",\"identityId\":\"i1\"}}", compact(sub["create"]))
        XCTAssertEqual("{\"#s1\":{\"keywords/$draft\":null,\"mailboxIds/d\":null,\"mailboxIds/s\":true}}", compact(sub["onSuccessUpdateEmail"]))
    }

    func test_abgelehntesSendenWirftServerErrorMitTyp() async {
        http.on("/jmap") { r in
            switch methodCalls(r)[0].0 {
            case "Mailbox/get":
                return HTTPResponse(json: "{\"methodResponses\":[[\"Mailbox/get\",{\"list\":[{\"id\":\"d\",\"role\":\"drafts\"},{\"id\":\"s\",\"role\":\"sent\"}]},\"c0\"]]}")
            case "Identity/get":
                return HTTPResponse(json: "{\"methodResponses\":[[\"Identity/get\",{\"list\":[{\"id\":\"i1\",\"email\":\"alice@example.test\"}]},\"c0\"]]}")
            default:
                return HTTPResponse(json: "{\"methodResponses\":[[\"Email/set\",{\"created\":{\"e1\":{\"id\":\"x\"}}},\"c0\"],[\"EmailSubmission/set\",{\"notCreated\":{\"s1\":{\"type\":\"forbiddenFrom\"}}},\"c1\"]]}")
            }
        }
        let e = await assertThrows(ServerError.self) { try await self.client().send(OutgoingMail(to: [Address(nil, "bob@example.test")], subject: "x", body: "y")) }
        XCTAssertEqual("Senden abgelehnt (forbiddenFrom)", e?.message)
    }

    func test_jmapMethodenfehlerWirdZumServerError() async {
        http.on("/jmap") { _ in HTTPResponse(json: "{\"methodResponses\":[[\"error\",{\"type\":\"accountNotFound\"},\"c0\"]]}") }
        let e = await assertThrows(ServerError.self) { _ = try await self.client().mailboxes() }
        XCTAssertEqual("JMAP-Fehler: accountNotFound", e?.message)
    }

    func test_unlesbareAntwortUndHttpFehler() async {
        http.on("/jmap") { _ in HTTPResponse(json: "kein json") }
        let a = await assertThrows(ServerError.self) { _ = try await self.client().mailboxes() }
        XCTAssertEqual("Serverantwort unlesbar", a?.message)
        http.on("/jmap") { _ in HTTPResponse(status: 500) }
        let b = await assertThrows(ServerError.self) { _ = try await self.client().mailboxes() }
        XCTAssertEqual("JMAP-Aufruf fehlgeschlagen (HTTP 500)", b?.message)
    }

    func test_401FuehrtZuGenauEinemRefreshUndWiederholung() async throws {
        http.on("/jmap") { r in
            r.headers["Authorization"] == "Bearer tok1" ? HTTPResponse(status: 401) : HTTPResponse(json: "{\"methodResponses\":[[\"Mailbox/get\",{\"list\":[]},\"c0\"]]}")
        }
        // Die Sitzung holt der Client mit tok1. Erst der JMAP-Aufruf wird abgelehnt.
        let boxes = try await client().mailboxes()
        XCTAssertEqual([], boxes)
        XCTAssertEqual(1, tokens.refreshes)
        XCTAssertEqual("Bearer tok2", http.seen.last?.headers["Authorization"])
    }

    func test_gesperrtesGeraetFuehrtZuSessionRevoked() async {
        http.on("/jmap") { _ in HTTPResponse(status: 401) }
        _ = await assertThrows(SessionRevokedError.self) { _ = try await self.client(FixedTokens(failOnRefresh: true)).mailboxes() }
    }

    func test_zweites401NachRefreshIstEbenfallsGesperrt() async {
        http.on("/jmap") { _ in HTTPResponse(status: 401) }
        _ = await assertThrows(SessionRevokedError.self) { _ = try await self.client().mailboxes() }
        XCTAssertEqual(1, tokens.refreshes)
    }

    func test_anhangWirdGeladen() async throws {
        http.on("/dl/acc1/b1/a b.pdf") { _ in HTTPResponse(status: 200, body: Data("PDFDATA".utf8)) }
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("openmail-test-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: file) }
        try await client().download(Attachment(blobId: "b1", name: "a b.pdf", type: "application/pdf", size: 7), to: file)
        XCTAssertEqual("PDFDATA", try String(contentsOf: file, encoding: .utf8))
        let req = http.seen.last!
        XCTAssertTrue(req.url.absoluteString.contains("/dl/acc1/b1/a%20b.pdf?accept=application%2Fpdf"), req.url.absoluteString)
        XCTAssertEqual("Bearer tok1", req.headers["Authorization"])
        XCTAssertEqual(JmapClient.maxDownloadBytes, req.maxBytes)
    }

    func test_fehlgeschlagenerDownloadHinterlaesstKeineDatei() async {
        http.on("/dl/acc1/b1/x") { _ in HTTPResponse(status: 404) }
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("openmail-test-\(UUID().uuidString)")
        _ = await assertThrows(ServerError.self) { try await self.client().download(Attachment(blobId: "b1", name: "x", type: "text/plain", size: 1), to: file) }
        XCTAssertFalse(FileManager.default.fileExists(atPath: file.path))
    }

    func test_zuGrosserAnhangWirdAbgelehnt() async {
        http.on("/dl/acc1/b1/x") { _ in HTTPResponse(status: 200, body: Data(count: JmapClient.maxDownloadBytes + 1)) }
        let e = await assertThrows(ServerError.self) { _ = try await self.client().download(Attachment(blobId: "b1", name: "x", type: "text/plain", size: 1)) }
        XCTAssertEqual("Anhang zu groß", e?.message)
    }
}
