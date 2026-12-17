package de.openmail.mail

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.UUID

/**
 * Integrationslauf gegen die Dev-Instanz aus `mailserver/dev/README.md`. Nur Testkonten.
 * Läuft nur, wenn die Umgebung gesetzt ist (sonst als übersprungen gemeldet, nie als grün):
 *   OPENMAIL_DEV_URL=http://127.0.0.1:18480  OPENMAIL_DEV_ALICE_PW=...  OPENMAIL_DEV_BOB_PW=...
 * Die Passwörter dienen nur der Freigabe der Geräteanmeldung (Ersatz für den Browser). Die App selbst speichert keines.
 */
class DevInstanzIntegrationTest {
    @get:Rule val tmp = TemporaryFolder()

    private val url = System.getenv("OPENMAIL_DEV_URL")
    private val alicePw = System.getenv("OPENMAIL_DEV_ALICE_PW")
    private val bobPw = System.getenv("OPENMAIL_DEV_BOB_PW")
    private val http = testClient()
    private val policy = ServerPolicy(allowCleartext = true)
    private val oauth = OAuthClient(http, policy) { }

    private class Konto(val store: FakeStore, val source: SessionTokenSource, val jmap: JmapClient)

    private fun requireDev() = assumeTrue("Dev-Instanz nicht konfiguriert (OPENMAIL_DEV_*)", url != null && alicePw != null && bobPw != null)

    /** Device Flow ohne Browser: Freigabe der Seite /device über POST /api/auth, wie in mailserver/tests/hilfe.py. */
    private suspend fun anmelden(adresse: String, passwort: String): Konto {
        val base = policy.normalize(url!!)
        // Stalwart meldet selbst an: Anmeldeserver gleich Mailserver, Client wird dynamisch registriert.
        val setup = oauth.prepare(base, null, "OpenMail Android Integrationstest")
        val ep = setup.endpoints
        val clientId = setup.clientId
        val code = oauth.startDevice(ep, clientId, setup.scope)
        val body = buildJsonObject {
            put("type", "authDevice"); put("accountName", adresse); put("accountSecret", passwort)
            put("code", code.userCode); put("consent", true)
        }.toString().toRequestBody("application/json".toMediaType())
        http.send(Request.Builder().url(base.resolve("/api/auth")!!).post(body).build()).use {
            val antwort = it.body!!.string()
            assertEquals("HTTP ${it.code} $antwort (Passwortlänge ${passwort.length})", 200, it.code)
            assertTrue("Freigabe: $antwort", antwort.contains("verified"))
        }
        val tokens = oauth.awaitDevice(ep, clientId, code)
        val store = FakeStore(StoredSession(base.toString(), base.toString(), clientId, tokens.access, tokens.refresh))
        val source = SessionTokenSource(store, oauth, base)
        return Konto(store, source, JmapClient(http, base, source, policy))
    }

    private suspend fun <T> warten(sek: Int = 20, block: suspend () -> T?): T? {
        repeat(sek) { block()?.let { return it }; delay(1000) }
        return null
    }

    @Test fun `Anmelden Postfächer Senden Lesen Markieren Löschen`() = runBlocking {
        requireDev()
        val alice = anmelden("alice@example.test", alicePw!!)
        val bob = anmelden("bob@example.test", bobPw!!)

        val boxes = alice.jmap.mailboxes()
        val roles = boxes.mapNotNull { it.role }.toSet()
        assertTrue(roles.toString(), roles.containsAll(listOf("inbox", "drafts", "sent", "trash")))

        val betreff = "Integrationstest ${UUID.randomUUID()}"
        alice.jmap.send(OutgoingMail(listOf(Address("Bob", "bob@example.test")), subject = betreff, body = "Hallo Bob,\nÄÖÜ ß\n"))

        val bobInbox = bob.jmap.mailboxes().first { it.role == "inbox" }
        val angekommen = warten { bob.jmap.emails(bobInbox.id).items.firstOrNull { it.subject == betreff } }
        assertNotNull("Mail kam bei Bob nicht an", angekommen)
        assertFalse(angekommen!!.seen)

        val detail = bob.jmap.email(angekommen.id)
        assertEquals("Hallo Bob,\nÄÖÜ ß\n", detail.text?.replace("\r\n", "\n"))
        assertEquals("alice@example.test", detail.from.single().email)

        bob.jmap.setSeen(detail.id, true)
        assertTrue(bob.jmap.email(detail.id).seen)
        bob.jmap.setSeen(detail.id, false)
        assertFalse(bob.jmap.email(detail.id).seen)

        val aliceSent = alice.jmap.mailboxes().first { it.role == "sent" }
        assertNotNull("Mail fehlt in Gesendet", alice.jmap.emails(aliceSent.id).items.firstOrNull { it.subject == betreff })

        val trash = bob.jmap.mailboxes().first { it.role == "trash" }
        bob.jmap.delete(detail.id, detail.mailboxIds, trash.id)
        assertNotNull("Mail nicht im Papierkorb", bob.jmap.emails(trash.id).items.firstOrNull { it.subject == betreff })
        assertTrue(bob.jmap.emails(bobInbox.id).items.none { it.subject == betreff })
        val imPapierkorb = bob.jmap.emails(trash.id).items.first { it.subject == betreff }
        bob.jmap.delete(imPapierkorb.id, imPapierkorb.mailboxIds, trash.id)
        assertTrue(bob.jmap.emails(trash.id).items.none { it.subject == betreff })
    }

