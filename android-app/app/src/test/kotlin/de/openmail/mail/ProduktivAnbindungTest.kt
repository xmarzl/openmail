package de.openmail.mail

import kotlinx.coroutines.runBlocking
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Prüflauf gegen den Produktiv-Server (Release-Regeln, nur HTTPS). Läuft nur mit `OPENMAIL_PROD_CHECK=1` und `OPENMAIL_PROD_MAIL`, `OPENMAIL_PROD_ISSUER`, `OPENMAIL_PROD_CLIENT_ID`.
 * Ohne Anmeldung: Discovery, Geräte-Anfrage, ein Abfrage-Schritt mit dem echten Gerätecode (erwartet `authorization_pending`), anonyme Sitzung.
 * Mit `OPENMAIL_PROD_LOGIN=1` zusätzlich die Abnahme: Der Nutzer bestätigt den ausgegebenen Link im Browser.
 * Ausgegeben werden nie Tokens, Codes für Geräte oder Mailinhalt. Nur Zähler und Kontoname.
 */
class ProduktivAnbindungTest {
    // Echte Adressen kommen nur aus der Umgebung, nie aus dem Quelltext.
    private val mail = System.getenv("OPENMAIL_PROD_MAIL").orEmpty()
    private val issuer = System.getenv("OPENMAIL_PROD_ISSUER").orEmpty()
    private val clientId = System.getenv("OPENMAIL_PROD_CLIENT_ID").orEmpty()
    private val http = newHttpClient()
    private val policy = ServerPolicy(allowCleartext = false)
    private val oauth = OAuthClient(http, policy)

    private fun enabled() {
        assumeTrue("OPENMAIL_PROD_CHECK=1 nicht gesetzt", System.getenv("OPENMAIL_PROD_CHECK") == "1")
        assumeTrue("OPENMAIL_PROD_MAIL, _ISSUER und _CLIENT_ID fehlen", mail.isNotEmpty() && issuer.isNotEmpty() && clientId.isNotEmpty())
    }

    @Test fun `Discovery Geräte-Anfrage und erster Abfrage-Schritt gegen Authelia`() = runBlocking {
        enabled()
        val config = LoginConfig.resolve(mail, issuer, clientId, policy)
        val setup = oauth.prepare(config.issuerUrl, config.clientId, "OpenMail Android")
        println("Scope: ${setup.scope}  Registrierung vorhanden: ${setup.endpoints.registration != null}")
        assertEquals("openid profile email offline_access", setup.scope)
        assertEquals(clientId, setup.clientId)
        val code = oauth.startDevice(setup.endpoints, setup.clientId, setup.scope)
        assertNotNull(code.verificationUriComplete)
        assertTrue(code.verificationUriComplete!!.startsWith("https://"))
        println("Nutzercode-Format ok: ${Regex("^[A-Za-z0-9-]{6,}$").matches(code.userCode)}  Intervall ${code.intervalSeconds}s  gültig ${code.expiresInSeconds}s")
        // Ein Abfrage-Schritt ohne Bestätigung muss authorization_pending liefern.
        val form = okhttp3.FormBody.Builder()
            .add("grant_type", OAuthClient.DEVICE_GRANT).add("device_code", code.deviceCode).add("client_id", setup.clientId).build()
        http.send(Request.Builder().url(setup.endpoints.token).post(form).build()).use {
            val err = it.text().let { b -> Regex("\"error\"\\s*:\\s*\"([a-z_]+)\"").find(b)?.groupValues?.get(1) }
            println("Erste Abfrage vor der Bestätigung: HTTP ${it.code}, Fehlercode $err")
            assertEquals("authorization_pending", err)
        }
    }

    @Test fun `anonyme JMAP-Sitzung ist kein Login-Erfolg`() = runBlocking {
        enabled()
        val url = policy.normalize(mail).newBuilder().encodedPath("/.well-known/jmap").build()
        http.send(Request.Builder().url(url).build()).use { r ->
            val body = r.text()
            println("Anonyme Sitzung: HTTP ${r.code}  accounts leer: ${body.contains("\"accounts\":{}")}")
            assertEquals(200, r.code)
            assertTrue("anonym darf kein Konto sichtbar sein", body.contains("\"accounts\":{}"))
        }
    }

    @Test fun `Abnahme Anmeldung per Geräte-Flow Sitzung Posteingang und Refresh`() = runBlocking {
        enabled()
        assumeTrue("OPENMAIL_PROD_LOGIN=1 nicht gesetzt", System.getenv("OPENMAIL_PROD_LOGIN") == "1")
        val config = LoginConfig.resolve(mail, issuer, clientId, policy)
        val setup = oauth.prepare(config.issuerUrl, config.clientId, "OpenMail Android")
        val code = oauth.startDevice(setup.endpoints, setup.clientId, setup.scope)
        println("BITTE IM BROWSER BESTAETIGEN: ${code.verificationUriComplete}")
        System.out.flush()
        val tokens = oauth.awaitDevice(setup.endpoints, setup.clientId, code)
        assertTrue("Refresh-Token fehlt (offline_access)", tokens.refresh != null)
        println("Anmeldung ok. Refresh-Token vorhanden.")
        val store = FakeStore(StoredSession(config.mailUrl.toString(), config.issuerUrl.toString(), setup.clientId, tokens.access, tokens.refresh))
        val source = SessionTokenSource(store, oauth, config.issuerUrl)
        val jmap = JmapClient(http, config.mailUrl, source, policy)
        val s = jmap.session()
        println("Konto: ${s.username}  Konten in der Sitzung: ${s.accounts.size} (${s.accounts.count { !it.isPersonal }} geteilt)")
        s.accounts.forEach { println("  - ${it.name}  persönlich=${it.isPersonal}  schreibgeschützt=${it.isReadOnly}") }
        assertTrue(s.accounts.isNotEmpty())
        val boxes = jmap.mailboxes()
        println("Postfächer: ${boxes.map { it.name }}")
        val inbox = boxes.first { it.role == "inbox" }
        val page = jmap.emails(inbox.id, 0, 5)
        println("Posteingang: ${page.total} Nachrichten, ${page.items.size} geladen")
        // Refresh mit Rotation: neues Access- und Refresh-Token, danach läuft JMAP weiter.
        val oldRefresh = store.session!!.refreshToken
        source.token(stale = store.session!!.accessToken)
        val rotated = store.session!!.refreshToken != oldRefresh
        println("Refresh ok. Refresh-Token rotiert: $rotated")
        assertFalse(store.session!!.accessToken == tokens.access)
        assertTrue(jmap.mailboxes().isNotEmpty())
    }
}
