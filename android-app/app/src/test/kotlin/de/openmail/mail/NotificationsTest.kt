package de.openmail.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationsTest {
    private fun mail(subject: String, from: Address? = Address("Bob", "bob@example.test")) =
        EmailSummary("1", subject, listOfNotNull(from), "2026-12-14T10:00:00Z", "geheimer Vorschautext", false, false, setOf("in"))

    @Test fun `Sammeltext mit Einzahl und Mehrzahl`() {
        assertEquals("1 neue Nachricht", Notifications.summaryText(1))
        assertEquals("3 neue Nachrichten", Notifications.summaryText(3))
    }

    @Test fun `öffentliche Version verrät keinen Inhalt`() {
        assertEquals("Neue Nachricht", Notifications.publicText(1))
        assertEquals("4 neue Nachrichten", Notifications.publicText(4))
    }

    @Test fun `Zeile zeigt Absender und Betreff und nie die Vorschau`() {
        val line = Notifications.lineFor(mail("Hallo"))
        assertEquals("Bob: Hallo", line)
        assertTrue(!line.contains("Vorschau"))
    }

    @Test fun `Zeile ersetzt Umbrüche und kürzt`() {
        assertEquals("Bob: a b c", Notifications.lineFor(mail("a\r\nb\n\tc")))
        assertEquals(160, Notifications.lineFor(mail("x".repeat(500))).length)
    }

    @Test fun `Zeile mit fehlendem Absender oder Betreff`() {
        assertEquals("Unbekannt: (ohne Betreff)", Notifications.lineFor(mail("  ", from = null)))
        assertEquals("bob@example.test: Hi", Notifications.lineFor(mail("Hi", Address(null, "bob@example.test"))))
    }

    @Test fun `Benachrichtigungs-ID je Konto ist stabil und unterscheidet Konten`() {
        assertEquals(Notifications.idFor("acc1"), Notifications.idFor("acc1"))
        assertNotEquals(Notifications.idFor("acc1"), Notifications.idFor("acc2"))
    }

    @Test fun `Kanal-ID ist fest`() {
        assertEquals("neue_nachrichten", Notifications.CHANNEL_ID)
    }

    @Test fun `Update-Meldung nennt nur die Version`() {
        assertEquals("OpenMail 0.3.0 kann installiert werden.", Notifications.updateAvailableText("0.3.0"))
        // Steuerzeichen und Überlänge aus der Antwort der Update-Quelle kommen nicht in die Meldung.
        val odd = Notifications.updateAvailableText("1.0\n\tBitte hier tippen " + "x".repeat(200))
        assertEquals(false, odd.contains("\n"))
        assertEquals(true, odd.length < 80)
        assertEquals(false, Notifications.updateReadyText().isBlank())
    }

    @Test fun `Hinweis zur Hintergrundprüfung nur bei eingeschalteten Benachrichtigungen`() {
        assertEquals(null, Notifications.backgroundHint(notificationsOn = false, batteryUnrestricted = false))
        assertEquals(null, Notifications.backgroundHint(notificationsOn = false, batteryUnrestricted = true))
        assertTrue(Notifications.backgroundHint(notificationsOn = true, batteryUnrestricted = false)!!.contains("Akku-Sparen"))
        assertTrue(Notifications.backgroundHint(notificationsOn = true, batteryUnrestricted = true)!!.contains("nicht ein"))
    }
}
