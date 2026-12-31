import XCTest
@testable import OpenMailKern

/// Sammelaktionen, konten-übergreifende Abfragen und Speicheranzeige des JmapClient (Schein-Transport).
final class JmapBulkTests: XCTestCase {
    private var http: FakeTransport!
    private var requests: Box<[(String, [String: Any])]>!
    private let b = FakeTransport.base.absoluteString

    private let a1 = JmapAccount(id: "acc1", name: "alice@example.test", isPersonal: true, isReadOnly: false)
    private let a2 = JmapAccount(id: "acc2", name: "info@example.test", isPersonal: false, isReadOnly: false)
    private let a3 = JmapAccount(id: "acc3", name: "team@example.test", isPersonal: false, isReadOnly: false)

    override func setUp() {
        http = FakeTransport()
        requests = Box([])
        session()
    }

    private func client() -> JmapClient {
        JmapClient(http: http, base: FakeTransport.base, tokens: FixedTokens(), policy: cleartextPolicy)
    }

    private func session(_ capabilities: String = "\"urn:ietf:params:jmap:core\":{}") {
        let b = self.b
        http.on("/.well-known/jmap") { _ in
            HTTPResponse(json: "{\"capabilities\":{\(capabilities)},\"apiUrl\":\"\(b)jmap\",\"downloadUrl\":\"\(b)d\",\"uploadUrl\":\"\(b)u\",\"username\":\"alice@example.test\",\"primaryAccounts\":{\"urn:ietf:params:jmap:mail\":\"acc1\"}}")
        }
    }

    /// Antwortet auf /jmap mit `respond` und zeichnet die Methodenaufrufe auf.
    private func api(_ respond: @escaping ([(String, [String: Any])]) -> String) {
        let requests = self.requests!
        http.on("/jmap") { r in
            let calls = methodCalls(r)
            requests.update { $0 += calls }
            return HTTPResponse(json: "{\"methodResponses\":[\(respond(calls))]}")
        }
    }

    private func mail(_ id: String, _ at: String, boxes: String) -> String {
        "{\"id\":\"\(id)\",\"subject\":\"S \(id)\",\"from\":[{\"name\":\"Bob\",\"email\":\"bob@example.test\"}],\"receivedAt\":\"\(at)\",\"preview\":\"p\",\"keywords\":{},\"hasAttachment\":false,\"mailboxIds\":{\(boxes)}}"
    }

    // --- unreadByAccount ---

    func test_unreadByAccountFragtAlleKontenInEinerAnfrageUndLiestDenPosteingang() async throws {
        api { _ in
            "[\"Mailbox/get\",{\"list\":[{\"id\":\"x\",\"role\":\"sent\",\"unreadEmails\":9},{\"id\":\"in1\",\"role\":\"inbox\",\"unreadEmails\":3}]},\"c0\"],[\"Mailbox/get\",{\"list\":[{\"id\":\"in2\",\"role\":\"inbox\",\"unreadEmails\":0}]},\"c1\"]"
        }
        let r = try await client().unreadByAccount([a1, a2])
        XCTAssertEqual(["acc1": 3, "acc2": 0], r)
        XCTAssertEqual(1, http.count("/jmap"))
        XCTAssertEqual(["acc1", "acc2"], requests.value.map { $0.1["accountId"] as? String ?? "" })
        XCTAssertEqual("Mailbox/get", requests.value[0].0)
        let props = requests.value[0].1["properties"] as? [String] ?? []
        XCTAssertTrue(props.contains("role") && props.contains("unreadEmails"))
    }

    func test_kontoMitFehlerFehltImErgebnis() async throws {
        api { _ in "[\"Mailbox/get\",{\"list\":[{\"id\":\"in1\",\"role\":\"inbox\",\"unreadEmails\":2}]},\"c0\"],[\"error\",{\"type\":\"forbidden\"},\"c1\"]" }
        let r = try await client().unreadByAccount([a1, a2])
        XCTAssertEqual(["acc1": 2], r)
    }

    func test_kontoOhnePosteingangFehltImErgebnis() async throws {
        api { _ in "[\"Mailbox/get\",{\"list\":[{\"id\":\"x\",\"role\":\"sent\",\"unreadEmails\":1}]},\"c0\"]" }
        let r = try await client().unreadByAccount([a1])
        XCTAssertTrue(r.isEmpty)
    }

