import XCTest
@testable import OpenMailKern

final class MailTextTests: XCTestCase {
    /// Nachbildung einer Mail, wie ein Webmailer sie aus HTML erzeugt: format=flowed, Zitat, Fußnoten-Links. Nur Testdaten.
    private let sample = [
        "Hallo, wir sind Anna und Ben vom Testverein und wir möchten ",
        "einen ganz besonderen Kurs anbieten!",
        "",
        "Eine Kombination aus Lesen und Schreiben.",
        "",
        "Anna ist geprüfte Kursleiterin. Mit diesem Ansatz unterstützt sie ",
        "Menschen dabei, wieder mehr zu lesen und in Ruhe zu schreiben. ",
        "Das klappt erstaunlich gut.",
        "",
        "-bis zu 20 Teilnehmern",
        "",
        "-30 Euro pro Person",
        "",
        "Liebe Grüße von Anna und Ben",
        "",
        "  \t\tAnna Beispiel",
        "",
        "  \t\tLesen · Schreiben",
        "",
        "  \t\tkurse.example.test [1]",
        "",
        "Am 29.12.2026 08:49, schrieb Anna:",
        "",
        "> EIN KURS FÜR DICH",
        "> ",
        "> Wir, Anna und Ben, laden dich zu einem besonderen Kurs ein: einem ",
        "> Kurs für dich selbst. Zu deinen Büchern und in die Ruhe des ",
        "> gegenwärtigen Moments.",
        "> ",
        "> ORGANISATORISCHES",
        "> ",
        "> *",
        "> ",
        "> Dauer: 90 Minuten",
        "> *",
        "> ",
        "> Gruppengröße: 10-25 Personen",
        "> ",
        "> _Alles ist freiwillig._",
        "> ",
        "> Herzliche Grüße",
        "> ",
        "> Anna & Ben",
        "> ",
        "> kurse.example.test [1]",
        "",
        "",
        "Links:",
        "------",
        "[1] https://kurse.example.test",
        "",
    ].joined(separator: "\r\n")

    private func linkTexts(_ b: TextBlock) -> [[String]] { b.links.map { [b.linkText($0), $0.url] } }

    // --- parseMailText ---

    func test_weicheUmbruecheWerdenZusammengefuegt() {
        let blocks = parseMailText(sample)
        XCTAssertEqual("Hallo, wir sind Anna und Ben vom Testverein und wir möchten einen ganz besonderen Kurs anbieten!", blocks[0].text)
        XCTAssertEqual("Anna ist geprüfte Kursleiterin. Mit diesem Ansatz unterstützt sie Menschen dabei, wieder mehr zu lesen und in Ruhe zu schreiben. Das klappt erstaunlich gut.", blocks[2].text)
        XCTAssertFalse(blocks.contains { $0.text.contains("  ") })
    }

    func test_leerzeilenTrennenAbsaetzeUndListenzeilenBleibenEinzeln() {
        let texts = parseMailText(sample).map { $0.text }
        XCTAssertEqual("Eine Kombination aus Lesen und Schreiben.", texts[1])
        XCTAssertEqual("-bis zu 20 Teilnehmern", texts[3])
        XCTAssertEqual("-30 Euro pro Person", texts[4])
        XCTAssertEqual("Liebe Grüße von Anna und Ben", texts[5])
        XCTAssertFalse(texts.contains { $0.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty })
    }

    func test_fuehrendeTabsDerSignaturEntfallen() {
        let texts = parseMailText(sample).map { $0.text }
        XCTAssertEqual("Anna Beispiel", texts[6])
        XCTAssertEqual("Lesen · Schreiben", texts[7])
    }

    func test_zitateVerlierenDasZeichenUndBekommenEineEbene() {
        let blocks = parseMailText(sample)
        let own = blocks.filter { $0.quoteLevel == 0 }
        let quoted = blocks.filter { $0.quoteLevel == 1 }
        XCTAssertEqual("Am 29.12.2026 08:49, schrieb Anna:", own.last?.text)
        XCTAssertEqual("EIN KURS FÜR DICH", quoted.first?.text)
        XCTAssertEqual("Wir, Anna und Ben, laden dich zu einem besonderen Kurs ein: einem Kurs für dich selbst. Zu deinen Büchern und in die Ruhe des gegenwärtigen Moments.", quoted[1].text)
        XCTAssertFalse(blocks.contains { $0.text.hasPrefix(">") })
        XCTAssertEqual([0, 1], Set(blocks.map { $0.quoteLevel }))
    }

