import XCTest
@testable import OpenMailKern

final class ServerPolicyTests: XCTestCase {
    private let release = releasePolicy
    private let debug = cleartextPolicy

    private func invalid(_ body: () throws -> Void, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertThrowsError(try body(), file: file, line: line) { XCTAssertTrue($0 is InvalidServerError, file: file, line: line) }
    }

    func test_ohneSchemaGiltHttps() throws {
        XCTAssertEqual("https://mail.example.test/", try release.normalize("mail.example.test").absoluteString)
        XCTAssertEqual("https://mail.example.test/", try release.normalize("  https://Mail.Example.test/  ").absoluteString)
    }

    func test_releaseLehntHttpAbAuchBeiLoopback() {
        invalid { _ = try self.release.normalize("http://127.0.0.1:18480") }
        invalid { _ = try self.release.normalize("http://mail.example.test") }
    }

    func test_klartextNurMitSchalterUndNurZuLokalenHosts() throws {
        XCTAssertEqual("http://localhost:18480/", try debug.normalize("localhost:18480").absoluteString)
        XCTAssertEqual("http://127.0.0.1:18480/", try debug.normalize("http://127.0.0.1:18480").absoluteString)
        invalid { _ = try self.debug.normalize("http://mail.example.test") }
        invalid { _ = try self.debug.normalize("http://192.168.1.5") }
    }

    func test_zugangsdatenInDerAdresseSindNieErlaubt() {
        invalid { _ = try self.release.normalize("https://user:pw@mail.example.test") }
        invalid { _ = try self.release.normalize("https://user@mail.example.test") }
    }

    func test_andereSchemasUndLeereEingabeWerdenAbgelehnt() {
        invalid { _ = try self.release.normalize("ftp://mail.example.test") }
        invalid { _ = try self.release.normalize("  ") }
    }

    func test_lokalerHostAusDerServerantwortWirdAufDieBasisadresseGelegt() throws {
        let base = URL(string: "http://localhost:18480/")!
        XCTAssertEqual("http://localhost:18480/jmap", try debug.adopt("http://127.0.0.1:18480/jmap", base: base).absoluteString)
    }

    func test_releaseNimmtNurHttpsAusDerServerantwort() throws {
        let base = URL(string: "https://mail.example.test/")!
        XCTAssertEqual("https://auth.example.test/token", try release.adopt("https://auth.example.test/token", base: base).absoluteString)
        invalid { _ = try self.release.adopt("http://mail.example.test/jmap", base: base) }
        invalid { _ = try self.release.adopt("https://u:p@mail.example.test/jmap", base: base) }
        invalid { _ = try self.release.adopt("kein link", base: base) }
    }

    func test_fremderKlartextHostAusDerServerantwortWirdAbgelehnt() {
        let base = URL(string: "http://127.0.0.1:18480/")!
        invalid { _ = try self.debug.adopt("http://evil.example.test/jmap", base: base) }
    }

    // --- LoginConfig ---

    func test_mailserverUndAnmeldeserverSindGetrennt() throws {
        let c = try LoginConfig.resolve(mail: "https://mail.example.test", issuer: "https://auth.example.test", clientId: "openmail-ios", policy: release)
        XCTAssertEqual("https://mail.example.test/", c.mailURL.absoluteString)
        XCTAssertEqual("https://auth.example.test/", c.issuerURL.absoluteString)
        XCTAssertEqual("openmail-ios", c.clientId)
    }

    func test_leererAnmeldeserverHeisstMailserverMeldetSelbstAn() throws {
        let c = try LoginConfig.resolve(mail: "mail.example.test", issuer: "", clientId: "", policy: release)
        XCTAssertEqual(c.mailURL, c.issuerURL)
        XCTAssertNil(c.clientId)
    }

    func test_eingabenOhneSchemaWerdenZuHttps() throws {
        let c = try LoginConfig.resolve(mail: "mail.example.test", issuer: "auth.example.test", clientId: " cid ", policy: release)
        XCTAssertEqual("https://auth.example.test/", c.issuerURL.absoluteString)
        XCTAssertEqual("cid", c.clientId)
    }

    func test_klartextBeimAnmeldeserverIstVerboten() {
        invalid { _ = try LoginConfig.resolve(mail: "https://mail.example.test", issuer: "http://auth.example.test", clientId: "x", policy: self.release) }
    }

    func test_leererMailserverWirdAbgelehnt() {
        invalid { _ = try LoginConfig.resolve(mail: "", issuer: "https://auth.example.test", clientId: "x", policy: self.release) }
    }
}