    func test_maxCallsInRequestTeiltDieAnfragenInBloecke() async throws {
        session("\"urn:ietf:params:jmap:core\":{\"maxCallsInRequest\":2}")
        let sizes = Box<[Int]>([])
        http.on("/jmap") { r in
            let calls = methodCalls(r)
            sizes.update { $0.append(calls.count) }
            let parts = calls.enumerated().map { i, c in
                "[\"Mailbox/get\",{\"list\":[{\"id\":\"in-\(c.1["accountId"] as? String ?? "")\",\"role\":\"inbox\",\"unreadEmails\":\(i + 1)}]},\"c\(i)\"]"
            }
            return HTTPResponse(json: "{\"methodResponses\":[\(parts.joined(separator: ","))]}")
        }
        let r = try await client().unreadByAccount([a1, a2, a3])
        XCTAssertEqual([2, 1], sizes.value)
        XCTAssertEqual(["acc1", "acc2", "acc3"], Set(r.keys))
        XCTAssertEqual(1, r["acc3"])
    }

    // --- unreadMails ---

    private func unreadApi(secondFails: Bool = false) {
        let m1 = mail("m1", "2026-12-14T10:00:00Z", boxes: "\"in1\":true")
        let m2 = mail("m2", "2026-12-14T11:00:00.500Z", boxes: "\"in1\":true")
        let m3 = mail("m3", "2026-12-14T12:00:00Z", boxes: "\"in2\":true")
        api { calls in
            if calls[0].0 == "Mailbox/get" {
                return "[\"Mailbox/get\",{\"list\":[{\"id\":\"in1\",\"role\":\"inbox\",\"unreadEmails\":2}]},\"c0\"],[\"Mailbox/get\",{\"list\":[{\"id\":\"in2\",\"role\":\"inbox\",\"unreadEmails\":1}]},\"c1\"]"
            }
            let acc2 = secondFails ? "[\"error\",{\"type\":\"serverFail\"},\"c2\"],[\"error\",{\"type\":\"invalidResultReference\"},\"c3\"]"
                : "[\"Email/query\",{\"ids\":[\"m3\"]},\"c2\"],[\"Email/get\",{\"list\":[\(m3)]},\"c3\"]"
            return "[\"Email/query\",{\"ids\":[\"m1\",\"m2\"]},\"c0\"],[\"Email/get\",{\"list\":[\(m1),\(m2)]},\"c1\"],\(acc2)"
        }
    }

    func test_unreadMailsHoltErstDiePosteingaengeUndDannJeKontoAbfrageMitRueckverweis() async throws {
        unreadApi()
        let mails = try await client().unreadMails([a1, a2], perAccount: 7)
        let r = requests.value
        XCTAssertEqual(["Mailbox/get", "Mailbox/get", "Email/query", "Email/get", "Email/query", "Email/get"], r.map { $0.0 })
        let q = r[2].1
        XCTAssertEqual("acc1", q["accountId"] as? String)
        XCTAssertEqual("{\"inMailbox\":\"in1\",\"notKeyword\":\"$seen\"}", compact(q["filter"]))
        XCTAssertEqual(7, q["limit"] as? Int)
        XCTAssertEqual("[{\"isAscending\":false,\"property\":\"receivedAt\"}]", compact(q["sort"]))
        // Rückverweis des Kontos 2 zeigt auf dessen eigene Abfrage (c2), nicht auf die des ersten.
        XCTAssertEqual("c2", (r[5].1["#ids"] as? [String: Any])?["resultOf"] as? String)
        XCTAssertEqual("acc2", r[4].1["accountId"] as? String)
        // Gesamt nach Empfangszeit absteigend (auch mit Sekundenbruchteilen).
        XCTAssertEqual(["m3", "m2", "m1"], mails.map { $0.mail.id })
        XCTAssertEqual(["acc2", "acc1", "acc1"], mails.map { $0.accountId })
        XCTAssertEqual("info@example.test", mails[0].accountName)
        XCTAssertFalse(mails.contains { $0.mail.seen })
    }

    func test_scanUnreadTrenntLeeresKontoVonFehlerhaftemKonto() async throws {
        unreadApi(secondFails: true)
        let scan = try await client().scanUnread([a1, a2])
        XCTAssertEqual(["m2", "m1"], scan.mails.map { $0.mail.id })
        XCTAssertEqual(["acc1"], scan.checked)
    }

