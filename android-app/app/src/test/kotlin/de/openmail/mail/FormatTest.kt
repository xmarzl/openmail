package de.openmail.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.util.Locale

class FormatTest {
    @Test fun `Größen`() {
        assertEquals("512 B", formatSize(512))
        assertEquals("2 KB", formatSize(2048))
        assertEquals("1,5 MB", formatSize(1_572_864))
    }

    @Test fun `Datum in lokaler Zeit`() {
        val s = formatDate("2026-12-14T10:30:00Z", ZoneId.of("Europe/Berlin"), Locale.GERMANY)
        assertTrue(s, s.contains("11:30"))
        assertEquals("kaputt", formatDate("kaputt"))
    }

    @Test fun `Dateinamen ohne Pfad und Sonderzeichen`() {
        assertEquals("passwd", safeFileName("../../etc/passwd"))
        assertEquals("a.pdf", safeFileName("C:\\x\\a.pdf"))
        assertEquals("anhang", safeFileName("..."))
        assertEquals("anhang", safeFileName(""))
        assertEquals("bericht.pdf", safeFileName("be\u0000richt.pdf"))
        assertEquals(100, safeFileName("a".repeat(300)).length)
    }

    @Test fun `Adressen parsen`() {
        val (ok, bad) = parseAddresses("Anna Beispiel <anna@example.test>, bob@example.test; kaputt, <c@example.test>")
        assertEquals(listOf("anna@example.test", "bob@example.test", "c@example.test"), ok.map { it.email })
        assertEquals("Anna Beispiel", ok.first().name)
        assertTrue(bad.contains("kaputt"))
    }

    @Test fun `Antwort nutzt Reply-To und setzt Re und Referenzen`() {
        val orig = detail(replyTo = listOf(Address(null, "antwort@example.test")))
        val r = buildReply(orig, "alice@example.test", all = false)
        assertEquals(listOf("antwort@example.test"), r.to.map { it.email })
        assertEquals("Re: Hallo", r.subject)
        assertEquals("<m2@x>", r.inReplyTo)
        assertEquals(listOf("<m1@x>", "<m2@x>"), r.references)
        assertTrue(r.body.contains("> Zeile eins"))
        assertTrue(r.body.contains("Bob <bob@example.test>"))
    }

    @Test fun `Allen antworten lässt die eigene Adresse und doppelte weg`() {
        val orig = detail(to = listOf(Address(null, "alice@example.test"), Address(null, "carol@example.test")), cc = listOf(Address(null, "bob@example.test")))
        val r = buildReply(orig, "ALICE@example.test", all = true)
        assertEquals(listOf("bob@example.test"), r.to.map { it.email })
        assertEquals(listOf("carol@example.test"), r.cc.map { it.email })
    }

    @Test fun `Re wird nicht verdoppelt`() {
        assertEquals("Re: Hallo", buildReply(detail(subject = "Re: Hallo"), "a@x.test", false).subject)
    }

    private fun detail(
        subject: String = "Hallo",
        replyTo: List<Address> = emptyList(),
        to: List<Address> = emptyList(),
        cc: List<Address> = emptyList(),
    ) = EmailDetail(
        id = "e1", subject = subject, from = listOf(Address("Bob", "bob@example.test")), replyTo = replyTo, to = to, cc = cc,
        receivedAt = "2026-12-14T10:30:00Z", messageId = "<m2@x>", references = listOf("<m1@x>"), seen = true,
        mailboxIds = setOf("inbox"), text = "Zeile eins\nZeile zwei", html = null, attachments = emptyList(),
    )

    @Test fun `Signatur steht mit Trennzeile über dem Zitat und fehlt, wenn keine gesetzt ist`() {
        assertEquals("", withSignature("", "  "))
        assertEquals("text", withSignature("text", ""))
        assertEquals("\n\n-- \nGruß\nAlice\n", withSignature("", " Gruß\nAlice \n"))
        assertEquals("\n\n-- \nGruß\n\nAm 1.1. schrieb Bob:\n> Hallo\n", withSignature("\n\nAm 1.1. schrieb Bob:\n> Hallo\n", "Gruß"))
        assertEquals(null, draftWithSignature(null, ""))
        assertEquals("\n\n-- \nGruß\n", draftWithSignature(null, "Gruß")!!.body)
        val draft = OutgoingMail(to = listOf(Address(null, "bob@example.test")), subject = "S", body = "x")
        assertEquals(draft, draftWithSignature(draft, ""))
        assertEquals("\n\n-- \nGruß\n\nx\n", draftWithSignature(draft, "Gruß")!!.body)
        assertEquals(draft.to, draftWithSignature(draft, "Gruß")!!.to)
    }
}
