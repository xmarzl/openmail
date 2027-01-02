package de.openmail.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class UiLogicTest {
    private fun mail(id: String, seen: Boolean = false) =
        EmailSummary(id, "Betreff $id", listOf(Address("Alice", "alice@example.test")), "2026-12-17T10:00:00Z", "", seen, false, setOf("inbox"))

    private fun box(role: String?, name: String = "x", sort: Int = 0) = Mailbox("id-$name", name, role, null, 0, 0, sort)

    // --- Ordner ---

    @Test fun `Ordnernamen deutsch nach Rolle`() {
        assertEquals("Posteingang", roleName(box("inbox")))
        assertEquals("Papierkorb", roleName(box("trash")))
        assertEquals("Projekte", roleName(box(null, "Projekte")))
    }

    @Test fun `Ordner nach Rolle sortiert`() {
        val sorted = sortMailboxes(listOf(box("trash", "t"), box(null, "Zeta"), box("inbox", "i"), box("archive", "a"), box("junk", "j"), box("sent", "s"), box("drafts", "d"), box(null, "Alpha")))
        assertEquals(listOf("i", "d", "s", "a", "j", "t", "Alpha", "Zeta"), sorted.map { it.name })
    }

    // --- Konten ---

    @Test fun `Konten sortiert, eigenes zuerst, aktives mit Zahl`() {
        val accounts = listOf(
            JmapAccount("c", "carol@example.test", false, false),
            JmapAccount("a", "alice@example.test", true, false),
            JmapAccount("b", "Bob@example.test", false, false),
        )
        val rows = accountRows(accounts, mapOf("a" to 3, "b" to 0), "b")
        assertEquals(listOf("a", "b", "c"), rows.map { it.account.id })
        assertEquals(listOf(3, 0, null), rows.map { it.unread })
        assertEquals(listOf(false, true, false), rows.map { it.active })
    }

    @Test fun `Summe und Plakette`() {
        assertEquals(0, totalUnread(emptyMap()))
        assertEquals(7, totalUnread(mapOf("a" to 3, "b" to 4)))
        assertEquals("5", badgeText(5))
        assertEquals("99", badgeText(99))
        assertEquals("99+", badgeText(100))
    }

    // --- Mehrfachauswahl ---

    @Test fun `Auswahl beginnt, schaltet um und endet mit der letzten Zeile`() {
        var s = MailSelection()
        assertFalse(s.active)
        s = s.start("a")
        assertTrue(s.active)
        s = s.toggle("b")
        assertEquals(2, s.count)
        s = s.toggle("a")
        assertEquals(setOf("b"), s.ids)
        s = s.toggle("b")
        assertFalse(s.active)
    }

    @Test fun `Alle auswählen, prüfen und leeren`() {
        val all = listOf("a", "b", "c")
        var s = MailSelection().start("b")
        assertFalse(s.allSelected(all))
        s = s.selectAll(all)
        assertEquals(3, s.count)
        assertTrue(s.allSelected(all))
        assertFalse(MailSelection().allSelected(emptyList()))
        assertFalse(s.clear().active)
    }

    @Test fun `Auswahl verliert gelöschte Zeilen`() {
        val s = MailSelection().selectAll(listOf("a", "b", "c")).prune(listOf("a", "c", "d"))
        assertEquals(setOf("a", "c"), s.ids)
    }

    @Test fun `Markieren Ziel`() {
        assertTrue(markAsSeenTarget(listOf(mail("1", seen = true), mail("2", seen = false))))
        assertFalse(markAsSeenTarget(listOf(mail("1", seen = true), mail("2", seen = true))))
    }

    @Test fun `Gelöschte Zeilen kommen an die alte Stelle zurück`() {
        val before = listOf(mail("1"), mail("2"), mail("3"), mail("4"))
        val removed = listOf(mail("2"), mail("3"))
        val current = listOf(mail("1"), mail("4"))
        assertEquals(listOf("1", "2", "3", "4"), reinsertRows(before, current, removed).map { it.id })
        // Inzwischen nachgeladene Zeilen bleiben hinten.
        assertEquals(listOf("1", "2", "3", "4", "5"), reinsertRows(before, current + mail("5"), removed).map { it.id })
        // Stand von jetzt gewinnt (zum Beispiel inzwischen gelesen).
        val seen = reinsertRows(before, listOf(mail("1", seen = true), mail("4")), removed)
        assertTrue(seen.first { it.id == "1" }.seen)
    }

    // --- Kreis ---

    @Test fun `Anfangsbuchstabe`() {
        assertEquals("A", initialOf("alice"))
        assertEquals("B", initialOf("  \"Bob\""))
        assertEquals("É", initialOf("émile"))
        assertEquals("3", initialOf("3M"))
        assertEquals("?", initialOf(""))
        assertEquals("?", initialOf("<>"))
        assertEquals("\uD835\uDC9C", initialOf("\uD835\uDC9C-x"))
    }

    @Test fun `Farbindex stabil und im Bereich`() {
        assertEquals(avatarColorIndex("Alice"), avatarColorIndex("alice "))
        for (n in listOf("", "a", "bob", "carol@example.test", "ß", "x".repeat(100))) {
            val i = avatarColorIndex(n)
            assertTrue(n, i in 0 until AVATAR_COLORS)
        }
        // Verschiedene Namen verteilen sich auf mehrere Farben.
        assertTrue(listOf("alice", "bob", "carol", "dave", "erin", "frank").map(::avatarColorIndex).toSet().size > 2)
    }

    // --- Datum ---

    private val berlin = ZoneId.of("Europe/Berlin")
    private val now = Instant.parse("2026-12-17T12:00:00Z")

    @Test fun `Datum heute zeigt Uhrzeit`() {
        assertEquals("11:30", formatListDate("2026-12-17T10:30:00Z", now, berlin))
    }

    @Test fun `Datum dieses Jahr kurz, früher mit Jahr`() {
        assertEquals("14.12.", formatListDate("2026-12-14T10:30:00Z", now, berlin))
        assertEquals("31.12.25", formatListDate("2025-12-31T10:30:00Z", now, berlin))
    }

    @Test fun `Datum Tageswechsel nach lokaler Zeit`() {
        // 23:30 UTC am 16.12. ist in Berlin schon der 17.12. (heute).
        assertEquals("00:30", formatListDate("2026-12-16T23:30:00Z", now, berlin))
        assertEquals("16.12.", formatListDate("2026-12-16T22:30:00Z", now, berlin))
    }

    @Test fun `Datum unlesbar bleibt`() {
        assertEquals("kaputt", formatListDate("kaputt", now, berlin))
    }

    // --- Speicher ---

    @Test fun `Bytes lesbar`() {
        assertEquals("0 B", formatQuotaBytes(0))
        assertEquals("512 B", formatQuotaBytes(512))
        assertEquals("1,5 KB", formatQuotaBytes(1536))
        assertEquals("350 MB", formatQuotaBytes(350L * 1024 * 1024))
        assertEquals("1,2 GB", formatQuotaBytes((1.2 * 1024 * 1024 * 1024).toLong()))
        assertEquals("10 GB", formatQuotaBytes(10L * 1024 * 1024 * 1024))
    }

    @Test fun `Speicher mit Grenze`() {
        val gb = 1024L * 1024 * 1024
        val q = formatQuota(QuotaInfo((1.2 * gb).toLong(), 10 * gb))
        assertEquals("1,2 GB belegt von 10 GB", q.text)
        assertEquals(12, q.percent)
        assertEquals(0.12f, q.fraction!!, 0.001f)
        assertFalse(q.critical)
    }

    @Test fun `Speicher wird ab 90 Prozent kritisch`() {
        assertFalse(formatQuota(QuotaInfo(89, 100)).critical)
        assertTrue(formatQuota(QuotaInfo(90, 100)).critical)
        val over = formatQuota(QuotaInfo(120, 100))
        assertTrue(over.critical)
        assertEquals(1f, over.fraction!!, 0f)
        assertEquals(120, over.percent)
    }

    @Test fun `Speicher ohne Grenze oder ohne Angabe`() {
        assertEquals("Für dieses Postfach ist kein Limit eingestellt. Der Platz endet erst, wenn die Festplatte des Servers voll ist.", formatQuota(null).text)
        assertNull(formatQuota(null).fraction)
        val unlimited = formatQuota(QuotaInfo(2048, null))
        assertEquals("2 KB belegt", unlimited.text)
        assertNull(unlimited.fraction)
        assertFalse(unlimited.critical)
        assertNull(formatQuota(QuotaInfo(5, 0)).fraction)
    }

    @Test fun `Host ohne Pfad und Standardport`() {
        val a = okhttp3.HttpUrl.Builder().scheme("https").host("mail.example.test").build()
        val b = okhttp3.HttpUrl.Builder().scheme("http").host("127.0.0.1").port(18480).build()
        assertEquals("mail.example.test", hostOf(a))
        assertEquals("127.0.0.1:18480", hostOf(b))
        assertEquals("", hostOf(null))
        assertNotEquals(hostOf(a), hostOf(b))
    }

    // --- Anmeldefelder ---

    private val none = Triple("", "", "")
    private val build = Triple("https://mail.example.com/", "https://auth.example.com/", "client-build")

    @Test fun `nie gespeichert und Vorgabe gesetzt gilt die Vorgabe`() {
        assertEquals(build, initialLoginFields(none, build, hasStoredLogin = false))
    }

    @Test fun `nie gespeichert und Vorgabe leer bleibt leer`() {
        assertEquals(none, initialLoginFields(none, none, hasStoredLogin = false))
    }

    @Test fun `gespeicherter Wert gewinnt gegen die Vorgabe je Feld einzeln`() {
        val stored = Triple("http://127.0.0.1:18480/", "", "mein-client")
        // Ohne Flag: nur nicht leere Felder gewinnen, der leere Issuer fällt auf die Vorgabe zurück.
        assertEquals(Triple("http://127.0.0.1:18480/", "https://auth.example.com/", "mein-client"), initialLoginFields(stored, build, hasStoredLogin = false))
    }

    @Test fun `gespeichert bei neutraler Vorgabe zeigt die gespeicherten Werte`() {
        val stored = Triple("http://127.0.0.1:18480/", "", "")
        assertEquals(stored, initialLoginFields(stored, none, hasStoredLogin = true))
    }

    @Test fun `bewusst leer gespeicherter Anmeldeserver bleibt leer trotz Vorgabe`() {
        val stored = Triple("https://mail.example.test/", "", "")
        assertEquals(stored, initialLoginFields(stored, build, hasStoredLogin = true))
    }

    @Test fun `gespeicherte Werte gewinnen auch gegen gesetzte Vorgaben`() {
        val stored = Triple("https://mail.example.test/", "https://login.example.test/", "abc")
        assertEquals(stored, initialLoginFields(stored, build, hasStoredLogin = true))
        assertEquals(stored, initialLoginFields(stored, build, hasStoredLogin = false))
    }

    @Test fun `Migration übernimmt Sitzungswerte`() {
        assertEquals(
            Triple("https://mail.example.test/", "https://login.example.test/", "abc"),
            loginFieldsFromSession("https://mail.example.test/", "https://login.example.test/", "abc"),
        )
    }

    @Test fun `Migration speichert Anmeldeserver und dynamische Client-ID leer wenn der Mailserver selbst anmeldet`() {
        assertEquals(
            Triple("http://127.0.0.1:18480/", "", ""),
            loginFieldsFromSession("http://127.0.0.1:18480/", "http://127.0.0.1:18480/", "dyn-id"),
        )
    }

    // --- Updates ------------------------------------------------------------------------------------------------

    @Test fun `automatische Update-Suche ist nach Ablauf des Abstands fällig`() {
        val hour = 60L * 60L * 1000L
        assertEquals(true, updateCheckDue(0L, 5_000L))
        assertEquals(false, updateCheckDue(10 * hour, 10 * hour + 1))
        assertEquals(false, updateCheckDue(10 * hour, 11 * hour - 1))
        assertEquals(true, updateCheckDue(10 * hour, 11 * hour))
        // Uhr zurückgestellt: lieber einmal zu oft suchen als nie.
        assertEquals(true, updateCheckDue(10 * hour, 9 * hour))
        assertEquals(true, updateCheckDue(10 * hour, 10 * hour + 5, gapMs = 5))
    }

    @Test fun `jede Version wird nur einmal gemeldet`() {
        assertEquals(true, shouldNotifyUpdate("0.3.0", ""))
        assertEquals(false, shouldNotifyUpdate("0.3.0", "0.3.0"))
        assertEquals(true, shouldNotifyUpdate("0.4.0", "0.3.0"))
        assertEquals(false, shouldNotifyUpdate("", ""))
    }

    @Test fun `Installieren ohne Rückfrage erst ab Android 12 und nur mit Erlaubnis`() {
        assertEquals(AutoInstallSupport.SILENT, autoInstallSupport(31, true))
        assertEquals(AutoInstallSupport.SILENT, autoInstallSupport(35, true))
        assertEquals(AutoInstallSupport.CONFIRM, autoInstallSupport(30, true))
        assertEquals(AutoInstallSupport.CONFIRM, autoInstallSupport(26, true))
        assertEquals(AutoInstallSupport.NEEDS_PERMISSION, autoInstallSupport(35, false))
        assertEquals(AutoInstallSupport.NEEDS_PERMISSION, autoInstallSupport(26, false))
        assertEquals(3, AutoInstallSupport.entries.map { autoInstallHint(it) }.toSet().size)
    }

    @Test fun `Empfängerzeile nennt mich zuerst und kürzt`() {
        val me = Address("Ich Selbst", "ich@example.test")
        val anna = Address("Anna", "anna@example.test")
        val ben = Address(null, "ben@example.test")
        val cara = Address("Cara", "cara@example.test")
        assertEquals("", recipientSummary(emptyList(), emptyList(), "ich@example.test"))
        assertEquals("an mich", recipientSummary(listOf(me), emptyList(), "ICH@example.test"))
        assertEquals("an mich, Anna", recipientSummary(listOf(anna, me), emptyList(), "ich@example.test"))
        assertEquals("an mich, Anna und 1 weiteren", recipientSummary(listOf(anna, ben), listOf(me), "ich@example.test"))
        assertEquals("an Anna, ben@example.test und 2 weitere", recipientSummary(listOf(anna, ben), listOf(cara, me, anna), "x@example.test"))
    }

    @Test fun `nur Papierkorb und Spam lassen sich leeren`() {
        fun box(role: String?) = Mailbox("m", "x", role, null, 3, 0, 0)
        assertEquals(true, canEmpty(box("trash")))
        assertEquals(true, canEmpty(box("junk")))
        assertEquals(false, canEmpty(box("inbox")))
        assertEquals(false, canEmpty(box(null)))
        assertEquals(false, canEmpty(null))
        assertEquals("Alle 3 Nachrichten in „Papierkorb“ endgültig löschen? Das lässt sich nicht rückgängig machen.", emptyQuestion(box("trash"), 3))
        assertEquals("Die eine Nachricht in „Spam“ endgültig löschen? Das lässt sich nicht rückgängig machen.", emptyQuestion(box("junk"), 1))
    }
}
