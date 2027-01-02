import XCTest
@testable import OpenMailKern

final class UiLogicTests: XCTestCase {
    private func mail(_ id: String, seen: Bool = false) -> EmailSummary {
        EmailSummary(id: id, subject: "Betreff \(id)", from: [Address("Alice", "alice@example.test")], receivedAt: "2026-12-17T10:00:00Z",
                     preview: "", seen: seen, hasAttachment: false, mailboxIds: ["inbox"])
    }

    private func box(_ role: String?, _ name: String = "x", sort: Int = 0) -> Mailbox {
        Mailbox(id: "id-\(name)", name: name, role: role, parentId: nil, total: 0, unread: 0, sortOrder: sort)
    }

    // --- Ordner ---

    func test_ordnernamenDeutschNachRolle() {
        XCTAssertEqual("Posteingang", roleName(box("inbox")))
        XCTAssertEqual("Entwürfe", roleName(box("drafts")))
        XCTAssertEqual("Gesendet", roleName(box("sent")))
        XCTAssertEqual("Archiv", roleName(box("archive")))
        XCTAssertEqual("Spam", roleName(box("junk")))
        XCTAssertEqual("Papierkorb", roleName(box("trash")))
        XCTAssertEqual("Projekte", roleName(box(nil, "Projekte")))
    }

    func test_ordnerNachRolleSortiert() {
        let sorted = sortMailboxes([box("trash", "t"), box(nil, "Zeta"), box("inbox", "i"), box("archive", "a"), box("junk", "j"), box("sent", "s"), box("drafts", "d"), box(nil, "Alpha")])
        XCTAssertEqual(["i", "d", "s", "a", "j", "t", "Alpha", "Zeta"], sorted.map { $0.name })
    }

    // --- Konten ---

    func test_kontenSortiertEigenesZuerstAktivesMitZahl() {
        let accounts = [
            JmapAccount(id: "c", name: "carol@example.test", isPersonal: false, isReadOnly: false),
            JmapAccount(id: "a", name: "alice@example.test", isPersonal: true, isReadOnly: false),
            JmapAccount(id: "b", name: "Bob@example.test", isPersonal: false, isReadOnly: false),
        ]
        let rows = accountRows(accounts, unread: ["a": 3, "b": 0], activeId: "b")
        XCTAssertEqual(["a", "b", "c"], rows.map { $0.account.id })
        XCTAssertEqual([3, 0, nil], rows.map { $0.unread })
        XCTAssertEqual([false, true, false], rows.map { $0.active })
    }

    func test_summeUndPlakette() {
        XCTAssertEqual(0, totalUnread([:]))
        XCTAssertEqual(7, totalUnread(["a": 3, "b": 4]))
        XCTAssertEqual(3, totalUnread(["a": 3, "b": -4]))
        XCTAssertEqual("5", badgeText(5))
        XCTAssertEqual("99", badgeText(99))
        XCTAssertEqual("99+", badgeText(100))
    }

    // --- Mehrfachauswahl ---

    func test_auswahlBeginntSchaltetUmUndEndetMitDerLetztenZeile() {
        var s = MailSelection()
        XCTAssertFalse(s.active)
        s = s.start("a")
        XCTAssertTrue(s.active)
        s = s.toggle("b")
        XCTAssertEqual(2, s.count)
        XCTAssertEqual(["a", "b"], s.ordered)
        s = s.toggle("a")
        XCTAssertEqual(["b"], s.ids)
        s = s.toggle("b")
        XCTAssertFalse(s.active)
    }

    func test_alleAuswaehlenPruefenUndLeeren() {
        let all = ["a", "b", "c"]
        var s = MailSelection().start("b")
        XCTAssertFalse(s.allSelected(all))
        s = s.selectAll(all)
        XCTAssertEqual(3, s.count)
        XCTAssertTrue(s.allSelected(all))
        XCTAssertFalse(MailSelection().allSelected([]))
        XCTAssertFalse(s.clear().active)
    }

    func test_auswahlVerliertGeloeschteZeilen() {
        let s = MailSelection().selectAll(["a", "b", "c"]).prune(["a", "c", "d"])
        XCTAssertEqual(["a", "c"], s.ids)
    }

    func test_markierenZiel() {
        XCTAssertTrue(markAsSeenTarget([mail("1", seen: true), mail("2", seen: false)]))
        XCTAssertFalse(markAsSeenTarget([mail("1", seen: true), mail("2", seen: true)]))
    }

