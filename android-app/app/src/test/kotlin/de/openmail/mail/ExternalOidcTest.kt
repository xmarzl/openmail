package de.openmail.mail

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Externer OIDC-Anbieter wie Authelia: feste Client-ID, keine Registrierung, getrennter Mailserver. */
class ExternalOidcTest {
    private lateinit var auth: MockWebServer
    private lateinit var mail: MockWebServer
    private lateinit var authRoutes: PathDispatcher
    private lateinit var mailRoutes: PathDispatcher
    private val pauses = mutableListOf<Long>()
    private lateinit var oauth: OAuthClient

    private val autheliaDiscovery = { b: String ->
        """{"issuer":"$b","device_authorization_endpoint":"${b}api/oidc/device-authorization","token_endpoint":"${b}api/oidc/token",
            "scopes_supported":["offline_access","openid","profile","email","address","phone","groups"],
            "grant_types_supported":["urn:ietf:params:oauth:grant-type:device_code","refresh_token"]}"""
    }

    @Before fun setUp() {
        auth = MockWebServer(); authRoutes = PathDispatcher(); auth.dispatcher = authRoutes; auth.start()
        mail = MockWebServer(); mailRoutes = PathDispatcher(); mail.dispatcher = mailRoutes; mail.start()
        oauth = OAuthClient(testClient(), cleartextPolicy) { pauses += it }
        val b = auth.url("/").toString()
        authRoutes.on("/.well-known/oauth-authorization-server") { json(autheliaDiscovery(b)) }
        authRoutes.on("/api/oidc/device-authorization") {
            json("""{"device_code":"dc","user_code":"AB12-CD34","verification_uri":"${b}device","verification_uri_complete":"${b}device?user_code=AB12-CD34","interval":2,"expires_in":600}""")
        }
    }

    @After fun tearDown() { auth.shutdown(); mail.shutdown() }

    @Test fun `Discovery nur beim Anmeldeserver und nie beim Mailserver`() = runTest {
        oauth.prepare(auth.baseUrl(), "openmail-android", "OpenMail")
        assertTrue(authRoutes.seen.isNotEmpty())
        assertEquals("Mailserver darf keine Anfrage sehen", 0, mail.requestCount)
    }

    @Test fun `ohne registration_endpoint wird die feste Client-ID genutzt und nicht registriert`() = runTest {
        val setup = oauth.prepare(auth.baseUrl(), "openmail-android", "OpenMail")
        assertEquals("openmail-android", setup.clientId)
        assertNull(setup.endpoints.registration)
        assertTrue(authRoutes.seen.none { it.method == "POST" })
    }

    @Test fun `Scope für Authelia sind die OpenID-Scopes ohne Mail-Scope`() = runTest {
        val setup = oauth.prepare(auth.baseUrl(), "openmail-android", "OpenMail")
        assertEquals("openid profile email offline_access", setup.scope)
        assertFalse(setup.scope.contains("mail:"))
    }

    @Test fun `Geräte-Anfrage sendet client_id und Scope und nutzt verification_uri_complete`() = runTest {
        val setup = oauth.prepare(auth.baseUrl(), "openmail-android", "OpenMail")
        val code = oauth.startDevice(setup.endpoints, setup.clientId, setup.scope)
        assertTrue(code.verificationUriComplete!!.endsWith("device?user_code=AB12-CD34"))
        val form = authRoutes.seen.last { it.path == "/api/oidc/device-authorization" }.body.readUtf8()
        assertTrue(form, form.contains("client_id=openmail-android"))
        // Die Kodierung (%20 oder +) ist gleichwertig. Entscheidend ist der dekodierte Wert.
        assertTrue(form, java.net.URLDecoder.decode(form, "UTF-8").contains("scope=openid profile email offline_access"))
        assertFalse("kein Client-Geheimnis", form.contains("client_secret"))
    }