    func test_einzelneAufzaehlungszeichenWandernZurNaechstenZeile() {
        let quoted = parseMailText(sample).filter { $0.quoteLevel == 1 }.map { $0.text }
        XCTAssertTrue(quoted.contains("• Dauer: 90 Minuten\n• Gruppengröße: 10-25 Personen"), "\(quoted)")
        XCTAssertFalse(quoted.contains { $0.trimmingCharacters(in: .whitespaces) == "*" })
    }

    func test_fussnoteWirdAufgeloestUndDerBlockEntfaellt() {
        let blocks = parseMailText(sample)
        XCTAssertFalse(blocks.contains { $0.text.contains("Links:") || $0.text.contains("[1]") || $0.text.contains("------") })
        let own = blocks.first { $0.quoteLevel == 0 && $0.text == "kurse.example.test" }
        XCTAssertEqual([["kurse.example.test", "https://kurse.example.test"]], own.map(linkTexts))
        let quoted = blocks.last!
        XCTAssertEqual(1, quoted.quoteLevel)
        XCTAssertEqual([["kurse.example.test", "https://kurse.example.test"]], linkTexts(quoted))
    }

    func test_fussnoteZeigtDasEchteZielAuchBeiAnderemLinktext() {
        let blocks = parseMailText("Bitte hier anmelden [1].\n\nLinks:\n------\n[1] https://anderswo.example.test/login\n")
        XCTAssertEqual(1, blocks.count)
        XCTAssertEqual("Bitte hier anmelden.", blocks[0].text)
        XCTAssertEqual([["anmelden", "https://anderswo.example.test/login"]], linkTexts(blocks[0]))
    }

    func test_fussnoteNachUmlautenStehtAnDerRichtigenStelle() {
        // Umlaute und ein Zeichen außerhalb der Grundebene vor dem Verweis: Die Stelle zählt in UTF-16.
        let blocks = parseMailText("Schöne Grüße \u{1F600} zur Übersicht [1]\n\nLinks:\n[1] https://a.example.test")
        XCTAssertEqual("Schöne Grüße \u{1F600} zur Übersicht", blocks[0].text)
        XCTAssertEqual([["Übersicht", "https://a.example.test"]], linkTexts(blocks[0]))
    }

    func test_unklarerFussnotenblockBleibtUnveraendert() {
        // Fremde Zeile im Block.
        let a = parseMailText("Siehe Seite [1]\n\nLinks:\n[1] https://a.example.test\nund noch etwas")
        XCTAssertTrue(a.contains { $0.text.contains("[1]") } && a.contains { $0.text.contains("Links:") })
        // Unerlaubtes Ziel.
        let b = parseMailText("Siehe Seite [1]\n\nLinks:\n[1] javascript:alert(1)")
        XCTAssertTrue(b.contains { $0.text.contains("Links:") })
        XCTAssertTrue(b.flatMap { $0.links }.isEmpty)
        // Nummer ohne Verweis im Text: Der Link ginge sonst verloren.
        let c = parseMailText("Siehe Seite [1]\n\nLinks:\n[1] https://a.example.test\n[2] https://b.example.test")
        XCTAssertTrue(c.contains { $0.text.contains("Links:") })
        XCTAssertEqual(["https://a.example.test", "https://b.example.test"], c.flatMap { $0.links }.map { $0.url })
    }

    func test_verweisOhneWortDavorBleibtAlsLinkStehen() {
        let blocks = parseMailText("[1] ist die Seite\n\nLinks:\n[1] https://a.example.test")
        XCTAssertEqual(1, blocks.count)
        XCTAssertEqual("[1] ist die Seite", blocks[0].text)
        XCTAssertEqual([["[1]", "https://a.example.test"]], linkTexts(blocks[0]))
    }

    func test_festUmbrochenerTextOhneLeerzeichenAmZeilenendeWirdZusammengefuegt() {
        let raw = [
            "Dies ist ein langer Absatz, den das Mailprogramm des Absenders hart nach",
            "zweiundsiebzig Zeichen umbrochen hat, ohne ein Leerzeichen am Ende der",
            "Zeile zu lassen.",
            "Viele Grüße",
            "Anna",
        ].joined(separator: "\n")
        let blocks = parseMailText(raw)
        XCTAssertEqual(1, blocks.count)
        XCTAssertEqual("Dies ist ein langer Absatz, den das Mailprogramm des Absenders hart nach zweiundsiebzig Zeichen umbrochen hat, ohne ein Leerzeichen am Ende der Zeile zu lassen.\nViele Grüße\nAnna", blocks[0].text)
    }

