package de.openmail.mail

import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OAuthClientTest {
    private lateinit var server: MockWebServer
    private lateinit var dispatcher: PathDispatcher
    private val pauses = mutableListOf<Long>()
    private lateinit var oauth: OAuthClient

    @Before fun setUp() {
        server = MockWebServer()
        dispatcher = PathDispatcher()
        server.dispatcher = dispatcher
        server.start()
        oauth = OAuthClient(testClient(), cleartextPolicy) { pauses += it }
        val b = server.url("/")
        dispatcher.on("/.well-known/oauth-authorization-server") {
            json("""{"registration_endpoint":"${b}auth/register","device_authorization_endpoint":"${b}auth/device","token_endpoint":"${b}auth/token"}""")
        }
    }

    @After fun tearDown() = server.shutdown()

    private suspend fun endpoints() = oauth.discover(server.baseUrl())

    @Test fun `Discovery liefert die drei Endpunkte`() = runTest {
        val ep = endpoints()
        assertTrue(ep.token.encodedPath.endsWith("/auth/token"))
        assertTrue(ep.device.encodedPath.endsWith("/auth/device"))
        assertTrue(ep.registration!!.encodedPath.endsWith("/auth/register"))
    }

    @Test fun `Discovery lehnt fehlendes Feld ab`() = runTest {
        dispatcher.on("/.well-known/oauth-authorization-server") { json("""{"token_endpoint":"http://127.0.0.1/x"}""") }
        assertThrows(ServerException::class.java) { kotlinx.coroutines.runBlocking { endpoints() } }
    }

    @Test fun `Registrierung sendet öffentlichen Client und liefert client_id`() = runTest {
        dispatcher.on("/auth/register") { json("""{"client_id":"abc"}""", 201) }
        assertEquals("abc", oauth.register(endpoints(), "OpenMail Android"))
        val body = dispatcher.seen.last { it.path == "/auth/register" }.body.readUtf8()
        assertTrue(body.contains("\"token_endpoint_auth_method\":\"none\""))
        assertTrue(body.contains("device_code"))
    }

    @Test fun `Device Flow wartet bei pending und liefert dann Tokens`() = runTest {
        dispatcher.on("/auth/device") { json("""{"device_code":"dc","user_code":"ABCD-1234","verification_uri":"http://x/verify","interval":2,"expires_in":600}""") }
        var polls = 0
        dispatcher.on("/auth/token") {
            polls++
            if (polls < 3) json("""{"error":"authorization_pending"}""", 400) else json("""{"access_token":"A","refresh_token":"R"}""")
        }
        val ep = endpoints()
        val code = oauth.startDevice(ep, "cid", "scope")
        assertEquals("ABCD-1234", code.userCode)
        val t = oauth.awaitDevice(ep, "cid", code)
        assertEquals(Tokens("A", "R"), t)
        assertEquals(listOf(2000L, 2000L, 2000L), pauses)
        val form = dispatcher.seen.last { it.path == "/auth/token" }.body.readUtf8()
        assertTrue(form.contains("device_code=dc"))
        assertTrue(form.contains("client_id=cid"))
    }

    @Test fun `slow_down verlängert den Abstand um 5 Sekunden`() = runTest {
        dispatcher.on("/auth/device") { json("""{"device_code":"dc","user_code":"U","verification_uri":"http://x","interval":1,"expires_in":600}""") }
        var polls = 0
        dispatcher.on("/auth/token") {
            polls++
            when (polls) { 1 -> json("""{"error":"slow_down"}""", 400); else -> json("""{"access_token":"A"}""") }
        }
        val ep = endpoints()
        oauth.awaitDevice(ep, "cid", oauth.startDevice(ep, "cid", "scope"))
        assertEquals(listOf(1000L, 6000L), pauses)
    }

    @Test fun `HTTP 429 beim Abfragen verlängert den Abstand statt abzubrechen`() = runTest {
        dispatcher.on("/auth/device") { json("""{"device_code":"dc","user_code":"U","verification_uri":"http://x","interval":1,"expires_in":600}""") }
        var polls = 0
        dispatcher.on("/auth/token") { polls++; if (polls == 1) json("{}", 429) else json("""{"access_token":"A"}""") }
        val ep = endpoints()
        assertEquals(Tokens("A", null), oauth.awaitDevice(ep, "cid", oauth.startDevice(ep, "cid", "scope")))
        assertEquals(listOf(1000L, 6000L), pauses)
    }

    @Test fun `abgelehnte Anmeldung wirft LoginFailed`() = runTest {
        dispatcher.on("/auth/device") { json("""{"device_code":"dc","user_code":"U","verification_uri":"http://x"}""") }
        dispatcher.on("/auth/token") { json("""{"error":"access_denied"}""", 400) }
        val ep = endpoints()
        val e = runCatching { oauth.awaitDevice(ep, "cid", oauth.startDevice(ep, "cid", "scope")) }.exceptionOrNull()
        assertTrue(e is LoginFailedException)
    }

    @Test fun `abgelaufener Code wirft LoginFailed`() = runTest {
        dispatcher.on("/auth/device") { json("""{"device_code":"dc","user_code":"U","verification_uri":"http://x","interval":5,"expires_in":10}""") }
        dispatcher.on("/auth/token") { json("""{"error":"authorization_pending"}""", 400) }
        val ep = endpoints()
        val e = runCatching { oauth.awaitDevice(ep, "cid", oauth.startDevice(ep, "cid", "scope")) }.exceptionOrNull()
        assertTrue(e is LoginFailedException)
        assertEquals(2, pauses.size)
    }

    @Test fun `Refresh liefert neue Tokens mit Rotation`() = runTest {
        dispatcher.on("/auth/token") { json("""{"access_token":"A2","refresh_token":"R2"}""") }
        assertEquals(Tokens("A2", "R2"), oauth.refresh(endpoints(), "cid", "R1"))
        val form = dispatcher.seen.last { it.path == "/auth/token" }.body.readUtf8()
        assertTrue(form.contains("grant_type=refresh_token"))
        assertTrue(form.contains("refresh_token=R1"))
    }

    @Test fun `Refresh mit 400 oder 401 heißt Anmeldung gesperrt`() = runTest {
        for (code in listOf(400, 401)) {
            dispatcher.on("/auth/token") { json("""{"error":"invalid_grant"}""", code) }
            val e = runCatching { oauth.refresh(endpoints(), "cid", "R1") }.exceptionOrNull()
            assertTrue("HTTP $code", e is SessionRevokedException)
        }
    }

    @Test fun `Refresh mit 500 ist kein Sperr-Signal`() = runTest {
        dispatcher.on("/auth/token") { json("{}", 500) }
        val e = runCatching { oauth.refresh(endpoints(), "cid", "R1") }.exceptionOrNull()
        assertTrue(e is ServerException)
    }

    @Test fun `Tokens und Geräte-Code erscheinen nicht in toString`() {
        assertEquals("Tokens(***)", Tokens("geheim", "geheim2").toString())
        assertNull(DeviceCode("geheim", "U", "v", null, 5, 600).toString().takeIf { it.contains("geheim") })
    }
}
