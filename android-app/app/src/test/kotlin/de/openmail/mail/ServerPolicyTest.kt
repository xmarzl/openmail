package de.openmail.mail

import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ServerPolicyTest {
    private val release = ServerPolicy(allowCleartext = false)
    private val debug = ServerPolicy(allowCleartext = true)

    @Test fun `ohne Schema gilt https`() {
        assertEquals("https://mail.example.test/", release.normalize("mail.example.test").toString())
    }

    @Test fun `Release lehnt http ab auch bei Loopback`() {
        assertThrows(InvalidServerException::class.java) { release.normalize("http://127.0.0.1:18480") }
        assertThrows(InvalidServerException::class.java) { release.normalize("http://mail.example.test") }
    }

    @Test fun `Debug erlaubt http nur zu lokalen Hosts`() {
        assertEquals("http://10.0.2.2:18480/", debug.normalize("10.0.2.2:18480").toString())
        assertEquals("http://127.0.0.1:18480/", debug.normalize("http://127.0.0.1:18480").toString())
        assertThrows(InvalidServerException::class.java) { debug.normalize("http://mail.example.test") }
        assertThrows(InvalidServerException::class.java) { debug.normalize("http://192.168.1.5") }
    }

    @Test fun `Zugangsdaten in der Adresse sind nie erlaubt`() {
        assertThrows(InvalidServerException::class.java) { release.normalize("https://user:pw@mail.example.test") }
    }

    @Test fun `andere Schemas und leere Eingabe werden abgelehnt`() {
        assertThrows(InvalidServerException::class.java) { release.normalize("ftp://mail.example.test") }
        assertThrows(InvalidServerException::class.java) { release.normalize("  ") }
    }

    @Test fun `Debug legt lokalen Host aus der Serverantwort auf die Basisadresse`() {
        val base = "http://10.0.2.2:18480/".toHttpUrl()
        assertEquals("http://10.0.2.2:18480/jmap", debug.adopt("http://127.0.0.1:18480/jmap", base).toString())
    }

    @Test fun `Release nimmt nur https aus der Serverantwort`() {
        val base = "https://mail.example.test/".toHttpUrl()
        assertEquals("https://auth.example.test/token", release.adopt("https://auth.example.test/token", base).toString())
        assertThrows(InvalidServerException::class.java) { release.adopt("http://mail.example.test/jmap", base) }
    }

    @Test fun `Debug lässt fremden Klartext-Host aus der Serverantwort nicht zu`() {
        val base = "http://10.0.2.2:18480/".toHttpUrl()
        assertThrows(InvalidServerException::class.java) { debug.adopt("http://evil.example.test/jmap", base) }
    }
}