    @Test fun `ohne feste Client-ID und ohne Registrierung gibt es eine klare Fehlermeldung`() = runTest {
        val e = runCatching { oauth.prepare(auth.baseUrl(), null, "OpenMail") }.exceptionOrNull()
        assertTrue(e is ServerException)
        assertTrue(e!!.message!!.contains("Client-ID"))
    }

    @Test fun `leere Client-ID zählt als nicht gesetzt`() = runTest {
        val e = runCatching { oauth.prepare(auth.baseUrl(), "  ", "OpenMail") }.exceptionOrNull()
        assertTrue(e is ServerException)
    }

    @Test fun `Discovery fällt auf openid-configuration zurück`() = runTest {
        val b = auth.url("/").toString()
        authRoutes.on("/.well-known/oauth-authorization-server") { MockResponse().setResponseCode(404) }
        authRoutes.on("/.well-known/openid-configuration") { json(autheliaDiscovery(b)) }
        val ep = oauth.discover(auth.baseUrl())
        assertTrue(ep.token.encodedPath.endsWith("/api/oidc/token"))
    }

    @Test fun `Discovery scheitert klar wenn beide Wege fehlen`() = runTest {
        authRoutes.on("/.well-known/oauth-authorization-server") { MockResponse().setResponseCode(404) }
        val e = runCatching { oauth.discover(auth.baseUrl()) }.exceptionOrNull()
        assertTrue(e is ServerException)
        assertTrue(e!!.message!!.contains("404"))
    }

    // --- Scope-Wahl ---------------------------------------------------------------------------------------

    @Test fun `Stalwart nennt den Mail-Scope und bekommt nur diesen`() {
        assertEquals(OAuthClient.MAIL_SCOPE, OAuthClient.chooseScope(listOf("openid", "offline_access", OAuthClient.MAIL_SCOPE)))
    }

    @Test fun `ohne Mail-Scope gelten die OpenID-Scopes`() {
        assertEquals("openid profile email offline_access", OAuthClient.chooseScope(listOf("openid", "profile", "email", "offline_access", "groups")))
    }

    @Test fun `nicht unterstützte OpenID-Scopes werden weggelassen`() {
        assertEquals("openid email", OAuthClient.chooseScope(listOf("openid", "email")))
    }

    @Test fun `ohne scopes_supported werden alle OpenID-Scopes angefragt`() {
        assertEquals("openid profile email offline_access", OAuthClient.chooseScope(null))
    }

    @Test fun `unbrauchbare Liste fällt auf die OpenID-Scopes zurück`() {
        assertEquals("openid profile email offline_access", OAuthClient.chooseScope(listOf("groups")))
    }

    // --- Aussteller ---------------------------------------------------------------------------------------

    @Test fun `gemeldeter Aussteller muss zur Adresse passen`() {
        assertTrue(OAuthClient.issuerMatches("https://auth.example.test", "https://auth.example.test/"))
        assertTrue(OAuthClient.issuerMatches(null, "https://auth.example.test/"))
        assertFalse(OAuthClient.issuerMatches("https://evil.example.test", "https://auth.example.test/"))
    }

    // --- Polling ------------------------------------------------------------------------------------------

    private suspend fun codeAndEndpoints(): Triple<OAuthEndpoints, String, DeviceCode> {
        val setup = oauth.prepare(auth.baseUrl(), "openmail-android", "OpenMail")
        return Triple(setup.endpoints, setup.clientId, oauth.startDevice(setup.endpoints, setup.clientId, setup.scope))
    }

