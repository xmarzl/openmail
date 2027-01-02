package de.openmail.desktop

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import org.jetbrains.skia.EncodedImageFormat
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * Zeichnet die Ansichten ohne Bildschirm gegen den Test-Server und prüft, dass etwas zu sehen ist.
 * Mit `-Pscreenshots=<Ordner>` werden die Bilder als PNG abgelegt (zum Ansehen, nicht fürs Repo).
 */
class ScreenshotTest {
    @get:Rule val tmp = TemporaryFolder()
    private val fake = FakeMailServer.withSampleData()
    private val out = System.getProperty("openmail.screenshots")?.let { File(it).apply { mkdirs() } }
    private var app: TestApp? = null

    private object NoPlatform : PlatformActions {
        override fun openUrl(url: String) = true
        override fun installUpdate(file: File) = true
        override fun openFolder(dir: File) = true
        override fun notify(text: String) = Unit
        override fun setBadge(count: Int) = Unit
    }

    @After fun tearDown() {
        app?.close()
        fake.close()
    }

    /** Zeichnet einige Bilder nacheinander, damit Effekte und Animationen zur Ruhe kommen. */
    private fun shot(name: String, a: TestApp, dark: Boolean = false, width: Int = 1240, height: Int = 800) {
        ImageComposeScene(width * 2, height * 2, Density(2f)) { OpenMailTheme(dark = dark) { AppRoot(a.controller, NoPlatform) } }.use { scene ->
            var image = scene.render(0)
            for (frame in 1..30) {
                Thread.sleep(20)
                image = scene.render(frame * 50_000_000L)
            }
            val png = image.encodeToData(EncodedImageFormat.PNG)!!.bytes
            assertTrue("Bild $name ist leer", png.size > 20_000)
            out?.let { File(it, "$name.png").writeBytes(png) }
        }
    }

    @Test fun `alle Ansichten lassen sich zeichnen`() {
        val a = TestApp(fake, tmp.root).also { app = it }
        a.controller.start()
        shot("01-anmeldung", a)

        fake.pendingPolls = -1
        a.controller.setServer("mail.example.test")
        shot("02-anmeldung-ausgefuellt", a)
        a.controller.setServer(fake.baseUrl().toString())
        a.controller.startLogin()
        a.await("Code") { it.login.code != null }
        shot("03-anmeldung-code", a)
        fake.pendingPolls = 0
        val start = a.await("Posteingang") { it.loggedIn && it.messages.isNotEmpty() && !it.busy && it.unreadByAccount.size == 2 }
        a.controller.clearMessage()
        shot("04-posteingang", a)

        a.controller.openMessage(start.messages.first { it.id == "m1" })
        a.await("Mail offen") { it.detail?.seen == true && !it.busy }
        shot("05-lesen", a)
        shot("06-lesen-dunkel", a, dark = true)

        a.controller.openMessage(start.messages.first { it.id == "m3" })
        a.await("HTML-Mail offen") { it.detail?.id == "m3" && !it.busy }
        shot("07-lesen-html-als-text", a)

        a.controller.openMessage(start.messages.first { it.id == "m2" })
        a.await("Mail mit Zitat offen") { it.detail?.id == "m2" && !it.busy }
        shot("13-text-neu-umbrochen", a)
        a.controller.askLink("https://workshop.example.test/ablauf")
        shot("14-link-bestaetigen", a)
        a.controller.dismissLink()

        a.controller.openMessage(start.messages.first { it.id == "m4" })
        a.await("Mail mit beiden Teilen offen") { it.detail?.id == "m4" && !it.busy }
        shot("15-html-ansicht", a)
        a.controller.toggleBodyView()
        shot("16-text-ansicht", a)

        a.controller.reply(all = false)
        shot("08-antworten", a)

        a.controller.toggleSelection("m2")
        a.controller.toggleSelection("m4")
        shot("09-mehrfachauswahl", a)
        a.controller.clearSelection()

        fake.quota = 350L * 1024 * 1024 to 1024L * 1024 * 1024
        a.controller.openSettings()
        a.await("Speicher") { it.quotaLoaded }
        shot("10-einstellungen", a)

        a.controller.openUnread()
        a.await("Neue Nachrichten") { it.unreadMails.isNotEmpty() && !it.unreadLoading }
        shot("11-neue-nachrichten", a)
        shot("12-kleines-fenster", a, width = 980, height = 600)

        // Mail mit eingebettetem Bild und einem Bild aus dem Internet (Hinweis „Bilder laden“).
        val img = java.awt.image.BufferedImage(320, 120, java.awt.image.BufferedImage.TYPE_INT_RGB)
        img.createGraphics().apply { color = java.awt.Color(0x67, 0x50, 0xA4); fillRect(0, 0, 320, 120); color = java.awt.Color.WHITE; fillOval(20, 20, 80, 80); dispose() }
        val png = java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(img, "png", it) }.toByteArray()
        fake.deliver(FakeMail("bild1", "Mit Bild", "Carla Test", "carla@example.test", listOf("alice@example.test"), "2026-12-31T10:00:00Z",
            html = "<p>Hier das Logo:</p><img alt=\"Logo\" src=\"cid:logo@x\"><p>Und eins aus dem Netz:</p><img alt=\"Wetterkarte\" src=\"https://bilder.example.test/a.png\">", inline = "logo@x" to png))
        a.controller.showFolder()
        a.controller.refresh()
        val withImage = a.await("Mail mit Bild") { s -> s.messages.any { it.id == "bild1" } && !s.busy }
        a.controller.openMessage(withImage.messages.first { it.id == "bild1" })
        a.await("Bild geladen") { it.images.containsKey("cid:logo@x") && !it.busy }
        shot("17-bilder", a)

        a.controller.selectBox(withImage.boxes.first { it.role == "trash" })
        a.await("Papierkorb") { it.currentBox?.role == "trash" && it.messages.isNotEmpty() && !it.busy }
        a.controller.askEmptyBox()
        shot("18-papierkorb-leeren", a)
        a.controller.cancelEmptyBox()

        a.controller.openSettings()
        a.await("Einstellungen") { it.quotaLoaded }
        shot("19-einstellungen-farbschema", a, dark = true)
    }
}
