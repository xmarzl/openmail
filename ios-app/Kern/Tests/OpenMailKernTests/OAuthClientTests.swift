import XCTest
@testable import OpenMailKern

final class OAuthClientTests: XCTestCase {
    private var http: FakeTransport!
    private var pauses: Box<[Int]>!
    private var oauth: OAuthClient!

    override func setUp() {
        http = FakeTransport()
        http.discovery()
        let p = Box<[Int]>([])
        pauses = p
        oauth = OAuthClient(http: http, policy: cleartextPolicy) { ms in p.update { $0.append(ms) } }
    }

    private func endpoints() async throws -> OAuthEndpoints {
        try await oauth.discover(issuer: FakeTransport.base)
    }

    private func device(_ json: String) {
        http.on("/auth/device") { _ in HTTPResponse(json: json) }
    }

    func test_discoveryLiefertDieDreiEndpunkte() async throws {
        let ep = try await endpoints()
        XCTAssertEqual("/auth/token", ep.token.path)
        XCTAssertEqual("/auth/device", ep.device.path)
        XCTAssertEqual("/auth/register", ep.registration?.path)
    }

    func test_discoveryLehntFehlendesFeldAb() async {
        http.on("/.well-known/oauth-authorization-server") { _ in HTTPResponse(json: "{\"token_endpoint\":\"http://127.0.0.1/x\"}") }
        _ = await assertThrows(ServerError.self) { _ = try await self.endpoints() }
    }

    func test_discoveryFaelltAufOpenIDConnectZurueck() async throws {
        let b = FakeTransport.base.absoluteString
        http.on("/.well-known/oauth-authorization-server") { _ in HTTPResponse(status: 404) }
        http.on("/.well-known/openid-configuration") { _ in
            HTTPResponse(json: "{\"device_authorization_endpoint\":\"\(b)d\",\"token_endpoint\":\"\(b)t\",\"scopes_supported\":[\"openid\",\"offline_access\"]}")
        }
        let ep = try await endpoints()
        XCTAssertNil(ep.registration)
        XCTAssertEqual("openid offline_access", OAuthClient.chooseScope(ep.scopes))
        let e = await assertThrows(ServerError.self) { _ = try await self.oauth.prepare(issuer: FakeTransport.base, fixedClientId: " ", clientName: "x") }
        XCTAssertTrue(e?.message.contains("Client-ID") == true)
        let setup = try await oauth.prepare(issuer: FakeTransport.base, fixedClientId: "fest", clientName: "x")
        XCTAssertEqual("fest", setup.clientId)
    }

    func test_fremderIssuerWirdAbgelehnt() async {
        // Ohne Klartext-Ausnahme (wie auf dem Gerät) muss der gemeldete Issuer zur Eingabe passen.
        let strict = OAuthClient(http: http, policy: releasePolicy)
        http.on("/.well-known/oauth-authorization-server") { _ in
            HTTPResponse(json: "{\"issuer\":\"https://boese.example.test\",\"device_authorization_endpoint\":\"https://boese.example.test/d\",\"token_endpoint\":\"https://boese.example.test/t\"}")
        }
        let e = await assertThrows(ServerError.self) { _ = try await strict.discover(issuer: URL(string: "https://mail.example.test/")!) }
        XCTAssertEqual("Der Anmeldeserver meldet eine andere Adresse als eingegeben", e?.message)
        XCTAssertTrue(OAuthClient.issuerMatches(reported: "https://mail.example.test", expected: "https://mail.example.test/"))
        XCTAssertTrue(OAuthClient.issuerMatches(reported: nil, expected: "https://mail.example.test/"))
    }

    func test_scopeWahl() {
        XCTAssertEqual(OAuthClient.mailScope, OAuthClient.chooseScope([OAuthClient.mailScope, "openid"]))
        XCTAssertEqual("openid profile email offline_access", OAuthClient.chooseScope(nil))
        XCTAssertEqual("openid profile email offline_access", OAuthClient.chooseScope(["anderes"]))
    }

    func test_registrierungSendetOeffentlichenClientUndLiefertClientId() async throws {
        http.on("/auth/register") { _ in HTTPResponse(status: 201, json: "{\"client_id\":\"abc\"}") }
        let id = try await oauth.register(try await endpoints(), clientName: "OpenMail iOS")
        XCTAssertEqual("abc", id)
        let body = (try JSONSerialization.jsonObject(with: http.last("/auth/register")!.body!)) as! [String: Any]
        XCTAssertEqual("none", body["token_endpoint_auth_method"] as? String)
        XCTAssertEqual("OpenMail iOS", body["client_name"] as? String)
        XCTAssertTrue((body["grant_types"] as? [String])?.contains(OAuthClient.deviceGrant) == true)
    }

    func test_deviceFlowWartetBeiPendingUndLiefertDannTokens() async throws {
        device("{\"device_code\":\"dc\",\"user_code\":\"ABCD-1234\",\"verification_uri\":\"http://x/verify\",\"interval\":2,\"expires_in\":600}")
        let polls = Box(0)
        http.on("/auth/token") { _ in
            polls.update { $0 += 1 }
            return polls.value < 3 ? HTTPResponse(status: 400, json: "{\"error\":\"authorization_pending\"}") : HTTPResponse(json: "{\"access_token\":\"A\",\"refresh_token\":\"R\"}")
        }
        let ep = try await endpoints()
        let code = try await oauth.startDevice(ep, clientId: "cid", scope: "scope")
        XCTAssertEqual("ABCD-1234", code.userCode)
        let t = try await oauth.awaitDevice(ep, clientId: "cid", code: code)
        XCTAssertEqual(Tokens(access: "A", refresh: "R"), t)
        XCTAssertEqual([2000, 2000, 2000], pauses.value)
        let form = http.last("/auth/token")!.bodyText
        XCTAssertTrue(form.contains("device_code=dc"))
        XCTAssertTrue(form.contains("client_id=cid"))
        XCTAssertTrue(form.contains("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Adevice_code"))
    }