    @Test fun `Mail mit Anhang und HTML wird gelesen und der Anhang geladen`() = runBlocking {
        requireDev()
        val bob = anmelden("bob@example.test", bobPw!!)
        val s = bob.jmap.session()
        val token = bob.store.session!!.accessToken!!
        val betreff = "Anhangtest ${UUID.randomUUID()}"
        val raw = """
            From: Test <alice@example.test>
            To: bob@example.test
            Subject: $betreff
            Date: Mon, 14 Dec 2026 10:00:00 +0000
            Message-ID: <${UUID.randomUUID()}@example.test>
            MIME-Version: 1.0
            Content-Type: multipart/mixed; boundary="B"

            --B
            Content-Type: multipart/alternative; boundary="A"

            --A
            Content-Type: text/plain; charset=utf-8

            Nur Text
            --A
            Content-Type: text/html; charset=utf-8

            <p>Nur <b>HTML</b></p>
            --A--
            --B
            Content-Type: application/octet-stream; name="daten.bin"
            Content-Disposition: attachment; filename="daten.bin"
            Content-Transfer-Encoding: base64

            SGFsbG8gQW5oYW5n
            --B--
        """.trimIndent().replace("\n", "\r\n") + "\r\n"
        val upUrl = s.uploadUrl.replace("{accountId}", s.accountId)
        val blob = http.newCall(Request.Builder().url(upUrl).header("Authorization", "Bearer $token")
            .post(raw.toRequestBody("message/rfc822".toMediaType())).build()).execute().use {
            assertTrue("Upload HTTP ${it.code}", it.code in 200..201)
            Json.parseToJsonElement(it.body!!.string()).jsonObject["blobId"].toString().trim('"')
        }
        val inbox = bob.jmap.mailboxes().first { it.role == "inbox" }
        val api = s.apiUrl
        val imp = """{"using":["urn:ietf:params:jmap:core","urn:ietf:params:jmap:mail"],"methodCalls":[["Email/import",{"accountId":"${s.accountId}","emails":{"i1":{"blobId":"$blob","mailboxIds":{"${inbox.id}":true}}}},"c0"]]}"""
        http.newCall(Request.Builder().url(api).header("Authorization", "Bearer $token").post(imp.toRequestBody("application/json".toMediaType())).build())
            .execute().use { assertTrue(it.body!!.string().contains("\"created\"")) }

        val item = bob.jmap.emails(inbox.id).items.first { it.subject == betreff }
        assertTrue(item.hasAttachment)
        val d = bob.jmap.email(item.id)
        assertEquals("Nur Text", d.text?.trim())
        assertTrue(d.html!!.contains("<b>HTML</b>"))
        val a = d.attachments.single()
        assertEquals("daten.bin", a.name)
        val ziel = tmp.newFile()
        bob.jmap.download(a, ziel)
        assertEquals("Hallo Anhang", ziel.readText())
        bob.jmap.delete(d.id, d.mailboxIds, null)
    }