    func test_geloeschteZeilenKommenAnDieAlteStelleZurueck() {
        let before = [mail("1"), mail("2"), mail("3"), mail("4")]
        let removed = [mail("2"), mail("3")]
        let current = [mail("1"), mail("4")]
        XCTAssertEqual(["1", "2", "3", "4"], reinsertRows(before: before, current: current, removed: removed).map { $0.id })
        // Inzwischen nachgeladene Zeilen bleiben hinten.
        XCTAssertEqual(["1", "2", "3", "4", "5"], reinsertRows(before: before, current: current + [mail("5")], removed: removed).map { $0.id })
        // Stand von jetzt gewinnt (zum Beispiel inzwischen gelesen).
        let seen = reinsertRows(before: before, current: [mail("1", seen: true), mail("4")], removed: removed)
        XCTAssertTrue(seen.first { $0.id == "1" }?.seen == true)
    }

    // --- Kreis ---

    func test_anfangsbuchstabe() {
        XCTAssertEqual("A", initialOf("alice"))
        XCTAssertEqual("B", initialOf("  \"Bob\""))
        XCTAssertEqual("É", initialOf("émile"))
        XCTAssertEqual("3", initialOf("3M"))
        XCTAssertEqual("?", initialOf(""))
        XCTAssertEqual("?", initialOf("<>"))
        XCTAssertEqual("\u{1D49C}", initialOf("\u{1D49C}-x"))
    }

    func test_farbindexStabilUndImBereich() {
        XCTAssertEqual(avatarColorIndex("Alice"), avatarColorIndex("alice "))
        for n in ["", "a", "bob", "carol@example.test", "ß", String(repeating: "x", count: 100)] {
            XCTAssertTrue((0..<avatarColors).contains(avatarColorIndex(n)), n)
        }
        // Verschiedene Namen verteilen sich auf mehrere Farben.
        XCTAssertTrue(Set(["alice", "bob", "carol", "dave", "erin", "frank"].map(avatarColorIndex)).count > 2)
    }

    func test_farbindexWieInDerAndroidApp() {
        // Werte aus Kotlin: Math.floorMod(name.trim().lowercase().hashCode(), 8).
        // "alice".hashCode() = 92903040, "bob".hashCode() = 97717, "" = 0, "a" = 97.
        XCTAssertEqual(0, avatarColorIndex("alice"))
        XCTAssertEqual(5, avatarColorIndex("Bob"))
        XCTAssertEqual(0, avatarColorIndex(""))
        XCTAssertEqual(1, avatarColorIndex("a"))
        // Langer Name läuft in Kotlin über (negativer Hash). Der Index bleibt im Bereich und stabil.
        XCTAssertEqual(avatarColorIndex("Schreinerei Holzmann"), avatarColorIndex("schreinerei holzmann"))
    }

    // --- Datum ---

    private let berlin = TimeZone(identifier: "Europe/Berlin")!
    private let now = parseISODate("2026-12-17T12:00:00Z")!

    func test_datumHeuteZeigtUhrzeit() {
        XCTAssertEqual("11:30", formatListDate("2026-12-17T10:30:00Z", now: now, zone: berlin))
    }

    func test_datumDiesesJahrKurzFrueherMitJahr() {
        XCTAssertEqual("14.12.", formatListDate("2026-12-14T10:30:00Z", now: now, zone: berlin))
        XCTAssertEqual("31.12.25", formatListDate("2025-12-31T10:30:00Z", now: now, zone: berlin))
    }

    func test_datumTageswechselNachLokalerZeit() {
        // 23:30 UTC am 16.12. ist in Berlin schon der 17.12. (heute).
        XCTAssertEqual("00:30", formatListDate("2026-12-16T23:30:00Z", now: now, zone: berlin))
        XCTAssertEqual("16.12.", formatListDate("2026-12-16T22:30:00Z", now: now, zone: berlin))
    }

    func test_datumUnlesbarBleibt() {
        XCTAssertEqual("kaputt", formatListDate("kaputt", now: now, zone: berlin))
    }

    // --- Speicher ---

    func test_bytesLesbar() {
        XCTAssertEqual("0 B", formatQuotaBytes(0))
        XCTAssertEqual("512 B", formatQuotaBytes(512))
        XCTAssertEqual("1,5 KB", formatQuotaBytes(1536))
        XCTAssertEqual("350 MB", formatQuotaBytes(350 * 1024 * 1024))
        XCTAssertEqual("1,2 GB", formatQuotaBytes(Int(1.2 * 1024 * 1024 * 1024)))
        XCTAssertEqual("10 GB", formatQuotaBytes(10 * 1024 * 1024 * 1024))
    }