    func test_unreadMailsOhneKontenSendetNichts() async throws {
        let mails = try await client().unreadMails([])
        XCTAssertTrue(mails.isEmpty)
        XCTAssertTrue(http.seen.isEmpty)
    }

    // --- Sammelaktionen ---

    func test_sammelMarkierenSendetEinEmailSetFuerAlleMails() async throws {
        api { _ in "[\"Email/set\",{\"updated\":{\"e1\":null,\"e2\":null,\"e3\":null}},\"c0\"]" }
        try await client().setSeen(ids: ["e1", "e2", "e3", "e2"], seen: true)
        XCTAssertEqual(1, requests.value.count)
        XCTAssertEqual("{\"e1\":{\"keywords/$seen\":true},\"e2\":{\"keywords/$seen\":true},\"e3\":{\"keywords/$seen\":true}}", compact(requests.value[0].1["update"]))
    }

    func test_sammelMarkierenAlsUngelesenSetztNull() async throws {
        api { _ in "[\"Email/set\",{\"updated\":{\"e1\":null}},\"c0\"]" }
        try await client().setSeen(ids: ["e1"], seen: false)
        XCTAssertEqual("{\"e1\":{\"keywords/$seen\":null}}", compact(requests.value[0].1["update"]))
    }

    func test_sammelMarkierenMitLeererListeSendetNichts() async throws {
        try await client().setSeen(ids: [], seen: true)
        XCTAssertTrue(http.seen.isEmpty)
    }

    func test_sammelMarkierenMeldetTeilfehlerMitAnzahlUndTyp() async {
        api { _ in "[\"Email/set\",{\"updated\":{\"e1\":null},\"notUpdated\":{\"e2\":{\"type\":\"notFound\"},\"e3\":{\"type\":\"forbidden\"}}},\"c0\"]" }
        let e = await assertThrows(ServerError.self) { try await self.client().setSeen(ids: ["e1", "e2", "e3"], seen: true) }
        XCTAssertEqual("2 von 3 Nachrichten abgelehnt (forbidden, notFound)", e?.message)
    }

