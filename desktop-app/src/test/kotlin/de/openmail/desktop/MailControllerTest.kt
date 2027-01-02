package de.openmail.desktop

import de.openmail.mail.OAuthClient
import de.openmail.mail.SecretStore
import de.openmail.mail.ServerPolicy
import de.openmail.mail.StoredSession
import de.openmail.mail.UpdateChecker
import de.openmail.mail.newHttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Baut die App-Logik gegen den Test-Server zusammen. Ein Thread, wie in der echten App (dort der UI-Thread). */
class TestApp(
    val fake: FakeMailServer, home: File, val store: SecretStore = MemorySecretStore(), os: Os = Os.LINUX,
    prepare: (DesktopSettings) -> Unit = {},
) {
    private val executor = Executors.newSingleThreadExecutor()
    val scope = CoroutineScope(SupervisorJob() + executor.asCoroutineDispatcher())
    val dirs = AppDirs(os, home) { null }
    val settings = DesktopSettings(File(dirs.dataDir, "einstellungen.properties")).also(prepare)
    val events: MutableList<UiEvent> = Collections.synchronizedList(mutableListOf())
    private val policy = ServerPolicy(allowCleartext = true)
    private val http = newHttpClient()
    val controller = MailController(
        store, settings, policy, http, OAuthClient(http, policy, pause = { delay(5) }),
        UpdateChecker(http, policy, fake.baseUrl(), "xmarzl/openmail", updateSuffix(os)), dirs, scope,
        version = "0.1.0", defaults = Triple("", "", ""),
    )

    init {
        scope.launch { controller.events.collect { events += it } }
    }

    val state get() = controller.state.value

    fun await(what: String, check: (UiState) -> Boolean): UiState = runBlocking {
        try {
            withTimeout(10_000) { controller.state.first(check) }
        } catch (e: Exception) {
            throw AssertionError("Wartet vergeblich auf: $what. Stand: ${controller.state.value.copy(messages = emptyList())}")
        }
    }

    fun awaitEvent(what: String, check: (UiEvent) -> Boolean): UiEvent {
        val end = System.currentTimeMillis() + 10_000
        while (System.currentTimeMillis() < end) {
            synchronized(events) { events.firstOrNull(check) }?.let { return it }
            Thread.sleep(20)
        }
        throw AssertionError("Ereignis fehlt: $what. Gesehen: $events")
    }

    fun login(): UiState {
        controller.start()
        controller.setServer(fake.baseUrl().toString())
        controller.startLogin()
        return await("Posteingang nach Anmeldung") { it.loggedIn && it.messages.isNotEmpty() && !it.busy && it.unreadByAccount.size == 2 }
    }

    /**
     * Erst alle Coroutinen zu Ende laufen lassen, dann den Thread beenden. Ein hartes Beenden würde wartende
     * Fortsetzungen verwerfen. Hält eine davon die prozessweite Token-Sperre, bliebe sie für alle Tests belegt.
     */
    fun close() {
        runBlocking { scope.coroutineContext.job.cancelAndJoin() }
        executor.shutdown()
        executor.awaitTermination(5, TimeUnit.SECONDS)
    }
}

class MailControllerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val fake = FakeMailServer.withSampleData()
    private val apps = mutableListOf<TestApp>()

    private fun app(store: SecretStore = MemorySecretStore(), os: Os = Os.LINUX, prepare: (DesktopSettings) -> Unit = {}) =
        TestApp(fake, tmp.root, store, os, prepare).also { apps += it }

    @After fun tearDown() {
        apps.forEach { it.close() }
        fake.close()
    }

    @Test fun `Anmeldung zeigt Code öffnet die Anmeldeseite und landet im Posteingang`() {
        val a = app(os = Os.MAC)
        fake.pendingPolls = -1
        a.controller.start()
        assertFalse(a.state.loggedIn)
        a.controller.setServer(fake.baseUrl().toString())
        a.controller.startLogin()
        val waiting = a.await("Code") { it.login.code != null }
        assertEquals("WDJB-MJHT", waiting.login.code!!.userCode)
        val open = a.awaitEvent("Anmeldeseite") { it is UiEvent.OpenUrl } as UiEvent.OpenUrl
        assertTrue(open.url.contains("/geraet?code=WDJB-MJHT"))
        fake.pendingPolls = 0
        val s = a.await("Posteingang") { it.loggedIn && it.messages.isNotEmpty() && !it.busy }
        assertEquals("alice@example.test", s.username)
        assertEquals("inbox", s.currentBox?.role)
        assertEquals(6, s.messages.size)
        assertEquals(listOf("inbox", "drafts", "sent", "archive", "junk", "trash", null), s.boxes.map { it.role })
        assertEquals(2, s.accounts.size)
        // Das Gerät meldet sich mit dem Namen des Systems an, damit es in der Geräteliste des Servers erkennbar ist.
        assertEquals(listOf("OpenMail macOS"), fake.registeredNames)
        // Gespeichert sind Adressen und Tokens, nie ein Passwort. Die Anmeldefelder sind gemerkt.
        val stored = a.store.load()!!
        assertTrue(stored.accessToken!!.startsWith("access-"))
        assertTrue(stored.refreshToken!!.startsWith("refresh-"))
        assertTrue(a.settings.hasStoredLogin)
    }

    @Test fun `Klartext-Adresse zu fremdem Host wird abgelehnt`() {
        val a = app()
        a.controller.start()
        a.controller.setServer("http://mail.example.test")
        a.controller.startLogin()
        val s = a.await("Fehler") { it.error != null }
        assertEquals("Nur HTTPS ist erlaubt", s.error)
        assertFalse(s.loggedIn)
    }

    @Test fun `Lesen markiert als gelesen und HTML wird ohne Skripte und Bilder aufbereitet`() {
        val a = app()
        val start = a.login()
        assertEquals(2, start.unreadByAccount["a1"])
        a.controller.openMessage(start.messages.first { it.id == "m2" })
        val read = a.await("Mail offen und gelesen") { it.detail?.id == "m2" && it.detail?.seen == true && !it.busy }
        assertTrue(read.messages.first { it.id == "m2" }.seen)
        assertEquals(1, read.unreadByAccount["a1"])
        assertTrue(fake.mails.getValue("a1").first { it.id == "m2" }.seen)

        a.controller.openMessage(start.messages.first { it.id == "m3" })
        val html = a.await("HTML-Mail offen") { it.detail?.id == "m3" }.detail!!
        assertNull(html.text)
        val blocks = htmlToBlocks(html.html!!)
        val text = blocksToText(blocks)
        assertEquals(BlockKind.HEADING, blocks.first().kind)
        assertTrue(text.contains("Ihre Rechnung für Dezember liegt bereit."))
        assertEquals(listOf("https://stadtwerke.example.test/rechnung"), blocks.flatMap { it.spans }.mapNotNull { it.link })
        assertFalse(text.contains("alert"))
        assertFalse(text.contains("pixel"))
    }

    @Test fun `Link öffnet erst nach Bestätigung und nur erlaubte Ziele`() {
        val a = app()
        a.login()
        a.controller.askLink("javascript:alert(1)")
        a.controller.askLink("file:///etc/passwd")
        assertNull(a.state.pendingLink)
        a.controller.askLink("https://bank.example.test/konto")
        assertEquals("https://bank.example.test/konto", a.state.pendingLink)
        Thread.sleep(100)
        assertTrue(a.events.none { it is UiEvent.OpenUrl && it.url.contains("bank") })
        a.controller.dismissLink()
        a.controller.openLink()
        Thread.sleep(100)
        assertTrue(a.events.none { it is UiEvent.OpenUrl && it.url.contains("bank") })
        a.controller.askLink("https://bank.example.test/konto")
        a.controller.openLink()
        a.awaitEvent("Browser") { it is UiEvent.OpenUrl && it.url == "https://bank.example.test/konto" }
        assertNull(a.state.pendingLink)
        // mailto öffnet das eigene Schreiben-Fenster, nie ein fremdes Programm.
        a.controller.askLink("mailto:bob@example.test?subject=x")
        a.controller.openLink()
        assertEquals(listOf("bob@example.test"), (a.state.pane as Pane.Composing).draft!!.to.map { it.email })
    }

    @Test fun `schnelles Umschalten zeigt nie den Inhalt der vorigen Mail`() {
        val a = app()
        val start = a.login()
        a.controller.openMessage(start.messages.first { it.id == "m1" })
        a.controller.openMessage(start.messages.first { it.id == "m4" })
        val s = a.await("letzte Mail offen") { it.detail != null && !it.busy }
        assertEquals("m4", s.detail!!.id)
        assertEquals(Pane.Reading("m4"), s.pane)
    }

    @Test fun `Papierkorb leeren fragt erst nach und löscht dann alles endgültig`() {
        val a = app()
        val start = a.login()
        val trash = start.boxes.first { it.role == "trash" }
        fake.mails.getValue("a1").first { it.id == "m4" }.boxes.add("trash")
        a.controller.selectBox(trash)
        val listed = a.await("Papierkorb") { it.currentBox?.role == "trash" && it.messages.isNotEmpty() && !it.busy }
        val before = fake.mails.getValue("a1").size
        val inTrash = fake.mails.getValue("a1").count { "trash" in it.boxes }
        assertEquals(inTrash, listed.messages.size)
        a.controller.emptyBox()
        assertEquals("ohne Rückfrage passiert nichts", before, fake.mails.getValue("a1").size)
        a.controller.askEmptyBox()
        assertEquals(trash.id, a.state.confirmEmptyBoxId)
        a.controller.emptyBox()
        val after = a.await("leer") { it.messages.isEmpty() && !it.busy && it.info != null }
        assertEquals(null, after.confirmEmptyBoxId)
        assertTrue(after.info!!.contains("endgültig gelöscht"))
        // Die Mail, die auch im Posteingang liegt, bleibt dort. Alle anderen sind weg.
        assertEquals(before - (inTrash - 1), fake.mails.getValue("a1").size)
        assertEquals(mutableSetOf("inbox"), fake.mails.getValue("a1").first { it.id == "m4" }.boxes)
    }

    @Test fun `im Posteingang gibt es kein Leeren`() {
        val a = app()
        a.login()
        a.controller.askEmptyBox()
        assertEquals(null, a.state.confirmEmptyBoxId)
    }

    @Test fun `eingebettetes Bild wird vom Mailserver geladen und ist kein Anhang`() {
        val a = app()
        a.login()
        val png = java.util.Base64.getDecoder().decode("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAYAAAAfFcSJAAAADUlEQVR42mNkYPhfDwAChwGA60e6kgAAAABJRU5ErkJggg==")
        fake.deliver(FakeMail("bild1", "Mit Bild", "Carla Test", "carla@example.test", listOf("alice@example.test"), "2026-12-31T10:00:00Z",
            html = "<p>Hallo</p><img src=\"cid:logo@x\"><img src=\"https://bilder.example.test/a.png\">", inline = "logo@x" to png))
        a.controller.refresh()
        val listed = a.await("neue Mail") { s -> s.messages.any { it.id == "bild1" } }
        a.controller.openMessage(listed.messages.first { it.id == "bild1" })
        val open = a.await("Bild da") { it.detail?.id == "bild1" && it.images.containsKey("cid:logo@x") }
        assertEquals(emptyList<Any>(), open.detail!!.attachments)
        assertTrue(open.images.getValue("cid:logo@x").bytes.contentEquals(png))
        // Das Bild aus dem Internet wird ohne Klick nie geholt.
        assertEquals(false, open.remoteImages)
        assertEquals(setOf("cid:logo@x"), open.images.keys)
        // Die nächste Mail startet wieder ohne Bilder.
        a.controller.openMessage(listed.messages.first { it.id == "m4" })
        val next = a.await("andere Mail") { it.detail?.id == "m4" }
        assertEquals(emptyMap<String, ImageData>(), next.images)
    }

    @Test fun `Signatur liegt am Server, steht in neuen Mails und Antworten und gilt nach neuer Anmeldung weiter`() {
        fake.signature = "Viele Grüße\nAlice Beispiel"
        val a = app()
        val start = a.login()
        a.await("Signatur geladen") { it.signature == "Viele Grüße\nAlice Beispiel" }
        a.controller.compose()
        assertEquals("\n\n-- \nViele Grüße\nAlice Beispiel\n", (a.state.pane as Pane.Composing).draft!!.body)
        a.controller.openMessage(start.messages.first { it.id == "m2" })
        a.await("offen") { it.detail?.id == "m2" && !it.busy }
        a.controller.reply(all = false)
        val reply = (a.state.pane as Pane.Composing).draft!!
        assertTrue(reply.body.startsWith("\n\n-- \nViele Grüße\nAlice Beispiel\n\nAm "))
        assertTrue(reply.body.contains("\n> "))
        // Ändern speichert am Server, nicht auf dem Rechner.
        a.controller.saveSignature("  Gruß, Alice  ")
        a.await("gespeichert") { it.signature == "Gruß, Alice" && it.info == "Signatur gespeichert" }
        assertEquals("Gruß, Alice", fake.signature)
        a.controller.saveSignature("")
        a.await("entfernt") { it.signature == "" && it.info == "Signatur entfernt" }
        a.controller.compose()
        assertEquals(null, (a.state.pane as Pane.Composing).draft)
    }

    @Test fun `Farbschema wird gespeichert und unbekannte Werte fallen auf das System zurück`() {
        val a = app()
        assertEquals("system", a.state.settings.theme)
        a.controller.setTheme("dark")
        assertEquals("dark", a.state.settings.theme)
        assertEquals("dark", a.settings.theme)
        a.controller.setTheme("bunt")
        assertEquals("system", a.state.settings.theme)
    }

    @Test fun `Löschen verschiebt in den Papierkorb und Rückgängig holt die Mail zurück`() {
        val a = app()
        val start = a.login()
        val mail = start.messages.first { it.id == "m4" }
        a.controller.openMessage(mail)
        a.await("offen") { it.detail?.id == "m4" }
        a.controller.deleteMails(listOf(mail))
        val deleted = a.awaitEvent("Gelöscht") { it is UiEvent.Deleted } as UiEvent.Deleted
        assertTrue(deleted.undoable)
        val after = a.await("Zeile weg") { s -> s.messages.none { it.id == "m4" } && s.boxes.first { it.role == "trash" }.total == 2 }
        assertEquals(Pane.None, after.pane)
        assertEquals(mutableSetOf("trash"), fake.mails.getValue("a1").first { it.id == "m4" }.boxes)
        a.controller.undoDelete()
        a.await("Zeile zurück") { s -> s.messages.any { it.id == "m4" } && !s.busy }
        assertEquals(mutableSetOf("inbox"), fake.mails.getValue("a1").first { it.id == "m4" }.boxes)
    }

    @Test fun `im Papierkorb wird endgültig gelöscht`() {
        val a = app()
        val start = a.login()
        a.controller.selectBox(start.boxes.first { it.role == "trash" })
        val trash = a.await("Papierkorb") { it.currentBox?.role == "trash" && it.messages.size == 1 && !it.busy }
        a.controller.deleteMails(trash.messages)
        val deleted = a.awaitEvent("Endgültig") { it is UiEvent.Deleted } as UiEvent.Deleted
        assertEquals("Endgültig gelöscht", deleted.text)
        assertFalse(deleted.undoable)
        assertTrue(fake.mails.getValue("a1").none { it.id == "m7" })
    }

    @Test fun `Mehrfachauswahl markiert alle als gelesen`() {
        val a = app()
        a.login()
        a.controller.selectAllMessages()
        assertEquals(6, a.state.selection.count)
        a.controller.markSelection()
        val s = a.await("alle gelesen") { st -> st.messages.all { it.seen } && !st.selection.active && !st.busy }
        assertEquals(0, s.currentBox!!.unread)
        assertTrue(fake.mails.getValue("a1").filter { "inbox" in it.boxes }.all { it.seen })
    }

    @Test fun `Senden legt die Mail in Gesendet und ungültige Adressen werden gemeldet`() {
        val a = app()
        a.login()
        a.controller.compose()
        a.controller.send("kein empfaenger", "", "Test", "Hallo", null)
        assertEquals("Ungültige Adresse: kein empfaenger", a.await("Fehler") { it.error != null }.error)
        a.controller.clearMessage()
        a.controller.send("", "", "Test", "Hallo", null)
        assertEquals("Empfänger fehlt", a.await("Fehler") { it.error != null }.error)
        a.controller.clearMessage()
        assertTrue(a.state.pane is Pane.Composing)

        a.controller.send("Bernd Muster <bob@example.test>", "carla@example.test", "Guten Morgen", "Hallo Bernd", null)
        val s = a.await("gesendet") { it.info == "Nachricht gesendet" }
        assertEquals(Pane.None, s.pane)
        assertEquals(1, fake.sent.size)
        assertEquals("Guten Morgen", fake.mails.getValue("a1").first { "sent" in it.boxes }.subject)
    }

    @Test fun `Antwort an alle übernimmt Empfänger ohne die eigene Adresse`() {
        val a = app()
        val start = a.login()
        a.controller.openMessage(start.messages.first { it.id == "m2" })
        a.await("offen") { it.detail?.id == "m2" }
        a.controller.reply(all = true)
        val draft = (a.state.pane as Pane.Composing).draft!!
        assertEquals(listOf("bob@example.test"), draft.to.map { it.email })
        assertEquals(listOf("carla@example.test"), draft.cc.map { it.email })
        assertEquals("Re: Termin am Donnerstag", draft.subject)
    }

    @Test fun `Anhang wird im Download-Ordner gespeichert und nie überschrieben`() {
        val a = app()
        val start = a.login()
        File(a.dirs.downloadsDir, "Angebot-2026-118.pdf").apply { parentFile.mkdirs(); writeText("schon da") }
        a.controller.openMessage(start.messages.first { it.id == "m1" })
        val d = a.await("offen") { it.detail?.id == "m1" }.detail!!
        a.controller.saveAttachment(d.attachments.single())
        val saved = (a.awaitEvent("gespeichert") { it is UiEvent.AttachmentSaved } as UiEvent.AttachmentSaved).file
        assertEquals("Angebot-2026-118 (1).pdf", saved.name)
        assertEquals(a.dirs.downloadsDir, saved.parentFile)
        assertEquals(48_213L, saved.length())
        assertEquals("schon da", File(a.dirs.downloadsDir, "Angebot-2026-118.pdf").readText())
    }

    @Test fun `Kontowechsel zeigt das geteilte Postfach und die Glocke sammelt alle Konten`() {
        val a = app()
        val start = a.login()
        assertEquals(mapOf("a1" to 2, "a2" to 1), start.unreadByAccount)
        a.controller.selectAccount("a2")
        val shared = a.await("geteiltes Postfach") { it.activeAccountId == "a2" && it.messages.size == 2 && !it.busy }
        assertEquals("Anfrage über das Kontaktformular", shared.messages.first().subject)

        a.controller.openUnread()
        val unread = a.await("Neue Nachrichten") { it.listMode == ListMode.Unread && it.unreadMails.size == 3 && !it.unreadLoading }
        // Eine Mail aus dem anderen Konto öffnen: die App wechselt in das richtige Konto.
        a.controller.openUnreadMail(unread.unreadMails.first { it.accountId == "a1" && it.mail.id == "m1" })
        val opened = a.await("Mail im eigenen Konto") { it.detail?.id == "m1" && it.activeAccountId == "a1" }
        assertEquals("Angebot für die neue Küche", opened.detail!!.subject)
    }

    @Test fun `abgelaufenes Token wird still erneuert und die neue Fassung gespeichert`() {
        val a = app()
        a.login()
        val before = a.store.load()!!
        fake.expireAccessTokens()
        a.controller.refresh()
        a.await("frisch geladen") { !it.busy && it.loggedIn && it.error == null && it.messages.size == 6 }
        Thread.sleep(200)
        val after = a.store.load()!!
        assertTrue(a.state.loggedIn)
        assertTrue(after.accessToken != before.accessToken)
        assertTrue(after.refreshToken != before.refreshToken)
    }

    @Test fun `Sperre am Server führt zurück zur Anmeldung und löscht die Tokens`() {
        val a = app()
        a.login()
        assertNotNull(a.store.load())
        fake.revoked = true
        a.controller.refresh()
        val s = a.await("Anmeldeseite") { !it.loggedIn }
        assertEquals("Dieses Gerät ist am Server abgemeldet oder gesperrt. Bitte neu anmelden.", s.error)
        assertNull(a.store.load())
        assertTrue(s.messages.isEmpty())
        // Die Serveradresse bleibt vorbelegt.
        assertEquals(fake.baseUrl().toString(), s.login.server)
    }

    @Test fun `Abmelden löscht die Tokens und ein Neustart bleibt abgemeldet`() {
        val store = MemorySecretStore()
        val a = app(store)
        a.login()
        a.controller.logout()
        assertFalse(a.state.loggedIn)
        assertNull(store.load())
        val b = app(store)
        b.controller.start()
        assertFalse(b.state.loggedIn)
    }

    @Test fun `Neustart mit gespeicherter Sitzung braucht keine neue Anmeldung`() {
        val ring = FakeKeyring(maxLength = 1280)
        val a = app(KeyringSecretStore(ring))
        a.login()
        a.close()
        val b = app(KeyringSecretStore(ring))
        b.controller.start()
        val s = b.await("Posteingang ohne Anmeldung") { it.loggedIn && it.messages.size == 6 && !it.busy }
        assertNull(s.login.code)
        assertEquals(1, fake.registeredNames.size)
    }

    @Test fun `neue Mail wird gemeldet aber nur als Anzahl und alte ungelesene nie`() {
        val a = app()
        a.login()
        // Der erste Lauf (startet mit der Sitzung) merkt nur den Zustand.
        a.controller.checkNow()
        a.await("nichts Neues") { it.info == "Keine neuen Nachrichten" }
        assertTrue(a.events.none { it is UiEvent.NewMail })
        fake.deliver(FakeMail("neu1", "Streng geheimer Betreff", "Geheimer Absender", "x@example.test", listOf(fake.user), "2026-12-30T10:00:00Z", text = "Inhalt"))
        fake.deliver(FakeMail("neu2", "Noch eine", "Y", "y@example.test", listOf(fake.shared), "2026-12-30T10:01:00Z", text = "Inhalt"), account = "a2")
        a.controller.checkNow()
        val event = a.awaitEvent("Meldung") { it is UiEvent.NewMail } as UiEvent.NewMail
        assertEquals(2, event.count)
        assertEquals("2 neue Nachrichten", newMailText(event.count))
        // Die Liste des offenen Ordners zeigt die neue Mail ohne Zutun.
        a.await("Liste aufgefrischt") { s -> s.messages.any { it.id == "neu1" } && s.unreadByAccount == mapOf("a1" to 3, "a2" to 2) }
        // Derselbe Stand wird kein zweites Mal gemeldet.
        a.controller.checkNow()
        a.await("nichts Neues") { it.info == "Keine neuen Nachrichten" }
        assertEquals(1, a.events.count { it is UiEvent.NewMail })
    }

    @Test fun `Speicheranzeige in den Einstellungen`() {
        val a = app()
        a.login()
        fake.quota = 350L * 1024 * 1024 to 1024L * 1024 * 1024
        a.controller.openSettings()
        val s = a.await("Speicher geladen") { it.quotaLoaded }
        assertEquals(Pane.Settings, s.pane)
        assertEquals(350L * 1024 * 1024, s.quota!!.usedBytes)
        assertEquals("127.0.0.1:${fake.server.port}", s.mailHost.replace("localhost", "127.0.0.1"))
    }

    @Test fun `automatische Suche meldet eine neue Version lädt aber ohne Schalter nichts`() {
        fake.release = "0.2.0" to ByteArray(4096) { 7 }
        val a = app(os = Os.MAC)
        assertTrue(a.state.settings.autoUpdateCheck)
        assertFalse(a.state.settings.autoUpdateInstall)
        a.controller.start()
        val s = a.await("Fund") { it.update is UpdateState.Available }
        assertEquals("0.2.0", (s.update as UpdateState.Available).info.version)
        assertEquals("openmail-0.2.0.dmg", s.update.info.apkName)
        assertEquals("Neue Version 0.2.0 verfügbar.", s.info)
        assertTrue(a.settings.lastUpdateCheck > 0)
        Thread.sleep(300)
        assertTrue(a.events.none { it is UiEvent.InstallUpdate })
        assertFalse(File(a.dirs.cacheDir, "updates").exists())
    }

    @Test fun `automatisches Installieren lädt prüft und übergibt das Paket`() {
        val paket = ByteArray(4096) { 7 }
        fake.release = "0.2.0" to paket
        val a = app(os = Os.WINDOWS) { it.autoUpdateInstall = true }
        a.controller.start()
        val file = (a.awaitEvent("Installation") { it is UiEvent.InstallUpdate } as UiEvent.InstallUpdate).file
        assertEquals("openmail-0.2.0.msi", file.name)
        assertTrue(file.readBytes().contentEquals(paket))
        assertTrue(a.state.update is UpdateState.Ready)
    }

    @Test fun `ausgeschaltete Suche fragt nie von selbst und die manuelle Suche geht weiter`() {
        fake.release = "0.2.0" to ByteArray(64)
        val a = app { it.autoUpdateCheck = false }
        a.controller.start()
        Thread.sleep(400)
        assertEquals(0, fake.releaseChecks)
        assertEquals(UpdateState.Idle, a.state.update)
        a.controller.checkUpdate()
        a.await("manueller Fund") { it.update is UpdateState.Available }
        assertEquals(1, fake.releaseChecks)
    }

    @Test fun `nach einer Suche wartet die App einen Tag`() {
        fake.release = "0.2.0" to ByteArray(64)
        val a = app { it.lastUpdateCheck = System.currentTimeMillis() - 60_000 }
        a.controller.start()
        Thread.sleep(400)
        assertEquals(0, fake.releaseChecks)
        // Einschalten löst keine sofortige zweite Suche aus, Ausschalten und Einschalten auch nicht.
        a.controller.setAutoUpdateCheck(false)
        a.controller.setAutoUpdateCheck(true)
        Thread.sleep(300)
        assertEquals(0, fake.releaseChecks)
        assertTrue(a.settings.autoUpdateCheck)
    }

    @Test fun `beim Schreiben wird nicht von selbst installiert`() {
        fake.release = "0.2.0" to ByteArray(64)
        val a = app { it.autoUpdateInstall = true; it.lastUpdateCheck = System.currentTimeMillis() - UPDATE_CHECK_EVERY_MS + 600 }
        a.login()
        a.controller.compose()
        val s = a.await("geladen") { it.update is UpdateState.Ready }
        Thread.sleep(200)
        assertTrue(a.events.none { it is UiEvent.InstallUpdate })
        assertTrue(s.pane is Pane.Composing)
        // Der Knopf in den Einstellungen startet die Installation.
        a.controller.installUpdate()
        a.awaitEvent("Installation") { it is UiEvent.InstallUpdate }
    }

    @Test fun `falsche Prüfsumme wird verworfen`() {
        fake.release = "0.2.0" to ByteArray(64)
        val a = app()
        a.controller.checkUpdate()
        a.await("Fund") { it.update is UpdateState.Available }
        fake.release = "0.2.0" to ByteArray(64) { 9 } // Inhalt nach der Suche vertauscht
        a.controller.installUpdate()
        val s = a.await("Abbruch") { it.update is UpdateState.Failed }
        assertEquals("Prüfsumme stimmt nicht. Die Datei wurde verworfen.", (s.update as UpdateState.Failed).message)
        assertTrue(a.events.none { it is UiEvent.InstallUpdate })
        assertTrue(File(a.dirs.cacheDir, "updates").listFiles().orEmpty().isEmpty())
    }

    @Test fun `Update-Suche ohne Release meldet den Grund`() {
        val a = app()
        a.controller.checkUpdate()
        val s = a.await("Antwort") { it.update is UpdateState.Failed }
        assertTrue((s.update as UpdateState.Failed).message.startsWith("Noch kein Release veröffentlicht."))
    }
}