    func test_speicherMitGrenze() {
        let gb = 1024 * 1024 * 1024
        let q = formatQuota(QuotaInfo(usedBytes: Int(1.2 * Double(gb)), limitBytes: 10 * gb))
        XCTAssertEqual("1,2 GB belegt von 10 GB", q.text)
        XCTAssertEqual(12, q.percent)
        XCTAssertEqual(0.12, q.fraction!, accuracy: 0.001)
        XCTAssertFalse(q.critical)
    }

    func test_speicherWirdAb90ProzentKritisch() {
        XCTAssertFalse(formatQuota(QuotaInfo(usedBytes: 89, limitBytes: 100)).critical)
        XCTAssertTrue(formatQuota(QuotaInfo(usedBytes: 90, limitBytes: 100)).critical)
        let over = formatQuota(QuotaInfo(usedBytes: 120, limitBytes: 100))
        XCTAssertTrue(over.critical)
        XCTAssertEqual(1, over.fraction)
        XCTAssertEqual(120, over.percent)
    }

    func test_speicherOhneGrenzeOderOhneAngabe() {
        XCTAssertEqual("Für dieses Postfach ist kein Limit eingestellt. Der Platz endet erst, wenn die Festplatte des Servers voll ist.", formatQuota(nil).text)
        XCTAssertNil(formatQuota(nil).fraction)
        let unlimited = formatQuota(QuotaInfo(usedBytes: 2048, limitBytes: nil))
        XCTAssertEqual("2 KB belegt", unlimited.text)
        XCTAssertNil(unlimited.fraction)
        XCTAssertFalse(unlimited.critical)
        XCTAssertNil(formatQuota(QuotaInfo(usedBytes: 5, limitBytes: 0)).fraction)
    }

    func test_hostOhnePfadUndStandardport() {
        XCTAssertEqual("mail.example.test", hostOf(URL(string: "https://mail.example.test/pfad?x=1")))
        XCTAssertEqual("mail.example.test", hostOf(URL(string: "https://mail.example.test:443/")))
        XCTAssertEqual("127.0.0.1:18480", hostOf(URL(string: "http://127.0.0.1:18480/")))
        XCTAssertEqual("", hostOf(nil))
    }

    // --- Anmeldefelder ---

    private let none = LoginFields()
    private let build = LoginFields(server: "https://mail.example.com/", issuer: "https://auth.example.com/", clientId: "client-build")

    func test_nieGespeichertGiltDieVorgabe() {
        XCTAssertEqual(build, initialLoginFields(stored: none, defaults: build))
        XCTAssertEqual(none, initialLoginFields(stored: none, defaults: none))
    }

    func test_gespeicherterWertGewinntJeFeldEinzeln() {
        let stored = LoginFields(server: "https://mail.example.test/", issuer: "", clientId: "mein-client")
        XCTAssertEqual(LoginFields(server: "https://mail.example.test/", issuer: "https://auth.example.com/", clientId: "mein-client"),
                       initialLoginFields(stored: stored, defaults: build))
    }

    func test_bewusstLeerGespeicherterAnmeldeserverBleibtLeerTrotzVorgabe() {
        let stored = LoginFields(server: "https://mail.example.test/", issuer: "", clientId: "")
        XCTAssertEqual(stored, initialLoginFields(stored: stored, defaults: build, hasStoredLogin: true))
    }

    // --- Empfängerzeile ---

    func test_empfaengerzeileNenntMichZuerstUndKuerzt() {
        let me = Address("Ich Selbst", "ich@example.test")
        let anna = Address("Anna", "anna@example.test")
        let ben = Address(nil, "ben@example.test")
        let cara = Address("Cara", "cara@example.test")
        XCTAssertEqual("", recipientSummary(to: [], cc: [], me: "ich@example.test"))
        XCTAssertEqual("an mich", recipientSummary(to: [me], cc: [], me: "ICH@example.test"))
        XCTAssertEqual("an mich, Anna", recipientSummary(to: [anna, me], cc: [], me: "ich@example.test"))
        XCTAssertEqual("an mich, Anna und 1 weiteren", recipientSummary(to: [anna, ben], cc: [me], me: "ich@example.test"))
        XCTAssertEqual("an Anna, ben@example.test und 2 weitere", recipientSummary(to: [anna, ben], cc: [cara, me, anna], me: "x@example.test"))
    }
}
