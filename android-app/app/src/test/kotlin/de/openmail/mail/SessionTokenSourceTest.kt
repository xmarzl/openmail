package de.openmail.mail

import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class SessionTokenSourceTest {
    private lateinit var server: MockWebServer
    private lateinit var dispatcher: PathDispatcher
    private lateinit var store: FakeStore
    private lateinit var source: SessionTokenSource

    @Before fun setUp() {
        server = MockWebServer()
        dispatcher = PathDispatcher()
        server.dispatcher = dispatcher
        server.start()
        val b = server.url("/")
        dispatcher.on("/.well-known/oauth-authorization-server") {
            json("""{"registration_endpoint":"${b}r","device_authorization_endpoint":"${b}d","token_endpoint":"${b}auth/token"}""")
        }
        store = FakeStore(StoredSession(b.toString(), b.toString(), "cid", "A1", "R1"))
        source = SessionTokenSource(store, OAuthClient(testClient(), cleartextPolicy) {}, server.baseUrl())
    }

    @After fun tearDown() = server.shutdown()

    @Test fun `gültiges Access-Token wird ohne Netz geliefert`() = runTest {
        assertEquals("A1", source.token(null))
        assertTrue(dispatcher.seen.isEmpty())
    }

    @Test fun `abgelehntes Token wird erneuert und das neue Refresh-Token gespeichert`() = runTest {
        dispatcher.on("/auth/token") { json("""{"access_token":"A2","refresh_token":"R2"}""") }
        assertEquals("A2", source.token("A1"))
        assertEquals("A2", store.session?.accessToken)
        assertEquals("R2", store.session?.refreshToken)
    }

    @Test fun `ohne neues Refresh-Token bleibt das alte erhalten`() = runTest {
        dispatcher.on("/auth/token") { json("""{"access_token":"A2"}""") }
        source.token("A1")
        assertEquals("R1", store.session?.refreshToken)
    }

    @Test fun `zwei gleichzeitige Erneuerungen senden das Refresh-Token nur einmal`() = runTest {
        dispatcher.on("/auth/token") { json("""{"access_token":"A2","refresh_token":"R2"}""") }
        val results = listOf(
            async { source.token("A1") },
            async { source.token("A1") },
        ).map { it.await() }
        assertEquals(listOf("A2", "A2"), results)
        assertEquals(1, dispatcher.seen.count { it.path == "/auth/token" })
    }

    @Test fun `abgelehntes Refresh-Token löscht lokal alles und meldet revoked`() = runTest {
        dispatcher.on("/auth/token") { json("""{"error":"invalid_grant"}""", 400) }
        val e = runCatching { source.token("A1") }.exceptionOrNull()
        assertTrue(e is SessionRevokedException)
        assertNull(store.session)
        assertEquals(1, store.clears)
    }

    @Test fun `ohne gespeicherte Sitzung ist die Anmeldung ungültig`() = runTest {
        store.session = null
        val e = runCatching { source.token(null) }.exceptionOrNull()
        assertTrue(e is SessionRevokedException)
    }

    @Test fun `zwei Instanzen auf demselben Speicher erneuern nur einmal (Oberfläche und Worker)`() = runTest {
        dispatcher.on("/auth/token") { json("""{"access_token":"A2","refresh_token":"R2"}""") }
        val other = SessionTokenSource(store, OAuthClient(testClient(), cleartextPolicy) {}, server.baseUrl())
        val results = listOf(
            async { source.token("A1") },
            async { other.token("A1") },
        ).map { it.await() }
        assertEquals(listOf("A2", "A2"), results)
        assertEquals(1, dispatcher.seen.count { it.path == "/auth/token" })
    }
}
