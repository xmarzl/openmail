import XCTest
@testable import OpenMailKern
import OpenMailDemo

/// Der ganze Weg gegen den Schein-Server: anmelden, lesen, markieren, löschen, wiederherstellen, senden, sperren.
/// Derselbe Schein-Server speist den Demo-Modus der App und die Bildschirmfotos.
final class DemoServerTests: XCTestCase {
    private let policy = ServerPolicy(allowCleartext: false)

    private func login(_ server: DemoServer, store: MemorySecretStore) async throws -> JmapClient {
        let oauth = OAuthClient(http: server, policy: policy) { _ in }
        let config = try LoginConfig.resolve(mail: "mail.example.test", issuer: "", clientId: "", policy: policy)
        let setup = try await oauth.prepare(issuer: config.issuerURL, fixedClientId: config.clientId, clientName: "OpenMail iOS")
        let code = try await oauth.startDevice(setup.endpoints, clientId: setup.clientId, scope: setup.scope)
        XCTAssertEqual("WDJB-MJHT", code.userCode)
        let tokens = try await oauth.awaitDevice(setup.endpoints, clientId: setup.clientId, code: code)
        store.save(StoredSession(serverUrl: config.mailURL.absoluteString, issuerUrl: config.issuerURL.absoluteString, clientId: setup.clientId,
                                 accessToken: tokens.access, refreshToken: tokens.refresh))
        let source = SessionTokenSource(store: store, oauth: oauth, issuer: config.issuerURL)
        return JmapClient(http: server, base: config.mailURL, tokens: source, policy: policy)
    }

    func test_anmeldenLesenMarkierenLoeschenWiederherstellen() async throws {
        let server = DemoServer.withSampleData()
        server.pendingPolls = 2
        let store = MemorySecretStore()
        let client = try await login(server, store: store)
        XCTAssertEqual(["OpenMail iOS"], server.registeredNames)
        XCTAssertEqual(OAuthClient.mailScope, OAuthClient.chooseScope([OAuthClient.mailScope]))

        let session = try await client.session()
        XCTAssertEqual("alice@example.test", session.username)
        XCTAssertEqual(["a1", "a2"], session.accounts.map { $0.id })

        let boxes = sortMailboxes(try await client.mailboxes())
        XCTAssertEqual(["Posteingang", "Entwürfe", "Gesendet", "Archiv", "Spam", "Papierkorb", "Kunden"], boxes.map(roleName))
        XCTAssertEqual(2, boxes[0].unread)

        let page = try await client.emails(mailboxId: "inbox")
        XCTAssertEqual(6, page.total)
        XCTAssertEqual(["m1", "m2", "m3", "m4", "m5", "m6"], page.items.map { $0.id })
        XCTAssertTrue(page.items[0].hasAttachment)

        let detail = try await client.email(id: "m2")
        XCTAssertNil(detail.html)
        let segments = segmentBody(parseMailText(detail.text ?? ""))
        XCTAssertEqual(2, segments.count)
        XCTAssertTrue(segments[0].blocks.flatMap { $0.links }.contains { $0.url == "https://workshop.example.test/ablauf" })
        let html = try await client.email(id: "m3")
        XCTAssertNil(html.text)
        XCTAssertEqual(.html, chooseBodyView(text: html.text, html: html.html))

        try await client.setSeen(id: "m2", seen: true)
        let unread = try await client.unreadByAccount(session.accounts)
        XCTAssertEqual(["a1": 1, "a2": 1], unread)
        let scan = try await client.scanUnread(session.accounts)
        XCTAssertEqual(["m1", "t1"], scan.mails.map { $0.mail.id })

        let victim = page.items[0]
        try await client.trashOrDestroy([victim], trashId: "trash")
        let afterDelete = try await client.emails(mailboxId: "inbox")
        XCTAssertEqual(5, afterDelete.total)
        try await client.restore([victim])
        let afterRestore = try await client.emails(mailboxId: "inbox")
        XCTAssertEqual(6, afterRestore.total)

        // Im Papierkorb wird endgültig gelöscht.
        let trash = try await client.emails(mailboxId: "trash")
        try await client.trashOrDestroy(trash.items, trashId: "trash")
        XCTAssertFalse(server.mailsOf("a1").contains { $0.id == "m7" })

        let data = try await client.download(try await client.email(id: "m1").attachments[0])
        XCTAssertEqual(48_213, data.count)
        let quota = try await client.quota()
        XCTAssertEqual("1,2 GB belegt von 10 GB", formatQuota(quota).text)
    }

    func test_sendenLegtDieMailInGesendet() async throws {
        let server = DemoServer.withSampleData()
        let client = try await login(server, store: MemorySecretStore())
        let original = try await client.email(id: "m2")
        var reply = buildReply(original, me: "alice@example.test", all: true)
        reply.body = "Passt." + reply.body
        try await client.send(reply)
        XCTAssertEqual(1, server.sent.count)
        let sent = try await client.emails(mailboxId: "sent")
        XCTAssertEqual(["Re: Termin am Donnerstag"], sent.items.map { $0.subject })
        let drafts = try await client.emails(mailboxId: "drafts")
        XCTAssertEqual(0, drafts.total)
    }

    func test_abgelaufenesTokenWirdStillErneuertUndSperreLoeschtDieAnmeldung() async throws {
        let server = DemoServer.withSampleData()
        let store = MemorySecretStore()
        let client = try await login(server, store: store)
        let first = store.load()?.refreshToken
        server.expireAccessTokens()
        _ = try await client.mailboxes()
        XCTAssertNotEqual(first, store.load()?.refreshToken)

        server.revoked = true
        do {
            _ = try await client.mailboxes()
            XCTFail("kein Fehler")
        } catch {
            XCTAssertTrue(error is SessionRevokedError)
        }
        XCTAssertNil(store.load())
    }

    func test_fertigeSitzungFuerBildschirmfotos() async throws {
        let server = DemoServer.withSampleData()
        let store = MemorySecretStore(server.issueSession())
        let source = SessionTokenSource(store: store, oauth: OAuthClient(http: server, policy: policy), issuer: DemoServer.base)
        let client = JmapClient(http: server, base: DemoServer.base, tokens: source, policy: policy)
        await client.setActiveAccount("a2")
        let page = try await client.emails(mailboxId: "inbox")
        XCTAssertEqual(["t1", "t2"], page.items.map { $0.id })
        XCTAssertFalse(server.paths.contains("/auth/token"))
    }
}
