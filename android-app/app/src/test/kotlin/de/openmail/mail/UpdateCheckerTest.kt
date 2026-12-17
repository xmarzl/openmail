package de.openmail.mail

import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.security.MessageDigest

class UpdateCheckerTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private lateinit var dispatcher: PathDispatcher
    private lateinit var checker: UpdateChecker
    private val apk = "FAKE-APK-INHALT".toByteArray()
    private val apkSha = MessageDigest.getInstance("SHA-256").digest(apk).joinToString("") { "%02x".format(it) }

    @Before fun setUp() {
        server = MockWebServer()
        dispatcher = PathDispatcher()
        server.dispatcher = dispatcher
        server.start()
        checker = UpdateChecker(testClient(), cleartextPolicy, server.baseUrl(), "xmarzl/openmail")
        dispatcher.on("/dl/app.apk") { MockResponse().setBody(Buffer().write(apk)) }
        dispatcher.on("/dl/app.apk.sha256") { MockResponse().setBody("$apkSha  app.apk\n") }
    }

    @After fun tearDown() = server.shutdown()

    private fun release(
        tag: String = "v0.2.0",
        digest: String? = "sha256:$apkSha",
        withSumAsset: Boolean = false,
        apkUrl: String = server.url("/dl/app.apk").toString(),
        withApk: Boolean = true,
        prerelease: Boolean = false,
    ) {
        val assets = buildList {
            if (withApk) add("""{"name":"app.apk","size":${apk.size},"browser_download_url":"$apkUrl"${if (digest != null) ",\"digest\":\"$digest\"" else ""}}""")
            if (withSumAsset) add("""{"name":"app.apk.sha256","size":80,"browser_download_url":"${server.url("/dl/app.apk.sha256")}"}""")
        }
        dispatcher.on("/repos/xmarzl/openmail/releases/latest") {
            json("""{"tag_name":"$tag","prerelease":$prerelease,"draft":false,"body":"Neu: Updates","assets":[${assets.joinToString(",")}]}""")
        }
    }

    @Test fun `neuere Version wird gefunden`() = runTest {
        release()
        val r = checker.check("0.1.0") as UpdateResult.Available
        assertEquals("0.2.0", r.info.version)
        assertEquals("app.apk", r.info.apkName)
        assertEquals(apkSha, r.info.sha256)
        assertEquals("Neu: Updates", r.info.notes)
        val req = dispatcher.seen.first()
        assertNull("kein Token im Update-Aufruf", req.getHeader("Authorization"))
    }

    @Test fun `gleiche oder ältere Version ist aktuell`() = runTest {
        release(tag = "v0.1.0")
        assertTrue(checker.check("0.1.0") is UpdateResult.UpToDate)
        release(tag = "0.0.9")
        assertTrue(checker.check("0.1.0") is UpdateResult.UpToDate)
    }

    @Test fun `Vorabversion wird ignoriert`() = runTest {
        release(tag = "v9.9.9", prerelease = true)
        assertTrue(checker.check("0.1.0") is UpdateResult.UpToDate)
    }

    @Test fun `Release ohne APK wirft Fehler`() = runTest {
        release(withApk = false)
        val e = runCatching { checker.check("0.1.0") }.exceptionOrNull()
        assertTrue(e is ServerException)
    }

    @Test fun `404 meldet leere oder nicht öffentliche Quelle`() = runTest {
        dispatcher.on("/repos/xmarzl/openmail/releases/latest") { MockResponse().setResponseCode(404) }
        val e = runCatching { checker.check("0.1.0") }.exceptionOrNull()
        assertTrue(e is ServerException)
        assertTrue(e!!.message!!.contains("nicht öffentlich"))
    }

    @Test fun `unzulässiger Repo-Name wird abgelehnt`() = runTest {
        val bad = UpdateChecker(testClient(), cleartextPolicy, server.baseUrl(), "../evil")
        val e = runCatching { bad.check("0.1.0") }.exceptionOrNull()
        assertTrue(e is InvalidServerException)
    }

    @Test fun `Download von fremdem Host wird abgelehnt`() = runTest {
        release(apkUrl = "https://evil.example.test/app.apk")
        val e = runCatching { checker.check("0.1.0") }.exceptionOrNull()
        assertTrue(e is ServerException)
        assertTrue(e!!.message!!.contains("unbekanntem Host"))
    }

    @Test fun `Download per Klartext von GitHub-Host wird im Release abgelehnt`() {
        val strict = UpdateChecker(testClient(), ServerPolicy(allowCleartext = false), "https://api.github.com/".toHttpUrl(), "xmarzl/openmail")
        assertThrows(InvalidServerException::class.java) { strict.downloadUrl("http://github.com/x.apk") }
    }

    @Test fun `Download von GitHub-Hosts über HTTPS ist erlaubt`() {
        val strict = UpdateChecker(testClient(), ServerPolicy(allowCleartext = false), "https://api.github.com/".toHttpUrl(), "xmarzl/openmail")
        assertEquals("github.com", strict.downloadUrl("https://github.com/xmarzl/openmail/releases/download/v1/app.apk").host)
        assertEquals("objects.githubusercontent.com", strict.downloadUrl("https://objects.githubusercontent.com/a/b").host)
        assertThrows(ServerException::class.java) { strict.downloadUrl("https://github.com.evil.example/app.apk") }
        assertThrows(ServerException::class.java) { strict.downloadUrl("https://evilgithubusercontent.com/app.apk") }
    }

    @Test fun `Download mit passender Prüfsumme gelingt`() = runTest {
        release()
        val info = (checker.check("0.1.0") as UpdateResult.Available).info
        val f = tmp.newFile()
        checker.download(info, f)
        assertEquals(String(apk), f.readText())
    }

    @Test fun `Prüfsumme aus sha256-Datei wird genutzt`() = runTest {
        release(digest = null, withSumAsset = true)
        val info = (checker.check("0.1.0") as UpdateResult.Available).info
        assertNull(info.sha256)
        val f = tmp.newFile()
        checker.download(info, f)
        assertEquals(String(apk), f.readText())
    }

    @Test fun `falsche Prüfsumme löscht die Datei`() = runTest {
        release(digest = "sha256:" + "0".repeat(64))
        val info = (checker.check("0.1.0") as UpdateResult.Available).info
        val f = tmp.newFile()
        val e = runCatching { checker.download(info, f) }.exceptionOrNull()
        assertTrue(e is ServerException)
        assertTrue(e!!.message!!.contains("Prüfsumme"))
        assertFalse("Datei muss gelöscht sein", f.exists())
    }

    @Test fun `ohne Prüfsumme wird nicht geladen`() = runTest {
        release(digest = null, withSumAsset = false)
        val info = (checker.check("0.1.0") as UpdateResult.Available).info
        val before = dispatcher.seen.size
        val e = runCatching { checker.download(info, tmp.newFile()) }.exceptionOrNull()
        assertTrue(e is ServerException)
        assertEquals("APK darf nicht abgerufen werden", before, dispatcher.seen.size)
    }

    @Test fun `Versionsvergleich`() {
        assertTrue(UpdateChecker.isNewer("0.2.0", "0.1.0"))
        assertTrue(UpdateChecker.isNewer("1.0", "0.9.9"))
        assertTrue(UpdateChecker.isNewer("0.10.0", "0.9.0"))
        assertTrue(UpdateChecker.isNewer("1.0.1", "1.0"))
        assertFalse(UpdateChecker.isNewer("1.0.0", "1.0"))
        assertFalse(UpdateChecker.isNewer("0.1.0", "0.1.0"))
        assertFalse(UpdateChecker.isNewer("0.1.0", "0.2.0"))
        assertFalse(UpdateChecker.isNewer("0.2.0-beta", "0.2.0"))
    }
}
