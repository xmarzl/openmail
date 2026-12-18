package de.openmail.mail

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * Prüft die Update-Suche gegen das echte, öffentliche GitHub-Release (Release-Regeln, nur HTTPS, ohne Token).
 * Läuft nur mit `OPENMAIL_UPDATE_CHECK=1`. Lädt die APK in eine temporäre Datei und prüft die SHA-256.
 */
class UpdateGithubTest {
    @Test fun `echtes Release wird gefunden geladen und geprüft`() = runBlocking {
        assumeTrue("OPENMAIL_UPDATE_CHECK=1 nicht gesetzt", System.getenv("OPENMAIL_UPDATE_CHECK") == "1")
        val checker = UpdateChecker(newHttpClient(), ServerPolicy(allowCleartext = false), "https://api.github.com/".toHttpUrl(), "xmarzl/openmail")
        val neuer = checker.check("0.0.1")
        assertTrue("erwartet Available, war $neuer", neuer is UpdateResult.Available)
        val info = (neuer as UpdateResult.Available).info
        println("Gefunden: Version ${info.version}, ${info.size} Bytes, Prüfsumme vorhanden: ${info.sha256 != null}")
        val gleich = checker.check(info.version)
        assertTrue("gleiche Version muss aktuell sein, war $gleich", gleich is UpdateResult.UpToDate)
        val ziel = File.createTempFile("openmail-update", ".apk")
        try {
            checker.download(info, ziel)
            assertEquals(info.size, ziel.length())
            println("Download ok, Prüfsumme stimmt, ${ziel.length()} Bytes")
        } finally {
            ziel.delete()
        }
    }
}
