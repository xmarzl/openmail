package de.openmail.desktop

import de.openmail.mail.StoredSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FakeKeyring(private val maxLength: Int = Int.MAX_VALUE) : KeyringBackend {
    val entries = mutableMapOf<String, String>()
    var reads = 0
    override fun get(key: String): String? { reads++; return entries[key] }
    override fun set(key: String, value: String) {
        require(value.length <= maxLength) { "Eintrag zu lang für den Schlüsselbund" }
        entries[key] = value
    }
    override fun delete(key: String) { entries.remove(key) }
}

class KeyringSecretStoreTest {
    private val session = StoredSession("https://mail.example.test/", "https://auth.example.test/", "client-1", "zugang", "erneuern")

    @Test fun `speichert und liest die Sitzung`() {
        val ring = FakeKeyring()
        KeyringSecretStore(ring).save(session)
        assertEquals(session, KeyringSecretStore(ring).load())
    }

    @Test fun `leerer Schlüsselbund ergibt keine Sitzung`() {
        assertNull(KeyringSecretStore(FakeKeyring()).load())
    }

    @Test fun `lange Tokens werden in Stücke geteilt die in einen Windows-Eintrag passen`() {
        val ring = FakeKeyring(maxLength = 1280)
        val long = session.copy(accessToken = "a".repeat(5000), refreshToken = "r".repeat(3000))
        KeyringSecretStore(ring).save(long)
        assertTrue(ring.entries.size > 8)
        assertEquals(long, KeyringSecretStore(ring).load())
    }

    @Test fun `kürzere Sitzung räumt alte Stücke weg`() {
        val ring = FakeKeyring()
        val store = KeyringSecretStore(ring, chunkSize = 50)
        store.save(session.copy(accessToken = "a".repeat(500)))
        val before = ring.entries.size
        store.save(session)
        assertTrue(ring.entries.size < before)
        assertEquals(session, KeyringSecretStore(ring, chunkSize = 50).load())
    }

    @Test fun `clear löscht alle Einträge`() {
        val ring = FakeKeyring()
        val store = KeyringSecretStore(ring, chunkSize = 40)
        store.save(session)
        store.clear()
        assertTrue(ring.entries.isEmpty())
        assertNull(store.load())
        assertNull(KeyringSecretStore(ring).load())
    }

    @Test fun `fehlendes Stück oder kaputter Inhalt ergibt keine Sitzung`() {
        val ring = FakeKeyring()
        KeyringSecretStore(ring, chunkSize = 40).save(session)
        ring.entries.remove("session.1")
        assertNull(KeyringSecretStore(ring, chunkSize = 40).load())
        val broken = FakeKeyring().apply { entries["session"] = "v1:1"; entries["session.0"] = "kein json" }
        assertNull(KeyringSecretStore(broken).load())
    }

    @Test fun `wiederholtes Lesen fragt den Schlüsselbund nicht erneut`() {
        val ring = FakeKeyring()
        val store = KeyringSecretStore(ring)
        store.save(session)
        ring.reads = 0
        repeat(5) { assertEquals(session, store.load()) }
        assertEquals(0, ring.reads)
    }

    @Test fun `Tokens stehen nicht in toString`() {
        assertFalse(session.toString().contains("zugang"))
        assertFalse(session.toString().contains("erneuern"))
    }
}

class DesktopSettingsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `Vorgaben ohne Datei`() {
        val s = DesktopSettings(File(tmp.root, "x/einstellungen.properties"))
        assertTrue(s.notificationsEnabled)
        assertEquals(5, s.syncIntervalMinutes)
        assertFalse(s.hasStoredLogin)
        assertEquals("", s.lastLoginMail)
    }

    @Test fun `Werte überleben einen Neustart`() {
        val f = File(tmp.root, "einstellungen.properties")
        DesktopSettings(f).apply {
            notificationsEnabled = false
            syncIntervalMinutes = 30
            saveLogin("mail.example.test", "", "")
        }
        val s = DesktopSettings(f)
        assertFalse(s.notificationsEnabled)
        assertEquals(30, s.syncIntervalMinutes)
        assertTrue(s.hasStoredLogin)
        assertEquals("mail.example.test", s.lastLoginMail)
        assertEquals("", s.lastLoginIssuer)
    }

    @Test fun `Prüfabstand rastet auf erlaubte Werte`() {
        assertEquals(1, DesktopSettings.normalizeInterval(0))
        assertEquals(5, DesktopSettings.normalizeInterval(7))
        assertEquals(15, DesktopSettings.normalizeInterval(20))
        assertEquals(30, DesktopSettings.normalizeInterval(999))
    }

    @Test fun `in der Datei stehen keine Tokens`() {
        val f = File(tmp.root, "einstellungen.properties")
        DesktopSettings(f).saveLogin("mail.example.test", "auth.example.test", "openmail")
        val text = f.readText()
        assertFalse(text.contains("access", ignoreCase = true))
        assertFalse(text.contains("refresh", ignoreCase = true))
    }
}