    func test_kurzeZeilenUndListenWerdenNichtZusammengefuegt() {
        let raw = [
            "Dies ist ein langer Absatz, den das Mailprogramm des Absenders hart nach",
            "- erster Punkt der Liste",
            "- zweiter Punkt der Liste",
            "1. nummeriert",
            "Kurz:",
            "https://example.test/ein/sehr/langer/pfad/der/nicht/mehr/in/die/zeile/passt",
        ].joined(separator: "\n")
        XCTAssertEqual([
            "Dies ist ein langer Absatz, den das Mailprogramm des Absenders hart nach",
            "• erster Punkt der Liste",
            "• zweiter Punkt der Liste",
            "1. nummeriert",
            "Kurz:",
            "https://example.test/ein/sehr/langer/pfad/der/nicht/mehr/in/die/zeile/passt",
        ], parseMailText(raw).first?.text.components(separatedBy: "\n"))
    }

    func test_nichtUmbrocheneMailBleibtZeileFuerZeile() {
        let long = "Dieser Absatz steht in einer einzigen sehr langen Zeile, weil das Mailprogramm gar nicht umbricht und alles dem Empfänger überlässt."
        let raw = "\(long)\nDiese Zeile hat mit ihren gut sechzig Zeichen fast die volle Breite.\nNächste Zeile"
        let blocks = parseMailText(raw)
        XCTAssertEqual(1, blocks.count)
        XCTAssertEqual(3, blocks[0].text.components(separatedBy: "\n").count)
    }

    func test_signaturtrennerBleibtEigeneZeile() {
        let blocks = parseMailText("Bis bald \nund danke\n-- \nAnna Beispiel\nTestverein")
        XCTAssertEqual(["Bis bald und danke\n--\nAnna Beispiel\nTestverein"], blocks.map { $0.text })
    }

    func test_verschachtelteZitate() {
        let blocks = parseMailText("Antwort\n> eins\n>> zwei \n>> weiter\n> > auch zwei\n>wieder eins")
        XCTAssertEqual([0, 1, 2, 1], blocks.map { $0.quoteLevel })
        XCTAssertEqual(["Antwort", "eins", "zwei weiter\nauch zwei", "wieder eins"], blocks.map { $0.text })
    }

    func test_leererTextErgibtKeineAbsaetze() {
        XCTAssertTrue(parseMailText("").isEmpty)
        XCTAssertTrue(parseMailText("\n \n\t\n").isEmpty)
    }

    func test_linksImAbsatzStehenAnDerRichtigenStelle() {
        let blocks = parseMailText("Mehr unter https://example.test/a \nund per Mail an anna@example.test.")
        XCTAssertEqual(["Mehr unter https://example.test/a und per Mail an anna@example.test."], blocks.map { $0.text })
        XCTAssertEqual([["https://example.test/a", "https://example.test/a"], ["anna@example.test", "mailto:anna@example.test"]], linkTexts(blocks[0]))
    }

    // --- findLinks ---

    private func links(_ text: String) -> [[String]] {
        findLinks(text).map { [(text as NSString).substring(with: NSRange(location: $0.start, length: $0.end - $0.start)), $0.url] }
    }

    func test_httpUndHttpsWerdenErkannt() {
        XCTAssertEqual(
            [["https://example.test/a?b=1&c=2#d", "https://example.test/a?b=1&c=2#d"], ["http://example.test", "http://example.test"]],
            links("Siehe https://example.test/a?b=1&c=2#d und http://example.test"))
        XCTAssertEqual([["HTTPS://Example.test/A", "https://Example.test/A"]], links("HTTPS://Example.test/A"))
    }

    func test_wwwWirdZuHttps() {
        XCTAssertEqual([["www.example.test/seite", "https://www.example.test/seite"]], links("Auf www.example.test/seite steht mehr"))
        XCTAssertTrue(links("www. und www.x").isEmpty)
    }

    func test_mailadressenWerdenZuMailto() {
        XCTAssertEqual([["anna.b+liste@example.test", "mailto:anna.b+liste@example.test"]], links("Schreib an anna.b+liste@example.test!"))
        XCTAssertEqual([["mailto:anna@example.test", "mailto:anna@example.test"]], links("<mailto:anna@example.test>"))
        XCTAssertTrue(links("kein@ und @keins und a@b").isEmpty)
    }

