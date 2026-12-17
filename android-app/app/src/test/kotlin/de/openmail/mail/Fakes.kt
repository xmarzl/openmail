package de.openmail.mail

import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest

class FakeStore(var session: StoredSession? = null) : SecretStore {
    var clears = 0
    override fun load() = session
    override fun save(session: StoredSession) { this.session = session }
    override fun clear() { session = null; clears++ }
}

class FixedTokens(var current: String = "tok1", private val failOnRefresh: Boolean = false) : TokenSource {
    var refreshes = 0
    override suspend fun token(stale: String?): String {
        if (stale == null || stale != current) return current
        if (failOnRefresh) throw SessionRevokedException()
        refreshes++
        current = "tok${refreshes + 1}"
        return current
    }
}

val cleartextPolicy = ServerPolicy(allowCleartext = true)

fun MockWebServer.baseUrl(): HttpUrl = url("/").newBuilder().encodedPath("/").build()

fun json(body: String, code: Int = 200) = MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

/** Dispatcher nach Pfad. Gibt für unbekannte Pfade 404. */
class PathDispatcher(private val routes: MutableMap<String, (RecordedRequest) -> MockResponse> = mutableMapOf()) : okhttp3.mockwebserver.Dispatcher() {
    val seen = mutableListOf<RecordedRequest>()
    fun on(path: String, handler: (RecordedRequest) -> MockResponse) { routes[path] = handler }
    override fun dispatch(request: RecordedRequest): MockResponse {
        seen += request
        val path = request.path!!.substringBefore('?')
        return routes[path]?.invoke(request) ?: MockResponse().setResponseCode(404)
    }
}

fun testClient(): OkHttpClient = newHttpClient()