    func test_slowDownVerlaengertDenAbstandUm5Sekunden() async throws {
        device("{\"device_code\":\"dc\",\"user_code\":\"U\",\"verification_uri\":\"http://x\",\"interval\":1,\"expires_in\":600}")
        let polls = Box(0)
        http.on("/auth/token") { _ in
            polls.update { $0 += 1 }
            return polls.value == 1 ? HTTPResponse(status: 400, json: "{\"error\":\"slow_down\"}") : HTTPResponse(json: "{\"access_token\":\"A\"}")
        }
        let ep = try await endpoints()
        _ = try await oauth.awaitDevice(ep, clientId: "cid", code: try await oauth.startDevice(ep, clientId: "cid", scope: "scope"))
        XCTAssertEqual([1000, 6000], pauses.value)
    }

    func test_http429BeimAbfragenVerlaengertDenAbstandStattAbzubrechen() async throws {
        device("{\"device_code\":\"dc\",\"user_code\":\"U\",\"verification_uri\":\"http://x\",\"interval\":1,\"expires_in\":600}")
        let polls = Box(0)
        http.on("/auth/token") { _ in
            polls.update { $0 += 1 }
            return polls.value == 1 ? HTTPResponse(status: 429, json: "{}") : HTTPResponse(json: "{\"access_token\":\"A\"}")
        }
        let ep = try await endpoints()
        let t = try await oauth.awaitDevice(ep, clientId: "cid", code: try await oauth.startDevice(ep, clientId: "cid", scope: "scope"))
        XCTAssertEqual(Tokens(access: "A", refresh: nil), t)
        XCTAssertEqual([1000, 6000], pauses.value)
    }

    func test_abgelehnteAnmeldungWirftLoginFailed() async throws {
        device("{\"device_code\":\"dc\",\"user_code\":\"U\",\"verification_uri\":\"http://x\"}")
        http.on("/auth/token") { _ in HTTPResponse(status: 400, json: "{\"error\":\"access_denied\"}") }
        let ep = try await endpoints()
        let code = try await oauth.startDevice(ep, clientId: "cid", scope: "scope")
        XCTAssertEqual(5, code.intervalSeconds)
        XCTAssertEqual(600, code.expiresInSeconds)
        let e = await assertThrows(LoginFailedError.self) { _ = try await self.oauth.awaitDevice(ep, clientId: "cid", code: code) }
        XCTAssertEqual("Anmeldung abgelehnt", e?.message)
    }

    func test_abgelaufenerCodeWirftLoginFailed() async throws {
        device("{\"device_code\":\"dc\",\"user_code\":\"U\",\"verification_uri\":\"http://x\",\"interval\":5,\"expires_in\":10}")
        http.on("/auth/token") { _ in HTTPResponse(status: 400, json: "{\"error\":\"authorization_pending\"}") }
        let ep = try await endpoints()
        let code = try await oauth.startDevice(ep, clientId: "cid", scope: "scope")
        _ = await assertThrows(LoginFailedError.self) { _ = try await self.oauth.awaitDevice(ep, clientId: "cid", code: code) }
        XCTAssertEqual(2, pauses.value.count)
    }

    func test_refreshLiefertNeueTokensMitRotation() async throws {
        http.on("/auth/token") { _ in HTTPResponse(json: "{\"access_token\":\"A2\",\"refresh_token\":\"R2\"}") }
        let t = try await oauth.refresh(try await endpoints(), clientId: "cid", refreshToken: "R1")
        XCTAssertEqual(Tokens(access: "A2", refresh: "R2"), t)
        let form = http.last("/auth/token")!.bodyText
        XCTAssertTrue(form.contains("grant_type=refresh_token"))
        XCTAssertTrue(form.contains("refresh_token=R1"))
    }

    func test_refreshMit400Oder401HeisstAnmeldungGesperrt() async throws {
        let ep = try await endpoints()
        for code in [400, 401] {
            http.on("/auth/token") { _ in HTTPResponse(status: code, json: "{\"error\":\"invalid_grant\"}") }
            _ = await assertThrows(SessionRevokedError.self) { _ = try await self.oauth.refresh(ep, clientId: "cid", refreshToken: "R1") }
        }
    }

    func test_refreshMit500IstKeinSperrSignal() async throws {
        http.on("/auth/token") { _ in HTTPResponse(status: 500, json: "{}") }
        let ep = try await endpoints()
        _ = await assertThrows(ServerError.self) { _ = try await self.oauth.refresh(ep, clientId: "cid", refreshToken: "R1") }
    }

    func test_tokensUndGeraeteCodeErscheinenNichtInTexten() {
        let t = Tokens(access: "geheim", refresh: "geheim2")
        XCTAssertEqual("Tokens(***)", "\(t)")
        XCTAssertFalse(String(reflecting: t).contains("geheim"))
        var dumped = ""
        dump(t, to: &dumped)
        XCTAssertFalse(dumped.contains("geheim"))
        let code = DeviceCode(deviceCode: "geheim", userCode: "U", verificationUri: "v", verificationUriComplete: nil, intervalSeconds: 5, expiresInSeconds: 600)
        XCTAssertFalse("\(code)".contains("geheim"))
        let s = StoredSession(serverUrl: "s", issuerUrl: "i", clientId: "c", accessToken: "geheim", refreshToken: "geheim2")
        XCTAssertFalse("\(s)".contains("geheim"))
        XCTAssertFalse(String(reflecting: s).contains("geheim"))
    }
}
