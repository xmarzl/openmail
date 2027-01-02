package de.openmail.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MailTextTest {
    /** Nachbildung einer Mail, wie ein Webmailer sie aus HTML erzeugt: format=flowed, Zitat, Fußnoten-Links. Nur Testdaten. */
    private val sample = listOf(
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
    ).joinToString("\r\n")

    private fun TextBlock.linkTexts() = links.map { text.substring(it.start, it.end) to it.url }

    // --- parseMailText ------------------------------------------------------------------------------------------

    @Test fun `weiche Umbrüche werden zusammengefügt`() {
        val blocks = parseMailText(sample)
        assertEquals("Hallo, wir sind Anna und Ben vom Testverein und wir möchten einen ganz besonderen Kurs anbieten!", blocks[0].text)
        assertEquals(
            "Anna ist geprüfte Kursleiterin. Mit diesem Ansatz unterstützt sie Menschen dabei, wieder mehr zu lesen und in Ruhe zu schreiben. Das klappt erstaunlich gut.",
            blocks[2].text,
        )
        assertTrue(blocks.none { it.text.contains("  ") })
    }

    @Test fun `Leerzeilen trennen Absätze und Listenzeilen bleiben einzeln`() {
        val texts = parseMailText(sample).map { it.text }
        assertEquals("Eine Kombination aus Lesen und Schreiben.", texts[1])
        assertEquals("-bis zu 20 Teilnehmern", texts[3])
        assertEquals("-30 Euro pro Person", texts[4])
        assertEquals("Liebe Grüße von Anna und Ben", texts[5])
        assertTrue(texts.none { it.isBlank() })
    }

    @Test fun `führende Tabs der Signatur entfallen`() {
        val texts = parseMailText(sample).map { it.text }
        assertEquals("Anna Beispiel", texts[6])
        assertEquals("Lesen · Schreiben", texts[7])
    }

    @Test fun `Zitate verlieren das Zeichen und bekommen eine Ebene`() {
        val blocks = parseMailText(sample)
        val own = blocks.filter { it.quoteLevel == 0 }
        val quoted = blocks.filter { it.quoteLevel == 1 }
        assertEquals("Am 29.12.2026 08:49, schrieb Anna:", own.last().text)
        assertEquals("EIN KURS FÜR DICH", quoted.first().text)
        assertEquals(
            "Wir, Anna und Ben, laden dich zu einem besonderen Kurs ein: einem Kurs für dich selbst. Zu deinen Büchern und in die Ruhe des gegenwärtigen Moments.",
            quoted[1].text,
        )
        assertTrue(blocks.none { it.text.startsWith(">") })
        assertEquals(setOf(0, 1), blocks.map { it.quoteLevel }.toSet())
    }

    @Test fun `einzelne Aufzählungszeichen wandern zur nächsten Zeile`() {
        val quoted = parseMailText(sample).filter { it.quoteLevel == 1 }.map { it.text }
        assertTrue(quoted.contains("• Dauer: 90 Minuten\n• Gruppengröße: 10-25 Personen"))
        assertTrue(quoted.none { it.trim() == "*" })
    }

    @Test fun `Fußnote wird aufgelöst und der Block entfällt`() {
        val blocks = parseMailText(sample)
        assertTrue(blocks.none { it.text.contains("Links:") || it.text.contains("[1]") || it.text.contains("------") })
        val own = blocks.first { it.quoteLevel == 0 && it.text == "kurse.example.test" }
        assertEquals(listOf("kurse.example.test" to "https://kurse.example.test"), own.linkTexts())
        val quoted = blocks.last()
        assertEquals(1, quoted.quoteLevel)
        assertEquals(listOf("kurse.example.test" to "https://kurse.example.test"), quoted.linkTexts())
    }

    @Test fun `Fußnote zeigt das echte Ziel auch bei anderem Linktext`() {
        val blocks = parseMailText("Bitte hier anmelden [1].\n\nLinks:\n------\n[1] https://anderswo.example.test/login\n")
        assertEquals(1, blocks.size)
        assertEquals("Bitte hier anmelden.", blocks[0].text)
        assertEquals(listOf("anmelden" to "https://anderswo.example.test/login"), blocks[0].linkTexts())
    }

    @Test fun `unklarer Fußnotenblock bleibt unverändert`() {
        // Fremde Zeile im Block.
        val a = parseMailText("Siehe Seite [1]\n\nLinks:\n[1] https://a.example.test\nund noch etwas")
        assertTrue(a.any { it.text.contains("[1]") } && a.any { it.text.contains("Links:") })
        // Unerlaubtes Ziel.
        val b = parseMailText("Siehe Seite [1]\n\nLinks:\n[1] javascript:alert(1)")
        assertTrue(b.any { it.text.contains("Links:") })
        assertTrue(b.flatMap { it.links }.isEmpty())
        // Nummer ohne Verweis im Text: Der Link ginge sonst verloren.
        val c = parseMailText("Siehe Seite [1]\n\nLinks:\n[1] https://a.example.test\n[2] https://b.example.test")
        assertTrue(c.any { it.text.contains("Links:") })
        assertEquals(listOf("https://a.example.test", "https://b.example.test"), c.flatMap { it.links }.map { it.url })
    }

    @Test fun `Verweis ohne Wort davor bleibt als Link stehen`() {
        val blocks = parseMailText("[1] ist die Seite\n\nLinks:\n[1] https://a.example.test")
        assertEquals("[1] ist die Seite", blocks.single().text)
        assertEquals(listOf("[1]" to "https://a.example.test"), blocks.single().linkTexts())
    }

    @Test fun `fest umbrochener Text ohne Leerzeichen am Zeilenende wird zusammengefügt`() {
        val raw = listOf(
            "Dies ist ein langer Absatz, den das Mailprogramm des Absenders hart nach",
            "zweiundsiebzig Zeichen umbrochen hat, ohne ein Leerzeichen am Ende der",
            "Zeile zu lassen.",
            "Viele Grüße",
            "Anna",
        ).joinToString("\n")
        val block = parseMailText(raw).single()
        assertEquals(
            "Dies ist ein langer Absatz, den das Mailprogramm des Absenders hart nach zweiundsiebzig Zeichen umbrochen hat, ohne ein Leerzeichen am Ende der Zeile zu lassen.\nViele Grüße\nAnna",
            block.text,
        )
    }

    @Test fun `kurze Zeilen und Listen werden nicht zusammengefügt`() {
        val raw = listOf(
            "Dies ist ein langer Absatz, den das Mailprogramm des Absenders hart nach",
            "- erster Punkt der Liste",
            "- zweiter Punkt der Liste",
            "1. nummeriert",
            "Kurz:",
            "https://example.test/ein/sehr/langer/pfad/der/nicht/mehr/in/die/zeile/passt",
        ).joinToString("\n")
        assertEquals(
            listOf(
                "Dies ist ein langer Absatz, den das Mailprogramm des Absenders hart nach",
                "• erster Punkt der Liste",
                "• zweiter Punkt der Liste",
                "1. nummeriert",
                "Kurz:",
                "https://example.test/ein/sehr/langer/pfad/der/nicht/mehr/in/die/zeile/passt",
            ),
            parseMailText(raw).single().text.split("\n"),
        )
    }

    @Test fun `nicht umbrochene Mail bleibt Zeile für Zeile`() {
        val long = "Dieser Absatz steht in einer einzigen sehr langen Zeile, weil das Mailprogramm gar nicht umbricht und alles dem Empfänger überlässt."
        val raw = "$long\nDiese Zeile hat mit ihren gut sechzig Zeichen fast die volle Breite.\nNächste Zeile"
        assertEquals(3, parseMailText(raw).single().text.split("\n").size)
    }

    @Test fun `Signaturtrenner bleibt eigene Zeile`() {
        val block = parseMailText("Bis bald \nund danke\n-- \nAnna Beispiel\nTestverein").single()
        assertEquals("Bis bald und danke\n--\nAnna Beispiel\nTestverein", block.text)
    }

    @Test fun `verschachtelte Zitate`() {
        val blocks = parseMailText("Antwort\n> eins\n>> zwei \n>> weiter\n> > auch zwei\n>wieder eins")
        assertEquals(
            listOf(0 to "Antwort", 1 to "eins", 2 to "zwei weiter\nauch zwei", 1 to "wieder eins"),
            blocks.map { it.quoteLevel to it.text },
        )
    }

    @Test fun `leerer Text ergibt keine Absätze`() {
        assertTrue(parseMailText("").isEmpty())
        assertTrue(parseMailText("\n \n\t\n").isEmpty())
    }

    @Test fun `Links im Absatz stehen an der richtigen Stelle`() {
        val block = parseMailText("Mehr unter https://example.test/a \nund per Mail an anna@example.test.").single()
        assertEquals("Mehr unter https://example.test/a und per Mail an anna@example.test.", block.text)
        assertEquals(
            listOf("https://example.test/a" to "https://example.test/a", "anna@example.test" to "mailto:anna@example.test"),
            block.linkTexts(),
        )
    }

    // --- findLinks ----------------------------------------------------------------------------------------------

    private fun links(text: String) = findLinks(text).map { text.substring(it.start, it.end) to it.url }

    @Test fun `http und https werden erkannt`() {
        assertEquals(
            listOf("https://example.test/a?b=1&c=2#d" to "https://example.test/a?b=1&c=2#d", "http://example.test" to "http://example.test"),
            links("Siehe https://example.test/a?b=1&c=2#d und http://example.test"),
        )
        assertEquals(listOf("HTTPS://Example.test/A" to "https://Example.test/A"), links("HTTPS://Example.test/A"))
    }

    @Test fun `www wird zu https`() {
        assertEquals(listOf("www.example.test/seite" to "https://www.example.test/seite"), links("Auf www.example.test/seite steht mehr"))
        assertTrue(links("www. und www.x").isEmpty())
    }

    @Test fun `Mailadressen werden zu mailto`() {
        assertEquals(listOf("anna.b+liste@example.test" to "mailto:anna.b+liste@example.test"), links("Schreib an anna.b+liste@example.test!"))
        assertEquals(listOf("mailto:anna@example.test" to "mailto:anna@example.test"), links("<mailto:anna@example.test>"))
        assertTrue(links("kein@ und @keins und a@b").isEmpty())
    }

    @Test fun `Satzzeichen und Klammern am Ende gehören nicht dazu`() {
        assertEquals(listOf("https://example.test/a"), links("Siehe https://example.test/a.").map { it.first })
        assertEquals(listOf("https://example.test/a"), links("(siehe https://example.test/a)").map { it.first })
        assertEquals(listOf("https://example.test/a"), links("„https://example.test/a“, oder?").map { it.first })
        assertEquals(listOf("https://example.test/a"), links("<https://example.test/a>").map { it.first })
        assertEquals(listOf("https://example.test/wiki/Seite_(Begriff)"), links("https://example.test/wiki/Seite_(Begriff)").map { it.first })
        assertEquals(listOf("https://example.test/a"), links("https://example.test/a!?…").map { it.first })
    }

    @Test fun `andere Schemata werden nie zum Link`() {
        assertTrue(links("javascript:alert(1) file:///etc/passwd intent://x#Intent;end ftp://example.test tel:123 data:text/html,x").isEmpty())
        assertTrue(links("https:// http://").isEmpty())
    }

    @Test fun `Adresse in einer URL zählt nur einmal`() {
        assertEquals(listOf("https://example.test/u/anna@example.test"), links("https://example.test/u/anna@example.test").map { it.first })
    }

    @Test fun `erlaubte Ziele`() {
        assertTrue(isAllowedLink("https://example.test/a"))
        assertTrue(isAllowedLink("HTTP://example.test"))
        assertTrue(isAllowedLink("mailto:anna@example.test"))
        assertFalse(isAllowedLink("javascript:alert(1)"))
        assertFalse(isAllowedLink("intent://example.test#Intent;scheme=https;end"))
        assertFalse(isAllowedLink("file:///data/data/x"))
        assertFalse(isAllowedLink("content://x"))
        assertFalse(isAllowedLink("https://example.test/a b"))
        assertFalse(isAllowedLink("https://example.test/\u0000"))
        assertFalse(isAllowedLink("https://"))
        assertFalse(isAllowedLink("https://example.test/" + "a".repeat(2000)))
    }

    @Test fun `Host des Ziels`() {
        assertEquals("example.test", linkHost("https://example.test/pfad?x=1"))
        assertEquals("boese.example.test", linkHost("https://gut.example.test@boese.example.test/"))
        assertEquals("xn--bcher-kva.example.test", linkHost("https://bücher.example.test/"))
        assertNull(linkHost("mailto:anna@example.test"))
        assertNull(linkHost("kein link"))
    }

    @Test fun `Adressen aus mailto`() {
        assertEquals(listOf("anna@example.test"), mailtoAddresses("mailto:anna@example.test?subject=Hallo&body=x"))
        assertEquals(listOf("anna+x@example.test", "ben@example.test"), mailtoAddresses("mailto:anna+x@example.test,ben%40example.test"))
        assertTrue(mailtoAddresses("mailto:?subject=x").isEmpty())
        assertTrue(mailtoAddresses("https://example.test").isEmpty())
        assertTrue(mailtoAddresses("mailto:%zz").isEmpty())
    }

    // --- Ansicht ------------------------------------------------------------------------------------------------

    @Test fun `HTML hat Vorrang und die Text-Ansicht gibt es auf Wunsch`() {
        assertEquals(BodyView.HTML, chooseBodyView("Hallo", "<p>Hallo</p>"))
        assertEquals(BodyView.TEXT, chooseBodyView("Hallo", "<p>Hallo</p>", preferText = true))
        assertEquals(BodyView.HTML, chooseBodyView(null, "<p>Hallo</p>"))
        assertEquals(BodyView.HTML, chooseBodyView("  \n", "<p>Hallo</p>"))
        // Ohne Textteil bleibt es bei HTML, ohne HTML beim Text, was auch immer gewählt ist.
        assertEquals(BodyView.HTML, chooseBodyView(null, "<p>Hallo</p>", preferText = true))
        assertEquals(BodyView.TEXT, chooseBodyView("Hallo", null))
        assertEquals(BodyView.TEXT, chooseBodyView("Hallo", null, preferText = true))
        assertEquals(BodyView.EMPTY, chooseBodyView(null, null))
        assertEquals(BodyView.EMPTY, chooseBodyView("", " "))
        assertTrue(hasBothBodies("a", "<b>a</b>"))
        assertFalse(hasBothBodies("a", null))
        assertFalse(hasBothBodies(" ", "<b>a</b>"))
    }

    @Test fun `lange zitierte Vorgängermail ist eingeklappt`() {
        val segments = segmentBody(parseMailText(sample))
        assertEquals(2, segments.size)
        assertTrue(segments[0] is BodySegment.Own)
        val quote = segments[1] as BodySegment.Quote
        assertTrue(quote.collapsed)
        assertEquals("EIN KURS FÜR DICH", quote.blocks.first().text)
    }

    @Test fun `kurzes Zitat und reine Zitat-Mail bleiben offen`() {
        val short = segmentBody(parseMailText("Ja, passt.\n\n> Kommst du morgen?\n\nBis dann"))
        assertEquals(3, short.size)
        assertFalse((short[1] as BodySegment.Quote).collapsed)
        val onlyQuote = segmentBody(parseMailText((1..8).joinToString("\n>\n") { "> Absatz $it" }))
        assertFalse((onlyQuote.single() as BodySegment.Quote).collapsed)
        assertTrue(segmentBody(emptyList()).isEmpty())
    }

    @Test fun `HTML-Rahmen setzt die Richtlinie vor den Inhalt`() {
        val mail = "<script src=\"https://example.test/x.js\"></script><p>Hallo</p>"
        for (dark in listOf(false, true)) {
            val page = safeHtmlDocument(mail, dark)
            val csp = page.indexOf("Content-Security-Policy")
            assertTrue(csp in 0 until page.indexOf(mail))
            assertTrue(csp < page.indexOf("<style>"))
        }
        assertTrue(SAFE_HTML_CSP.startsWith("default-src 'none'"))
        assertFalse(SAFE_HTML_CSP.contains("script-src"))
        assertFalse(SAFE_HTML_CSP.contains("http"))
        assertTrue(SAFE_HTML_CSP.contains("base-uri 'none'") && SAFE_HTML_CSP.contains("form-action 'none'"))
        assertTrue(safeHtmlDocument("x", dark = true).contains("!important"))
    }

    @Test fun `Zeile in Großbuchstaben gilt als Zwischentitel`() {
        assertTrue(isHeadingBlock(TextBlock(1, "EIN KURS FÜR DICH")))
        assertTrue(isHeadingBlock(TextBlock(0, "ORGANISATORISCHES")))
        assertFalse(isHeadingBlock(TextBlock(0, "Ein Kurs für dich")))
        assertFalse(isHeadingBlock(TextBlock(0, "OK")))
        assertFalse(isHeadingBlock(TextBlock(0, "12:30 - 14:00")))
        assertFalse(isHeadingBlock(TextBlock(0, "ERSTE ZEILE\nZWEITE ZEILE")))
        assertFalse(isHeadingBlock(TextBlock(0, "A".repeat(61))))
    }

    // --- Bilder und Anhänge ------------------------------------------------------------------------------------

    private fun part(blob: String, type: String, disposition: String?, cid: String?, name: String? = "datei") =
        BodyPart(blob, name, type, 100, disposition, cid)

    @Test fun `eingebettetes Bild ist kein Anhang`() {
        val html = """<p>Logo: <img src="cid:logo@x"></p>"""
        val parts = splitParts(listOf(part("b1", "image/png", "inline", "<logo@x>"), part("b2", "application/pdf", "attachment", null, "a.pdf")), html)
        assertEquals(listOf(Attachment("b2", "a.pdf", "application/pdf", 100)), parts.attachments)
        assertEquals(listOf(InlineImage("logo@x", "b1", "image/png", 100)), parts.inline)
    }

    @Test fun `Bild mit Content-ID zählt als eingebettet wenn das HTML es zeigt oder es inline markiert ist`() {
        assertEquals(1, splitParts(listOf(part("b", "image/jpeg", "attachment", "foto")), """<img src='CID:foto'>""").inline.size)
        assertEquals(1, splitParts(listOf(part("b", "image/jpeg", "inline", "foto")), "<p>ohne Verweis</p>").inline.size)
        assertEquals(0, splitParts(listOf(part("b", "image/jpeg", "attachment", "foto")), "<p>ohne Verweis</p>").inline.size)
    }

    @Test fun `ohne HTML-Teil und ohne Content-ID bleibt alles Anhang`() {
        assertEquals(1, splitParts(listOf(part("b", "image/png", "inline", "logo")), null).attachments.size)
        assertEquals(1, splitParts(listOf(part("b", "image/png", "inline", null)), "<p>x</p>").attachments.size)
        assertEquals(1, splitParts(listOf(part("b", "application/pdf", "inline", "doc")), """<a href="cid:doc">x</a>""").attachments.size)
        assertEquals("anhang", splitParts(listOf(part("b", "application/pdf", null, null, null)), null).attachments.single().name)
    }

    @Test fun `cid-Verweise werden durch geladene Bilder ersetzt, unbekannte bleiben`() {
        val html = """<img src="cid:a"><img src='cid:b'><td background=cid:a>"""
        val out = embedInlineImages(html, mapOf("a" to "data:image/png;base64,QQ=="))
        assertEquals("""<img src="data:image/png;base64,QQ=="><img src='cid:b'><td background=data:image/png;base64,QQ==>""", out)
        assertEquals(html, embedInlineImages(html, emptyMap()))
        assertEquals(setOf("a", "b"), referencedCids(html))
    }

    @Test fun `nur ungefährliche Bildtypen werden eingebettet`() {
        assertTrue(isInlineImageType("image/PNG"))
        assertTrue(isInlineImageType("image/jpeg"))
        assertFalse(isInlineImageType("image/svg+xml"))
        assertFalse(isInlineImageType("text/html"))
    }

    @Test fun `Bilder aus dem Internet werden erkannt`() {
        assertTrue(hasRemoteImages("""<img alt="x" src="https://example.test/a.png">"""))
        assertTrue(hasRemoteImages("""<IMG SRC=http://example.test/pixel.gif>"""))
        assertTrue(hasRemoteImages("""<td style="background:url('https://example.test/b.png')">"""))
        assertTrue(hasRemoteImages("""<table background="https://example.test/b.png">"""))
        assertFalse(hasRemoteImages("""<img src="cid:logo"><img src="data:image/png;base64,QQ=="><a href="https://example.test">x</a>"""))
        assertFalse(hasRemoteImages(null))
    }

    @Test fun `Richtlinie erlaubt Bilder über HTTPS nur auf Wunsch und nie Skripte`() {
        val off = safeHtmlDocument("<p>x</p>", dark = false)
        val on = safeHtmlDocument("<p>x</p>", dark = false, remoteImages = true)
        assertTrue(off.contains("img-src data:;"))
        assertFalse(off.contains("https:"))
        assertTrue(on.contains("img-src data: https:;"))
        for (doc in listOf(off, on)) {
            assertTrue(doc.contains("default-src 'none'"))
            assertFalse(doc.contains("script-src"))
            assertFalse(doc.contains("http:"))
            assertTrue(doc.contains("no-referrer"))
        }
    }
}
