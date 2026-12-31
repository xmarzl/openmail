import XCTest
@testable import OpenMailKern

final class NewMailTests: XCTestCase {
    private final class Store: NotifiedStore {
        var data: [String: [String]] = [:]
        func load(accountId: String) -> [String]? { data[accountId] }
        func save(accountId: String, ids: [String]) { data[accountId] = ids }
        func clear() { data.removeAll() }
    }

    private func mail(_ id: String, seen: Bool = false) -> EmailSummary {
        EmailSummary(id: id, subject: "Geheimer Betreff", from: [], receivedAt: "", preview: "", seen: seen, hasAttachment: false, mailboxIds: ["in"])
    }

    func test_ersterLaufMerktNurDenZustandUndMeldetNichts() {
        let store = Store()
        let d = NewMailDetector(store: store)
        XCTAssertTrue(d.check(accountId: "a", unread: [mail("1"), mail("2")]).isEmpty)
        XCTAssertEqual(["1", "2"], store.data["a"])
        // Leerer Posteingang legt den Zustand ebenfalls an.
        XCTAssertTrue(d.check(accountId: "b", unread: []).isEmpty)
        XCTAssertEqual([], store.data["b"])
    }

    func test_neueMailsWerdenGemeldetAberErstNachMarkNotifiedGemerkt() {
        let store = Store()
        let d = NewMailDetector(store: store)
        _ = d.check(accountId: "a", unread: [mail("1")])
        let fresh = d.check(accountId: "a", unread: [mail("1"), mail("2"), mail("3", seen: true), mail("2")])
        XCTAssertEqual(["2"], fresh.map { $0.id })
        XCTAssertEqual(["2"], d.check(accountId: "a", unread: [mail("1"), mail("2")]).map { $0.id })
        d.markNotified(accountId: "a", ids: ["2"])
        XCTAssertTrue(d.check(accountId: "a", unread: [mail("1"), mail("2")]).isEmpty)
    }

    func test_neuesKontoNebenLaufendenUndClear() {
        let store = Store()
        let d = NewMailDetector(store: store)
        _ = d.check(accountId: "a", unread: [])
        XCTAssertTrue(d.check(accountId: "b", unread: [mail("9")]).isEmpty)
        XCTAssertEqual(["5"], d.check(accountId: "a", unread: [mail("5")]).map { $0.id })
        d.clear()
        XCTAssertTrue(d.check(accountId: "a", unread: [mail("5")]).isEmpty)
    }

    func test_gemerktWerdenHoechstens200Ids() {
        let store = Store()
        let d = NewMailDetector(store: store)
        d.markNotified(accountId: "a", ids: (1...250).map { "m\($0)" })
        XCTAssertEqual(200, store.data["a"]?.count)
        XCTAssertEqual("m250", store.data["a"]?.last)
        XCTAssertEqual("m51", store.data["a"]?.first)
    }

    func test_meldungNenntNurDieAnzahl() {
        XCTAssertEqual("Neue Nachricht", newMailNotificationText(count: 1))
        XCTAssertEqual("3 neue Nachrichten", newMailNotificationText(count: 3))
    }
}
