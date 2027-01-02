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

class HtmlBlocksTest {
    private fun text(html: String) = blocksToText(htmlToBlocks(html))

    @Test fun `Skripte und Stile verschwinden, ein Bild ist nur ein Platzhalter mit Quelle`() {
        assertEquals("Hallo Welt\n\n[Bild]", text("<html><head><style>p{color:red}</style><script>alert('x')</script></head><body><p>Hallo <b>Welt</b></p><img src=\"https://zaehler.example.test/p.gif\"></body></html>"))
    }

    @Test fun `Absätze Zeilenumbrüche und Überschriften bleiben`() {
        val blocks = htmlToBlocks("<h1>Rechnung</h1><p>Eins</p><p>Zwei<br>Drei</p><hr><h5>Klein</h5>")
        assertEquals(listOf(BlockKind.HEADING, BlockKind.PARAGRAPH, BlockKind.PARAGRAPH, BlockKind.RULE, BlockKind.HEADING), blocks.map { it.kind })
        assertEquals(listOf(1, 0, 0, 0, 3), blocks.map { it.level })
        assertEquals("Zwei\nDrei", blocks[2].text)
    }

    @Test fun `fett kursiv und Link stehen an der richtigen Stelle`() {
        val b = htmlToBlocks("<p>Bitte <b>heute</b> die <a href=\"https://bank.example.test/x\"><i>Rechnung</i></a> zahlen.</p>").single()
        assertEquals("Bitte heute die Rechnung zahlen.", b.text)
        val bold = b.spans.single { Mark.BOLD in it.marks }
        assertEquals("heute", b.text.substring(bold.start, bold.end))
        val link = b.spans.single { it.link != null }
        assertEquals("Rechnung", b.text.substring(link.start, link.end))
        assertEquals("https://bank.example.test/x", link.link)
        assertEquals(setOf(Mark.ITALIC), link.marks)
    }

    @Test fun `nur erlaubte Linkziele werden anklickbar`() {
        fun links(html: String) = htmlToBlocks(html).flatMap { it.spans }.mapNotNull { it.link }
        assertEquals(emptyList<String>(), links("<a href=\"javascript:alert(1)\">klick</a>"))
        assertEquals(emptyList<String>(), links("<a href=\"file:///etc/passwd\">klick</a>"))
        assertEquals(emptyList<String>(), links("<a href=\"data:text/html,x\">klick</a>"))
        assertEquals(listOf("mailto:bob@example.test"), links("<a href=\"mailto:bob@example.test\">Bernd</a>"))
        assertEquals("klick", text("<a href=\"javascript:alert(1)\">klick</a>"))
    }

    @Test fun `Listen mit Punkt und Nummer auch verschachtelt`() {
        val blocks = htmlToBlocks("<ul><li>Brot</li><li>Milch<ol start=\"3\"><li>frisch</li><li>haltbar</li></ol></li></ul>")
        assertEquals(listOf("• Brot", "• Milch", "3. frisch", "4. haltbar"), blocks.map { "${it.bullet} ${it.text}" })
        assertEquals(listOf(1, 1, 2, 2), blocks.map { it.indent })
    }

    @Test fun `Zitate tragen ihre Tiefe`() {
        val blocks = htmlToBlocks("<p>Antwort</p><blockquote><p>Frage</p><blockquote>älter</blockquote></blockquote><p>Gruß</p>")
        assertEquals(listOf(0, 1, 2, 0), blocks.map { it.quote })
    }

    @Test fun `Layout-Tabellen werden Absätze und Datentabellen Zeilen`() {
        assertEquals("Hallo\n\nWelt", text("<table><tr><td><p>Hallo</p><p>Welt</p></td></tr></table>"))
        assertEquals("Posten   Preis\n\nStrom   42 EUR", text("<table><tr><th>Posten</th><th>Preis</th></tr><tr><td>Strom</td><td>42 EUR</td></tr></table>"))
    }

    @Test fun `versteckter Vorschautext und Formulare erscheinen nicht`() {
        assertEquals("Sichtbar", text("<div style=\"display:none\">geheim</div><span style=\"font-size:0px\">auch</span><p>Sichtbar</p><form><input value=\"x\"><button>Senden</button></form>"))
    }

    @Test fun `Bild über HTTP zeigt nur seinen Ersatztext und Leerraum wird zusammengezogen`() {
        assertEquals("[Bild: Logo] Guten   Tag".replace("   ", " "), text("<p><img alt=\"Logo\" src=\"http://x.example.test/l.png\">  Guten \n\n  &nbsp;Tag </p>"))
    }

    @Test fun `Bilder werden eigene Absätze mit Quelle und Linkziel`() {
        val blocks = htmlToBlocks("<p>Vor <a href=\"https://shop.example.test/\"><img alt=\"Logo\" src=\"HTTPS://x.example.test/l.png\"></a> nach</p><img src=\"cid:<foto@x>\">")
        assertEquals(listOf(BlockKind.PARAGRAPH, BlockKind.IMAGE, BlockKind.PARAGRAPH, BlockKind.IMAGE), blocks.map { it.kind })
        assertEquals("https://x.example.test/l.png", blocks[1].image)
        assertEquals("https://shop.example.test/", blocks[1].link)
        assertEquals("Logo", blocks[1].text)
        assertEquals("cid:foto@x", blocks[3].image)
        assertEquals(listOf("https://x.example.test/l.png"), remoteImageUrls(blocks))
    }

    @Test fun `Zählpixel und Bilder ohne erlaubte Quelle werden nie zu Bild-Absätzen`() {
        val blocks = htmlToBlocks("<p>Text</p><img src=\"https://zaehler.example.test/p.gif\" width=\"1\" height=\"1\"><img src=\"http://x.example.test/a.png\"><img src=\"file:///etc/passwd\"><img src=\"data:image/png;base64,QQ==\"><img src=\"https://\">")
        assertEquals(listOf(BlockKind.PARAGRAPH), blocks.map { it.kind })
        assertEquals(emptyList<String>(), remoteImageUrls(blocks))
    }

    @Test fun `vorformatierter Text behält seine Zeilen`() {
        val b = htmlToBlocks("<pre>a  b\n  c</pre>").single()
        assertEquals(BlockKind.PREFORMATTED, b.kind)
        assertEquals("a  b\n  c", b.text)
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