    @Test fun `Polling wartet bei pending erhöht bei slow_down und liefert Tokens`() = runTest {
        var n = 0
        authRoutes.on("/api/oidc/token") {
            n++
            when (n) {
                1 -> json("""{"error":"authorization_pending"}""", 400)
                2 -> json("""{"error":"slow_down"}""", 400)
                else -> json("""{"access_token":"authelia_at_x","refresh_token":"authelia_rt_x","token_type":"bearer","expires_in":3600}""")
            }
        }
        val (ep, cid, code) = codeAndEndpoints()
        assertEquals(Tokens("authelia_at_x", "authelia_rt_x"), oauth.awaitDevice(ep, cid, code))
        assertEquals(listOf(2000L, 2000L, 7000L), pauses)
        val form = authRoutes.seen.last { it.path == "/api/oidc/token" }.body.readUtf8()
        assertTrue(form.contains("grant_type=urn%3Aietf%3Aparams%3Aoauth%3Agrant-type%3Adevice_code"))
        assertTrue(form.contains("client_id=openmail-android"))
    }

    @Test fun `expired_token bricht sauber ab`() = runTest {
        authRoutes.on("/api/oidc/token") { json("""{"error":"expired_token"}""", 400) }
        val (ep, cid, code) = codeAndEndpoints()
        val e = runCatching { oauth.awaitDevice(ep, cid, code) }.exceptionOrNull()
        assertTrue(e is LoginFailedException)
    }

    @Test fun `access_denied bricht sauber ab`() = runTest {
        authRoutes.on("/api/oidc/token") { json("""{"error":"access_denied"}""", 400) }
        val (ep, cid, code) = codeAndEndpoints()
        val e = runCatching { oauth.awaitDevice(ep, cid, code) }.exceptionOrNull()
        assertTrue(e is LoginFailedException)
    }

    @Test fun `invalid_scope wird als Serverfehler mit Fehlercode gemeldet`() = runTest {
        authRoutes.on("/api/oidc/token") { json("""{"error":"invalid_scope"}""", 400) }
        val (ep, cid, code) = codeAndEndpoints()
        val e = runCatching { oauth.awaitDevice(ep, cid, code) }.exceptionOrNull()
        assertTrue(e is ServerException)
        assertTrue(e!!.message!!.contains("invalid_scope"))
    }

    // --- Refresh mit Rotation -----------------------------------------------------------------------------

    @Test fun `Refresh-Rotation Mailserver bleibt unberührt und das neue Token gilt für den nächsten Refresh`() = runTest {
        var n = 0
        authRoutes.on("/api/oidc/token") {
            n++
            json("""{"access_token":"A$n","refresh_token":"R${n + 1}"}""")
        }
        val b = auth.url("/")
        val store = FakeStore(StoredSession(mail.url("/").toString(), b.toString(), "openmail-android", "A0", "R1"))
        val source = SessionTokenSource(store, oauth, auth.baseUrl())
        assertEquals("A1", source.token("A0"))
        assertEquals("R2", store.session?.refreshToken)
        assertEquals("A2", source.token("A1"))
        assertEquals("R3", store.session?.refreshToken)
        val forms = authRoutes.seen.filter { it.path == "/api/oidc/token" }.map { it.body.readUtf8() }
        assertTrue("erster Refresh mit R1", forms[0].contains("refresh_token=R1"))
        assertTrue("zweiter Refresh mit dem neuen R2, nie mit dem alten", forms[1].contains("refresh_token=R2") && !forms[1].contains("refresh_token=R1"))
        assertTrue(forms.all { it.contains("client_id=openmail-android") })
        assertEquals("Der Mailserver sieht keine Anmelde-Anfrage", 0, mail.requestCount)
    }

    @Test fun `Refresh mit invalid_grant gilt als gesperrt`() = runTest {
        authRoutes.on("/api/oidc/token") { json("""{"error":"invalid_grant"}""", 400) }
        val store = FakeStore(StoredSession(mail.url("/").toString(), auth.url("/").toString(), "openmail-android", "A0", "R1"))
        val source = SessionTokenSource(store, oauth, auth.baseUrl())
        val e = runCatching { source.token("A0") }.exceptionOrNull()
        assertTrue(e is SessionRevokedException)
        assertNull(store.session)
    }
}
