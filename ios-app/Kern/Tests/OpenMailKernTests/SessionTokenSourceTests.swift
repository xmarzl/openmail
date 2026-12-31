import XCTest
@testable import OpenMailKern

final class SessionTokenSourceTests: XCTestCase {
    private var http: FakeTransport!
    private var store: MemorySecretStore!
    private var source: SessionTokenSource!
    private var revoked: Box<Int>!

    override func setUp() {
        http = FakeTransport()
        http.discovery()
        let b = FakeTransport.base.absoluteString
        store = MemorySecretStore(StoredSession(serverUrl: b, issuerUrl: b, clientId: "cid", accessToken: "A1", refreshToken: "R1"))
        let r = Box(0)
        revoked = r
        source = SessionTokenSource(store: store, oauth: OAuthClient(http: http, policy: cleartextPolicy) { _ in }, issuer: FakeTransport.base) { r.update { $0 += 1 } }
    }

    private func rotate() {
        http.on("/auth/token") { _ in HTTPResponse(json: "{\"access_token\":\"A2\",\"refresh_token\":\"R2\"}") }
    }

    func test_gueltigesAccessTokenWirdOhneNetzGeliefert() async throws {
        let t = try await source.token(stale: nil)
        XCTAssertEqual("A1", t)
        XCTAssertTrue(http.seen.isEmpty)
    }

    func test_abgelehntesTokenWirdErneuertUndDasNeueRefreshTokenGespeichert() async throws {
        rotate()
        let t = try await source.token(stale: "A1")
        XCTAssertEqual("A2", t)
        XCTAssertEqual("A2", store.load()?.accessToken)
        XCTAssertEqual("R2", store.load()?.refreshToken)
    }

    func test_ohneNeuesRefreshTokenBleibtDasAlteErhalten() async throws {
        http.on("/auth/token") { _ in HTTPResponse(json: "{\"access_token\":\"A2\"}") }
        _ = try await source.token(stale: "A1")
        XCTAssertEqual("R1", store.load()?.refreshToken)
    }

    func test_zweiGleichzeitigeErneuerungenSendenDasRefreshTokenNurEinmal() async throws {
        rotate()
        async let a = source.token(stale: "A1")
        async let b = source.token(stale: "A1")
        let results = try await [a, b]
        XCTAssertEqual(["A2", "A2"], results)
        XCTAssertEqual(1, http.count("/auth/token"))
    }

    func test_vieleGleichzeitigeErneuerungenSendenDasRefreshTokenNurEinmal() async throws {
        rotate()
        let src = source!
        let results = try await withThrowingTaskGroup(of: String.self) { group -> [String] in
            for _ in 0..<20 { group.addTask { try await src.token(stale: "A1") } }
            var out: [String] = []
            for try await r in group { out.append(r) }
            return out
        }
        XCTAssertEqual(Array(repeating: "A2", count: 20), results)
        XCTAssertEqual(1, http.count("/auth/token"))
    }

    func test_abgelehntesRefreshTokenLoeschtLokalAllesUndMeldetRevoked() async {
        http.on("/auth/token") { _ in HTTPResponse(status: 400, json: "{\"error\":\"invalid_grant\"}") }
        _ = await assertThrows(SessionRevokedError.self) { _ = try await self.source.token(stale: "A1") }
        XCTAssertNil(store.load())
        XCTAssertEqual(1, store.clears)
        XCTAssertEqual(1, revoked.value)
    }

    func test_serverfehlerBeimErneuernLoeschtNichts() async {
        http.on("/auth/token") { _ in HTTPResponse(status: 503, json: "{}") }
        _ = await assertThrows(ServerError.self) { _ = try await self.source.token(stale: "A1") }
        XCTAssertEqual("R1", store.load()?.refreshToken)
        XCTAssertEqual(0, revoked.value)
    }

    func test_ohneGespeicherteSitzungIstDieAnmeldungUngueltig() async {
        store.clear()
        _ = await assertThrows(SessionRevokedError.self) { _ = try await self.source.token(stale: nil) }
    }

    func test_zweiInstanzenAufDemselbenSpeicherErneuernNurEinmal() async throws {
        rotate()
        let other = SessionTokenSource(store: store, oauth: OAuthClient(http: http, policy: cleartextPolicy) { _ in }, issuer: FakeTransport.base)
        async let a = source.token(stale: "A1")
        async let b = other.token(stale: "A1")
        let results = try await [a, b]
        XCTAssertEqual(["A2", "A2"], results)
        XCTAssertEqual(1, http.count("/auth/token"))
    }
}
