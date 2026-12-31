import XCTest
@testable import OpenMailKern

final class FormatTests: XCTestCase {
    private let berlin = TimeZone(identifier: "Europe/Berlin")!

    func test_groessen() {
        XCTAssertEqual("512 B", formatSize(512))
        XCTAssertEqual("2 KB", formatSize(2048))
        XCTAssertEqual("1,5 MB", formatSize(1_572_864))
    }

    func test_datumInLokalerZeit() {
        XCTAssertEqual("14.12.2026, 11:30", formatDate("2026-12-14T10:30:00Z", zone: berlin))
        XCTAssertEqual("14.12.2026, 11:30", formatDate("2026-12-14T12:30:00.250+02:00", zone: berlin))
        XCTAssertEqual("kaputt", formatDate("kaputt"))
    }

    func test_dateinamenOhnePfadUndSonderzeichen() {
        XCTAssertEqual("passwd", safeFileName("../../etc/passwd"))
        XCTAssertEqual("a.pdf", safeFileName("C:\\x\\a.pdf"))
        XCTAssertEqual("anhang", safeFileName("..."))
        XCTAssertEqual("anhang", safeFileName(""))
        XCTAssertEqual("bericht.pdf", safeFileName("be\u{0000}richt.pdf"))
        XCTAssertEqual("ab.pdf", safeFileName("a<>|?*\":b.pdf"))
        XCTAssertEqual(100, safeFileName(String(repeating: "a", count: 300)).count)
    }

    func test_adressenParsen() {
        let (ok, bad) = parseAddresses("Anna Beispiel <anna@example.test>, bob@example.test; kaputt, <c@example.test>")
        XCTAssertEqual(["anna@example.test", "bob@example.test", "c@example.test"], ok.map { $0.email })
        XCTAssertEqual("Anna Beispiel", ok.first?.name)
        XCTAssertNil(ok[1].name)
        XCTAssertEqual(["kaputt"], bad)
        XCTAssertEqual("Anna B", parseAddresses("\"Anna B\" <a@example.test>").ok.first?.name)
        XCTAssertTrue(parseAddresses(" ,; ").ok.isEmpty)
    }

    private func detail(subject: String = "Hallo", replyTo: [Address] = [], to: [Address] = [], cc: [Address] = []) -> EmailDetail {
        EmailDetail(id: "e1", subject: subject, from: [Address("Bob", "bob@example.test")], replyTo: replyTo, to: to, cc: cc,
                    receivedAt: "2026-12-14T10:30:00Z", messageId: "<m2@x>", references: ["<m1@x>"], seen: true,
                    mailboxIds: ["inbox"], text: "Zeile eins\nZeile zwei", html: nil, attachments: [])
    }

    func test_antwortNutztReplyToUndSetztReUndReferenzen() {
        let r = buildReply(detail(replyTo: [Address(nil, "antwort@example.test")]), me: "alice@example.test", all: false, zone: berlin)
        XCTAssertEqual(["antwort@example.test"], r.to.map { $0.email })
        XCTAssertEqual("Re: Hallo", r.subject)
        XCTAssertEqual("<m2@x>", r.inReplyTo)
        XCTAssertEqual(["<m1@x>", "<m2@x>"], r.references)
        XCTAssertEqual("\n\nAm 14.12.2026, 11:30 schrieb Bob <bob@example.test>:\n> Zeile eins\n> Zeile zwei\n", r.body)
        XCTAssertTrue(r.cc.isEmpty)
    }

    func test_allenAntwortenLaesstDieEigeneAdresseUndDoppelteWeg() {
        let orig = detail(to: [Address(nil, "alice@example.test"), Address(nil, "carol@example.test")], cc: [Address(nil, "bob@example.test")])
        let r = buildReply(orig, me: "ALICE@example.test", all: true)
        XCTAssertEqual(["bob@example.test"], r.to.map { $0.email })
        XCTAssertEqual(["carol@example.test"], r.cc.map { $0.email })
    }

    func test_reWirdNichtVerdoppelt() {
        XCTAssertEqual("Re: Hallo", buildReply(detail(subject: "Re: Hallo"), me: "a@x.test", all: false).subject)
        XCTAssertEqual("RE: Hallo", buildReply(detail(subject: "RE: Hallo"), me: "a@x.test", all: false).subject)
    }

    func test_adresseAnzeigen() {
        XCTAssertEqual("Bob", Address("Bob", "bob@example.test").display())
        XCTAssertEqual("bob@example.test", Address(" ", "bob@example.test").display())
        XCTAssertEqual("Bob <bob@example.test>", Address("Bob", "bob@example.test").full())
        XCTAssertEqual("Bob, c@example.test", [Address("Bob", "bob@example.test"), Address(nil, "c@example.test")].display())
    }
}