class HtmlTextTest {
    @Test fun `Skripte Stile und Bilder verschwinden`() {
        val text = htmlToText("<html><head><style>p{color:red}</style><script>alert('x')</script></head><body><p>Hallo <b>Welt</b></p><img src=\"https://zaehler.example.test/p.gif\"></body></html>")
        assertEquals("Hallo Welt", text)
    }

    @Test fun `Absätze und Zeilenumbrüche bleiben`() {
        assertEquals("Eins\n\nZwei\nDrei", htmlToText("<p>Eins</p><p>Zwei<br>Drei</p>"))
    }

    @Test fun `Linkziel steht hinter dem Linktext`() {
        assertEquals("Zur Rechnung (https://bank.example.test/x)", htmlToText("<a href=\"https://bank.example.test/x\">Zur Rechnung</a>"))
    }

    @Test fun `Linkziel zeigt die Täuschung wenn der Text eine andere Adresse nennt`() {
        val text = htmlToText("<a href=\"https://boese.example.test/\">https://bank.example.test/</a>")
        assertTrue(text.contains("(https://boese.example.test/)"))
    }

    @Test fun `gleicher Text und Ziel werden nicht doppelt gezeigt und Skript-Links nie`() {
        assertEquals("https://a.example.test/", htmlToText("<a href=\"https://a.example.test/\">https://a.example.test/</a>"))
        assertEquals("klick", htmlToText("<a href=\"javascript:alert(1)\">klick</a>"))
    }

    @Test fun `Listen werden lesbar`() {
        assertEquals("- Brot\n- Milch", htmlToText("<ul><li>Brot</li><li>Milch</li></ul>"))
    }
}

class DownloadsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `vorhandene Dateien werden nie überschrieben`() {
        assertEquals("bericht.pdf", uniqueTarget(tmp.root, "bericht.pdf").name)
        File(tmp.root, "bericht.pdf").writeText("1")
        assertEquals("bericht (1).pdf", uniqueTarget(tmp.root, "bericht.pdf").name)
        File(tmp.root, "bericht (1).pdf").writeText("2")
        assertEquals("bericht (2).pdf", uniqueTarget(tmp.root, "bericht.pdf").name)
        File(tmp.root, "notiz").writeText("3")
        assertEquals("notiz (1)", uniqueTarget(tmp.root, "notiz").name)
    }
}

class AppDirsTest {
    private val home = File("/heim/alice")

    @Test fun `System wird am Namen erkannt`() {
        assertEquals(Os.MAC, AppDirs.currentOs("Mac OS X"))
        assertEquals(Os.WINDOWS, AppDirs.currentOs("Windows 11"))
        assertEquals(Os.LINUX, AppDirs.currentOs("Linux"))
    }

    @Test fun `Ordner je System`() {
        assertEquals(File(home, "Library/Application Support/OpenMail"), AppDirs(Os.MAC, home) { null }.dataDir)
        assertEquals(File(home, "Library/Caches/OpenMail"), AppDirs(Os.MAC, home) { null }.cacheDir)
        val win = AppDirs(Os.WINDOWS, home) { mapOf("APPDATA" to "C:/Users/alice/AppData/Roaming", "LOCALAPPDATA" to "C:/Users/alice/AppData/Local")[it] }
        assertEquals(File("C:/Users/alice/AppData/Roaming", "OpenMail"), win.dataDir)
        assertEquals(File("C:/Users/alice/AppData/Local", "OpenMail/Cache"), win.cacheDir)
        assertEquals(File(home, ".config/openmail-desktop"), AppDirs(Os.LINUX, home) { null }.dataDir)
        assertEquals(File(home, "Downloads"), AppDirs(Os.LINUX, home) { null }.downloadsDir)
    }

    @Test fun `Paket-Endung und Gerätename je System`() {
        assertEquals(".dmg", updateSuffix(Os.MAC))
        assertEquals(".msi", updateSuffix(Os.WINDOWS))
        assertEquals("OpenMail macOS", clientName(Os.MAC))
        assertEquals("OpenMail Windows", clientName(Os.WINDOWS))
    }

    @Test fun `Systemmeldung nennt nur die Anzahl`() {
        assertEquals("Neue Nachricht", newMailText(1))
        assertEquals("3 neue Nachrichten", newMailText(3))
    }
}