    @Test fun `Ungelesen-Zähler Sammel-Markieren Papierkorb und Rückgängig`() = runBlocking {
        requireDev()
        val alice = anmelden("alice@example.test", alicePw!!)
        val bob = anmelden("bob@example.test", bobPw!!)
        val konten = bob.jmap.session().accounts
        val konto = bob.jmap.session().accountId
        val inbox = bob.jmap.mailboxes().first { it.role == "inbox" }
        val trash = bob.jmap.mailboxes().first { it.role == "trash" }

        val vorher = bob.jmap.unreadByAccount(konten)[konto]
        assertNotNull("Zähler für das Konto fehlt", vorher)

        val kennung = UUID.randomUUID().toString()
        val betreffe = listOf("Sammeltest A $kennung", "Sammeltest B $kennung")
        betreffe.forEach { alice.jmap.send(OutgoingMail(listOf(Address("Bob", "bob@example.test")), subject = it, body = "x")) }
        val zwei = warten { bob.jmap.emails(inbox.id).items.filter { it.subject in betreffe }.takeIf { it.size == 2 } }
        assertNotNull("Mails kamen bei Bob nicht an", zwei)
        val ids = zwei!!.map { it.id }

        assertEquals(vorher!! + 2, warten { bob.jmap.unreadByAccount(konten)[konto]?.takeIf { it == vorher + 2 } })
        val ungelesen = bob.jmap.unreadMails(konten)
        assertTrue(ungelesen.map { it.mail.id }.containsAll(ids))
        assertTrue(ungelesen.all { it.accountId == konto && !it.mail.seen })
        assertEquals(ungelesen.map { it.mail.receivedAt }.sortedDescending(), ungelesen.map { it.mail.receivedAt })

        bob.jmap.setSeen(ids, true)
        assertEquals(vorher, bob.jmap.unreadByAccount(konten)[konto])
        assertTrue(bob.jmap.emails(inbox.id).items.filter { it.id in ids }.all { it.seen })
        bob.jmap.setSeen(ids, false)
        assertEquals(vorher + 2, bob.jmap.unreadByAccount(konten)[konto])

        val items = bob.jmap.emails(inbox.id).items.filter { it.id in ids }
        assertEquals(2, items.size)
        bob.jmap.trashOrDestroy(items, trash.id)
        val imKorb = bob.jmap.emails(trash.id).items.filter { it.id in ids }
        assertEquals(2, imKorb.size)
        assertTrue(bob.jmap.emails(inbox.id).items.none { it.id in ids })

        bob.jmap.restore(items)
        val zurueck = bob.jmap.emails(inbox.id).items.filter { it.id in ids }
        assertEquals(2, zurueck.size)
        assertTrue(zurueck.all { it.mailboxIds == setOf(inbox.id) })

        // Aufräumen: erst in den Papierkorb, dann endgültig (gemischt in einem Aufruf).
        bob.jmap.trashOrDestroy(zurueck, trash.id)
        bob.jmap.trashOrDestroy(bob.jmap.emails(trash.id).items.filter { it.id in ids }, trash.id)
        assertTrue(bob.jmap.emails(trash.id).items.none { it.id in ids })
    }

    @Test fun `Speicheranzeige liefert null oder plausible Werte`() = runBlocking {
        requireDev()
        val bob = anmelden("bob@example.test", bobPw!!)
        val angeboten = JmapClient.QUOTA in bob.jmap.session().capabilities
        val q = bob.jmap.quota()
        if (!angeboten) assertEquals(null, q)
        if (q != null) {
            assertTrue(q.usedBytes >= 0)
            assertTrue(q.limitBytes == null || q.limitBytes > 0)
        }
    }

    @Test fun `Widerruf am Server führt zu SessionRevoked und löscht lokal`() = runBlocking {
        requireDev()
        val alice = anmelden("alice@example.test", alicePw!!)
        assertTrue(alice.jmap.mailboxes().isNotEmpty())
        val st = alice.store.session!!
        // Gerätesperre: Refresh-Token am Server widerrufen (wie /auth/revoke durch die Verwaltung).
        val form = okhttp3.FormBody.Builder().add("token", st.refreshToken!!).add("client_id", st.clientId).build()
        http.newCall(Request.Builder().url(policy.normalize(url!!).resolve("/auth/revoke")!!).post(form).build()).execute().use {
            assertTrue("Revoke HTTP ${it.code}", it.code in 200..299)
        }
        // Der JMAP-Aufruf mit dem noch gecachten Access-Token darf je nach Server noch gelingen. Nach 401 muss der Refresh scheitern.
        val ergebnis = runCatching {
            alice.source.token(stale = alice.store.session?.accessToken)
        }.exceptionOrNull()
        assertTrue("erwartet SessionRevoked, war $ergebnis", ergebnis is SessionRevokedException)
        assertEquals(null, alice.store.session)
    }
}