    func test_satzzeichenUndKlammernAmEndeGehoerenNichtDazu() {
        XCTAssertEqual(["https://example.test/a"], links("Siehe https://example.test/a.").map { $0[0] })
        XCTAssertEqual(["https://example.test/a"], links("(siehe https://example.test/a)").map { $0[0] })
        XCTAssertEqual(["https://example.test/a"], links("„https://example.test/a“, oder?").map { $0[0] })
        XCTAssertEqual(["https://example.test/a"], links("<https://example.test/a>").map { $0[0] })
        XCTAssertEqual(["https://example.test/wiki/Seite_(Begriff)"], links("https://example.test/wiki/Seite_(Begriff)").map { $0[0] })
        XCTAssertEqual(["https://example.test/a"], links("https://example.test/a!?…").map { $0[0] })
    }

    func test_andereSchemataWerdenNieZumLink() {
        XCTAssertTrue(links("javascript:alert(1) file:///etc/passwd intent://x#Intent;end ftp://example.test tel:123 data:text/html,x").isEmpty)
        XCTAssertTrue(links("https:// http://").isEmpty)
    }

    func test_adresseInEinerUrlZaehltNurEinmal() {
        XCTAssertEqual(["https://example.test/u/anna@example.test"], links("https://example.test/u/anna@example.test").map { $0[0] })
    }

    func test_erlaubteZiele() {
        XCTAssertTrue(isAllowedLink("https://example.test/a"))
        XCTAssertTrue(isAllowedLink("HTTP://example.test"))
        XCTAssertTrue(isAllowedLink("https://example.test:8443/a?b=c#d"))
        XCTAssertTrue(isAllowedLink("mailto:anna@example.test"))
        XCTAssertFalse(isAllowedLink("javascript:alert(1)"))
        XCTAssertFalse(isAllowedLink("intent://example.test#Intent;scheme=https;end"))
        XCTAssertFalse(isAllowedLink("file:///data/data/x"))
        XCTAssertFalse(isAllowedLink("content://x"))
        XCTAssertFalse(isAllowedLink("tel:123"))
        XCTAssertFalse(isAllowedLink("x-apple-data-detectors://1"))
        XCTAssertFalse(isAllowedLink("https://example.test/a b"))
        XCTAssertFalse(isAllowedLink("https://example.test/\u{0000}"))
        XCTAssertFalse(isAllowedLink("https://"))
        XCTAssertFalse(isAllowedLink("https:///pfad"))
        XCTAssertFalse(isAllowedLink("https://example.test:port/"))
        XCTAssertFalse(isAllowedLink("https://example.test/" + String(repeating: "a", count: 2000)))
    }

    func test_hostDesZiels() {
        XCTAssertEqual("example.test", linkHost("https://example.test/pfad?x=1"))
        XCTAssertEqual("example.test", linkHost("HTTPS://Example.TEST:8443/pfad"))
        XCTAssertEqual("boese.example.test", linkHost("https://gut.example.test@boese.example.test/"))
        XCTAssertEqual("boese.example.test", linkHost("https://gut.example.test:x@boese.example.test/"))
        XCTAssertEqual("xn--bcher-kva.example.test", linkHost("https://bücher.example.test/"))
        XCTAssertEqual("xn--mnchen-3ya.example.test", linkHost("https://München.example.test"))
        XCTAssertNil(linkHost("mailto:anna@example.test"))
        XCTAssertNil(linkHost("kein link"))
    }

    func test_punycode() {
        XCTAssertEqual("bcher-kva", punycode("bücher"))
        XCTAssertEqual("mnchen-3ya", punycode("münchen"))
        XCTAssertEqual("80akhbyknj4f", punycode("испытание"))
    }

    func test_adressenAusMailto() {
        XCTAssertEqual(["anna@example.test"], mailtoAddresses("mailto:anna@example.test?subject=Hallo&body=x"))
        XCTAssertEqual(["anna+x@example.test", "ben@example.test"], mailtoAddresses("mailto:anna+x@example.test,ben%40example.test"))
        XCTAssertTrue(mailtoAddresses("mailto:?subject=x").isEmpty)
        XCTAssertTrue(mailtoAddresses("https://example.test").isEmpty)
        XCTAssertTrue(mailtoAddresses("mailto:%zz").isEmpty)
    }

    // --- Ansicht ---

