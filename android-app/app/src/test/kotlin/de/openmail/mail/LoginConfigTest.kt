package de.openmail.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class LoginConfigTest {
    private val release = ServerPolicy(allowCleartext = false)
    private val debug = ServerPolicy(allowCleartext = true)

    @Test fun `Mailserver und Anmeldeserver sind getrennt`() {
        val c = LoginConfig.resolve("https://mail.example.test", "https://auth.example.test", "openmail-android", release)
        assertEquals("https://mail.example.test/", c.mailUrl.toString())
        assertEquals("https://auth.example.test/", c.issuerUrl.toString())
        assertEquals("openmail-android", c.clientId)
    }

    @Test fun `leerer Anmeldeserver heißt Mailserver meldet selbst an`() {
        val c = LoginConfig.resolve("mail.example.test", "", "", release)
        assertEquals(c.mailUrl, c.issuerUrl)
        assertNull(c.clientId)
    }

    @Test fun `Eingaben ohne Schema werden zu https`() {
        val c = LoginConfig.resolve("mail.example.test", "auth.example.test", " cid ", release)
        assertEquals("https://auth.example.test/", c.issuerUrl.toString())
        assertEquals("cid", c.clientId)
    }

    @Test fun `Klartext beim Anmeldeserver ist im Release verboten`() {
        assertThrows(InvalidServerException::class.java) { LoginConfig.resolve("https://mail.example.test", "http://auth.example.test", "x", release) }
    }

    @Test fun `Dev-Instanz bleibt möglich`() {
        val c = LoginConfig.resolve("127.0.0.1:18480", "", "", debug)
        assertEquals("http://127.0.0.1:18480/", c.mailUrl.toString())
        assertEquals(c.mailUrl, c.issuerUrl)
    }

    @Test fun `leerer Mailserver wird abgelehnt`() {
        assertThrows(InvalidServerException::class.java) { LoginConfig.resolve("", "https://auth.example.test", "x", release) }
    }
}