    func test_sammelaktionTeiltNachMaxObjectsInSet() async throws {
        session("\"urn:ietf:params:jmap:core\":{\"maxObjectsInSet\":2}")
        api { calls in
            let upd = (calls[0].1["update"] as? [String: Any] ?? [:]).keys.sorted()
            return "[\"Email/set\",{\"updated\":{\(upd.map { "\"\($0)\":null" }.joined(separator: ","))}},\"c0\"]"
        }
        try await client().setSeen(ids: ["e1", "e2", "e3"], seen: true)
        XCTAssertEqual(2, requests.value.count)
    }

    private func summary(_ id: String, _ boxes: String...) -> EmailSummary {
        EmailSummary(id: id, subject: "S", from: [], receivedAt: "2026-12-14T10:00:00Z", preview: "", seen: true, hasAttachment: false, mailboxIds: Set(boxes))
    }

    func test_trashOrDestroyVerschiebtUndLoeschtInEinemEmailSet() async throws {
        api { _ in "[\"Email/set\",{\"updated\":{\"a\":null},\"destroyed\":[\"b\"]},\"c0\"]" }
        try await client().trashOrDestroy([summary("a", "in"), summary("b", "trash")], trashId: "trash")
        XCTAssertEqual(1, requests.value.count)
        let args = requests.value[0].1
        XCTAssertEqual("{\"a\":{\"mailboxIds\":{\"trash\":true}}}", compact(args["update"]))
        XCTAssertEqual("[\"b\"]", compact(args["destroy"]))
    }

    func test_trashOrDestroyOhnePapierkorbLoeschtAllesEndgueltig() async throws {
        api { _ in "[\"Email/set\",{\"destroyed\":[\"a\",\"b\"]},\"c0\"]" }
        try await client().trashOrDestroy([summary("a", "in"), summary("b", "x")], trashId: nil)
        let args = requests.value[0].1
        XCTAssertNil(args["update"])
        XCTAssertEqual("[\"a\",\"b\"]", compact(args["destroy"]))
    }

    func test_trashOrDestroyMeldetTeilfehlerMitAnzahlUndTyp() async {
        api { _ in "[\"Email/set\",{\"updated\":{\"a\":null},\"notUpdated\":{\"c\":{\"type\":\"notFound\"}},\"notDestroyed\":{\"b\":{\"type\":\"forbidden\"}}},\"c0\"]" }
        let e = await assertThrows(ServerError.self) {
            try await self.client().trashOrDestroy([self.summary("a", "in"), self.summary("b", "trash"), self.summary("c", "in")], trashId: "trash")
        }
        XCTAssertEqual("2 von 3 Nachrichten abgelehnt (forbidden, notFound)", e?.message)
    }

    func test_restoreSetztDieUrspruenglichenPostfaecherZurueck() async throws {
        api { _ in "[\"Email/set\",{\"updated\":{\"a\":null,\"b\":null}},\"c0\"]" }
        try await client().restore([summary("a", "in"), summary("b", "in", "label")])
        XCTAssertEqual(1, requests.value.count)
        XCTAssertEqual("{\"a\":{\"mailboxIds\":{\"in\":true}},\"b\":{\"mailboxIds\":{\"in\":true,\"label\":true}}}", compact(requests.value[0].1["update"]))
    }

    func test_restoreEinerGeloeschtenMailWirftServerError() async {
        api { _ in "[\"Email/set\",{\"notUpdated\":{\"a\":{\"type\":\"notFound\"}}},\"c0\"]" }
        let e = await assertThrows(ServerError.self) { try await self.client().restore([self.summary("a", "in")]) }
        XCTAssertEqual("1 von 1 Nachrichten abgelehnt (notFound)", e?.message)
    }

    // --- Speicheranzeige ---

    private let quotaCap = "\"urn:ietf:params:jmap:core\":{},\"urn:ietf:params:jmap:quota\":{}"

    func test_quotaOhneCapabilityIstNilUndSendetNichts() async throws {
        let q = try await client().quota()
        XCTAssertNil(q)
        XCTAssertEqual(0, http.count("/jmap"))
    }

    func test_quotaNimmtDenEintragOctetsFuerDasKonto() async throws {
        session(quotaCap)
        api { _ in
            "[\"Quota/get\",{\"list\":[{\"id\":\"q1\",\"resourceType\":\"count\",\"used\":5,\"hardLimit\":100,\"scope\":\"account\"},{\"id\":\"q2\",\"resourceType\":\"octets\",\"used\":1000,\"hardLimit\":5000,\"softLimit\":4000,\"scope\":\"global\"},{\"id\":\"q3\",\"resourceType\":\"octets\",\"used\":1234,\"hardLimit\":5000,\"softLimit\":4000,\"scope\":\"account\"}]},\"c0\"]"
        }
        let q = try await client().quota()
        XCTAssertEqual(QuotaInfo(usedBytes: 1234, limitBytes: 5000), q)
        XCTAssertEqual("Quota/get", requests.value[0].0)
        XCTAssertEqual("acc1", requests.value[0].1["accountId"] as? String)
    }

    func test_quotaNimmtSoftLimitWennKeinHardLimitDaIstUndNilBeiUnbegrenzt() async throws {
        session(quotaCap)
        api { _ in "[\"Quota/get\",{\"list\":[{\"id\":\"q\",\"resourceType\":\"octets\",\"used\":10,\"softLimit\":99,\"scope\":\"account\"}]},\"c0\"]" }
        let a = try await client().quota()
        XCTAssertEqual(QuotaInfo(usedBytes: 10, limitBytes: 99), a)
        api { _ in "[\"Quota/get\",{\"list\":[{\"id\":\"q\",\"resourceType\":\"octets\",\"used\":10,\"scope\":\"account\"}]},\"c0\"]" }
        let b = try await client().quota()
        XCTAssertEqual(QuotaInfo(usedBytes: 10, limitBytes: nil), b)
    }

    func test_quotaOhnePassendenTypOderBeiMethodenfehlerIstNil() async throws {
        session(quotaCap)
        api { _ in "[\"Quota/get\",{\"list\":[{\"id\":\"q\",\"resourceType\":\"count\",\"used\":1,\"scope\":\"account\"}]},\"c0\"]" }
        let a = try await client().quota()
        XCTAssertNil(a)
        api { _ in "[\"error\",{\"type\":\"unknownMethod\"},\"c0\"]" }
        let b = try await client().quota()
        XCTAssertNil(b)
    }
}