    func test_htmlHatVorrangUndDieTextAnsichtGibtEsAufWunsch() {
        XCTAssertEqual(.html, chooseBodyView(text: "Hallo", html: "<p>Hallo</p>"))
        XCTAssertEqual(.text, chooseBodyView(text: "Hallo", html: "<p>Hallo</p>", preferText: true))
        XCTAssertEqual(.html, chooseBodyView(text: nil, html: "<p>Hallo</p>"))
        XCTAssertEqual(.html, chooseBodyView(text: "  \n", html: "<p>Hallo</p>"))
        // Ohne Textteil bleibt es bei HTML, ohne HTML beim Text, was auch immer gewählt ist.
        XCTAssertEqual(.html, chooseBodyView(text: nil, html: "<p>Hallo</p>", preferText: true))
        XCTAssertEqual(.text, chooseBodyView(text: "Hallo", html: nil))
        XCTAssertEqual(.text, chooseBodyView(text: "Hallo", html: nil, preferText: true))
        XCTAssertEqual(.empty, chooseBodyView(text: nil, html: nil))
        XCTAssertEqual(.empty, chooseBodyView(text: "", html: " "))
        XCTAssertTrue(hasBothBodies(text: "a", html: "<b>a</b>"))
        XCTAssertFalse(hasBothBodies(text: "a", html: nil))
        XCTAssertFalse(hasBothBodies(text: " ", html: "<b>a</b>"))
    }

    func test_langeZitierteVorgaengermailIstEingeklappt() {
        let segments = segmentBody(parseMailText(sample))
        XCTAssertEqual(2, segments.count)
        guard case .own = segments[0], case .quote(let blocks, let collapsed) = segments[1] else { return XCTFail("falsche Abschnitte") }
        XCTAssertTrue(collapsed)
        XCTAssertEqual("EIN KURS FÜR DICH", blocks.first?.text)
    }

    func test_kurzesZitatUndReineZitatMailBleibenOffen() {
        let short = segmentBody(parseMailText("Ja, passt.\n\n> Kommst du morgen?\n\nBis dann"))
        XCTAssertEqual(3, short.count)
        guard case .quote(_, let collapsed) = short[1] else { return XCTFail("kein Zitat") }
        XCTAssertFalse(collapsed)
        let onlyQuote = segmentBody(parseMailText((1...8).map { "> Absatz \($0)" }.joined(separator: "\n>\n")))
        XCTAssertEqual(1, onlyQuote.count)
        guard case .quote(let blocks, let c2) = onlyQuote[0] else { return XCTFail("kein Zitat") }
        XCTAssertEqual(8, blocks.count)
        XCTAssertFalse(c2)
        XCTAssertTrue(segmentBody([]).isEmpty)
    }

    func test_htmlRahmenSetztDieRichtlinieVorDenInhalt() {
        let mail = "<script src=\"https://example.test/x.js\"></script><p>Hallo</p>"
        for dark in [false, true] {
            let page = safeHtmlDocument(mail, dark: dark)
            let csp = page.range(of: "Content-Security-Policy")!.lowerBound
            XCTAssertTrue(csp < page.range(of: mail)!.lowerBound)
            XCTAssertTrue(csp < page.range(of: "<style>")!.lowerBound)
        }
        XCTAssertTrue(safeHtmlCSP.hasPrefix("default-src 'none'"))
        XCTAssertFalse(safeHtmlCSP.contains("script-src"))
        XCTAssertFalse(safeHtmlCSP.contains("http"))
        XCTAssertTrue(safeHtmlCSP.contains("base-uri 'none'") && safeHtmlCSP.contains("form-action 'none'"))
        XCTAssertTrue(safeHtmlDocument("x", dark: true).contains("!important"))
    }

    func test_zeileInGrossbuchstabenGiltAlsZwischentitel() {
        XCTAssertTrue(isHeadingBlock(TextBlock(quoteLevel: 1, text: "EIN KURS FÜR DICH")))
        XCTAssertTrue(isHeadingBlock(TextBlock(quoteLevel: 0, text: "ORGANISATORISCHES")))
        XCTAssertFalse(isHeadingBlock(TextBlock(quoteLevel: 0, text: "Ein Kurs für dich")))
        XCTAssertFalse(isHeadingBlock(TextBlock(quoteLevel: 0, text: "OK")))
        XCTAssertFalse(isHeadingBlock(TextBlock(quoteLevel: 0, text: "12:30 - 14:00")))
        XCTAssertFalse(isHeadingBlock(TextBlock(quoteLevel: 0, text: "ERSTE ZEILE\nZWEITE ZEILE")))
        XCTAssertFalse(isHeadingBlock(TextBlock(quoteLevel: 0, text: String(repeating: "A", count: 61))))
    }
}
