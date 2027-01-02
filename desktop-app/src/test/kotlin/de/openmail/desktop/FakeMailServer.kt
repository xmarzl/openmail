package de.openmail.desktop

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer

class FakeMail(
    val id: String,
    var subject: String,
    val fromName: String?,
    val fromEmail: String,
    val to: List<String>,
    val receivedAt: String,
    val text: String? = null,
    val html: String? = null,
    var seen: Boolean = false,
    var boxes: MutableSet<String> = mutableSetOf("inbox"),
    val attachment: Pair<String, ByteArray>? = null,
    val cc: List<String> = emptyList(),
    /** Eingebettetes Bild: Content-ID und Inhalt (PNG). */
    val inline: Pair<String, ByteArray>? = null,
)

/**
 * Kleiner Mail-Server nur für Tests: OAuth-Geräteanmeldung und JMAP so, wie der Kern sie gegen Stalwart nutzt.
 * Nur Testdaten (`example.test`). Hält den Zustand im Speicher, damit Abläufe (lesen, löschen, senden) echt wirken.
 */
class FakeMailServer : Dispatcher() {
    val server = MockWebServer()
    val user = "alice@example.test"
    /** Signatur der Identität am Server (geteilt von allen Apps). */
    @Volatile var signature = ""
    val shared = "team@example.test"
    val mails = mutableMapOf("a1" to mutableListOf<FakeMail>(), "a2" to mutableListOf())
    val boxNames = listOf("inbox" to "Inbox", "drafts" to "Drafts", "sent" to "Sent Items", "archive" to "Archive", "junk" to "Junk Mail", "trash" to "Deleted Items")
    /** So viele Abfragen des Geräte-Codes werden mit „noch nicht bestätigt“ beantwortet. -1: nie bestätigen. */
    @Volatile var pendingPolls = 0
    @Volatile var revoked = false
    @Volatile var quota: Pair<Long, Long>? = null
    val registeredNames = mutableListOf<String>()
    val sent = mutableListOf<JsonObject>()
    /** Veröffentlichtes Release für die Update-Suche: Version und Inhalt des Pakets. Null: kein Release (404). */
    @Volatile var release: Pair<String, ByteArray>? = null
    @Volatile var releaseChecks = 0
    private var tokenNo = 0
    private val validAccess = mutableSetOf<String>()
    private var nextId = 1000

    init {
        server.dispatcher = this
        server.start()
    }

    fun baseUrl(): HttpUrl = server.url("/").newBuilder().encodedPath("/").build()
    fun close() = server.shutdown()

    /** Macht alle ausgegebenen Access-Tokens ungültig (wie ein abgelaufenes Token). Refresh geht weiter. */
    fun expireAccessTokens() = synchronized(this) { validAccess.clear() }

    fun deliver(mail: FakeMail, account: String = "a1") = synchronized(this) { mails.getValue(account).add(mail) }

    @Synchronized
    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.path!!.substringBefore('?')
        return when {
            path == "/.well-known/oauth-authorization-server" -> json(buildJsonObject {
                put("issuer", baseUrl().toString().trimEnd('/'))
                put("registration_endpoint", server.url("/auth/register").toString())
                put("device_authorization_endpoint", server.url("/auth/device").toString())
                put("token_endpoint", server.url("/auth/token").toString())
                putJsonArray("scopes_supported") { add(JsonPrimitive("urn:ietf:params:oauth:scope:mail")) }
            })
            path == "/auth/register" -> {
                registeredNames += Json.parseToJsonElement(request.body.readUtf8()).jsonObject["client_name"]!!.jsonPrimitive.content
                json(buildJsonObject { put("client_id", "client-${registeredNames.size}") }, 201)
            }
            path == "/auth/device" -> json(buildJsonObject {
                put("device_code", "geheimer-geraetecode")
                put("user_code", "WDJB-MJHT")
                put("verification_uri", server.url("/geraet").toString())
                put("verification_uri_complete", server.url("/geraet?code=WDJB-MJHT").toString())
                put("interval", 1)
                // Groß genug: Tests fragen ohne echte Wartezeit ab und dürfen den Code nicht „ablaufen" lassen.
                put("expires_in", 10_000_000)
            })
            path == "/auth/token" -> token(request.body.readUtf8())
            path == "/.well-known/jmap" -> authed(request) { json(session()) }
            path == "/jmap/" -> authed(request) { json(api(Json.parseToJsonElement(request.body.readUtf8()).jsonObject)) }
            path.startsWith("/download/") -> authed(request) {
                val blob = path.split('/')[3]
                val data = mails.values.flatten().firstOrNull { it.attachment != null && "blob-${it.id}" == blob }?.attachment?.second
                    ?: mails.values.flatten().firstOrNull { it.inline != null && "inline-${it.id}" == blob }?.inline?.second
                if (data == null) MockResponse().setResponseCode(404) else MockResponse().setBody(Buffer().write(data))
            }
            path == "/repos/xmarzl/openmail/releases/latest" -> {
                releaseChecks++
                val r = release
                if (r == null) MockResponse().setResponseCode(404) else {
                    val sha = java.security.MessageDigest.getInstance("SHA-256").digest(r.second).joinToString("") { "%02x".format(it) }
                    json(buildJsonObject {
                        put("tag_name", "v${r.first}")
                        put("body", "Fehlerkorrekturen.")
                        putJsonArray("assets") {
                            listOf("apk", "dmg", "msi", "deb").forEach { ext ->
                                add(buildJsonObject {
                                    put("name", "openmail-${r.first}.$ext"); put("size", r.second.size); put("digest", "sha256:$sha")
                                    put("browser_download_url", baseUrl().toString() + "dl/openmail-${r.first}.$ext")
                                })
                            }
                        }
                    })
                }
            }
            path.startsWith("/dl/") -> release?.let { MockResponse().setBody(Buffer().write(it.second)) } ?: MockResponse().setResponseCode(404)
            else -> MockResponse().setResponseCode(404)
        }
    }

    private fun json(o: JsonObject, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(o.toString())

    private fun authed(request: RecordedRequest, handle: () -> MockResponse): MockResponse {
        val token = request.getHeader("Authorization")?.removePrefix("Bearer ")
        return if (revoked || token !in validAccess) MockResponse().setResponseCode(401) else handle()
    }

    private fun token(form: String): MockResponse {
        val error = { name: String -> json(buildJsonObject { put("error", name) }, 400) }
        if (revoked) return error("invalid_grant")
        if (form.contains("device_code")) {
            if (pendingPolls != 0) {
                if (pendingPolls > 0) pendingPolls--
                return error("authorization_pending")
            }
        } else if (!form.contains("refresh_token=refresh-")) {
            return error("invalid_grant")
        }
        tokenNo++
        validAccess += "access-$tokenNo"
        return json(buildJsonObject { put("access_token", "access-$tokenNo"); put("refresh_token", "refresh-$tokenNo") })
    }

    private fun session() = buildJsonObject {
        put("username", user)
        put("apiUrl", server.url("/jmap/").toString())
        put("downloadUrl", baseUrl().toString() + "download/{accountId}/{blobId}/{name}?accept={type}")
        put("uploadUrl", baseUrl().toString() + "upload/{accountId}/")
        putJsonObject("capabilities") {
            putJsonObject("urn:ietf:params:jmap:core") { put("maxCallsInRequest", 16); put("maxObjectsInSet", 500) }
            putJsonObject("urn:ietf:params:jmap:mail") {}
            putJsonObject("urn:ietf:params:jmap:submission") {}
            putJsonObject("urn:ietf:params:jmap:quota") {}
        }
        putJsonObject("primaryAccounts") { put("urn:ietf:params:jmap:mail", "a1") }
        putJsonObject("accounts") {
            putJsonObject("a1") { put("name", user); put("isPersonal", true); putJsonObject("accountCapabilities") { putJsonObject("urn:ietf:params:jmap:mail") {} } }
            putJsonObject("a2") { put("name", shared); put("isPersonal", false); putJsonObject("accountCapabilities") { putJsonObject("urn:ietf:params:jmap:mail") {} } }
        }
    }

    private fun api(body: JsonObject): JsonObject {
        val results = mutableMapOf<String, JsonObject>()
        val created = mutableMapOf<String, String>()
        return buildJsonObject {
            putJsonArray("methodResponses") {
                body["methodCalls"]!!.jsonArray.forEach { call ->
                    val name = call.jsonArray[0].jsonPrimitive.content
                    val args = call.jsonArray[1].jsonObject
                    val id = call.jsonArray[2].jsonPrimitive.content
                    val result = method(name, args, results, created)
                    results[id] = result
                    add(buildJsonArray { add(JsonPrimitive(name)); add(result); add(JsonPrimitive(id)) })
                }
            }
        }
    }

    private fun method(name: String, args: JsonObject, results: Map<String, JsonObject>, created: MutableMap<String, String>): JsonObject {
        val account = args["accountId"]!!.jsonPrimitive.content
        val list = mails[account] ?: mutableListOf()
        return when (name) {
            "Mailbox/get" -> buildJsonObject {
                putJsonArray("list") {
                    boxNames.forEachIndexed { i, (role, label) ->
                        add(buildJsonObject {
                            put("id", role); put("name", label); put("role", role); put("sortOrder", i)
                            put("totalEmails", list.count { role in it.boxes })
                            put("unreadEmails", list.count { role in it.boxes && !it.seen })
                        })
                    }
                    if (account == "a1") add(buildJsonObject { put("id", "kunden"); put("name", "Kunden"); put("sortOrder", 9); put("totalEmails", 0); put("unreadEmails", 0) })
                }
            }
            "Email/query" -> {
                val filter = args["filter"]!!.jsonObject
                val box = filter["inMailbox"]!!.jsonPrimitive.content
                val unreadOnly = filter["notKeyword"] != null
                val all = list.filter { box in it.boxes && !(unreadOnly && it.seen) }.sortedByDescending { it.receivedAt }
                val position = args["position"]?.jsonPrimitive?.content?.toInt() ?: 0
                val limit = args["limit"]?.jsonPrimitive?.content?.toInt() ?: 50
                buildJsonObject {
                    put("total", all.size); put("position", position)
                    putJsonArray("ids") { all.drop(position).take(limit).forEach { add(JsonPrimitive(it.id)) } }
                }
            }
            "Email/get" -> {
                val ids = (args["ids"] as? JsonArray)?.map { it.jsonPrimitive.content }
                    ?: results.getValue(args["#ids"]!!.jsonObject["resultOf"]!!.jsonPrimitive.content)["ids"]!!.jsonArray.map { it.jsonPrimitive.content }
                buildJsonObject { putJsonArray("list") { ids.mapNotNull { i -> list.firstOrNull { it.id == i } }.forEach { add(mailJson(it)) } } }
            }
            "Email/set" -> buildJsonObject {
                putJsonObject("updated") {
                    (args["update"] as? JsonObject)?.forEach { (id, patch) ->
                        val m = list.firstOrNull { it.id == id } ?: return@forEach
                        patch.jsonObject.forEach { (key, value) ->
                            when {
                                key == "keywords/\$seen" -> m.seen = value !is JsonNull
                                key == "mailboxIds" -> m.boxes = value.jsonObject.keys.toMutableSet()
                                key.startsWith("mailboxIds/") && value is JsonNull -> m.boxes.remove(key.substringAfter('/'))
                            }
                        }
                        put(id, JsonNull)
                    }
                }
                putJsonArray("destroyed") {
                    (args["destroy"] as? JsonArray)?.forEach { d -> if (list.removeIf { it.id == d.jsonPrimitive.content }) add(d) }
                }
                putJsonObject("created") {
                    (args["create"] as? JsonObject)?.forEach { (key, e) ->
                        val o = e.jsonObject
                        val newId = "m${nextId++}"
                        created[key] = newId
                        list += FakeMail(
                            newId, o["subject"]!!.jsonPrimitive.content, null, user,
                            o["to"]!!.jsonArray.map { it.jsonObject["email"]!!.jsonPrimitive.content }, "2026-12-30T12:00:00Z",
                            text = o["bodyValues"]!!.jsonObject["t"]!!.jsonObject["value"]!!.jsonPrimitive.content,
                            seen = true, boxes = o["mailboxIds"]!!.jsonObject.keys.toMutableSet(),
                        )
                        sent += o
                        putJsonObject(key) { put("id", newId) }
                    }
                }
            }
            "Identity/get" -> buildJsonObject { putJsonArray("list") { add(buildJsonObject { put("id", "i1"); put("name", "Alice Beispiel"); put("email", user); put("textSignature", signature) }) } }
            "Identity/set" -> buildJsonObject {
                putJsonObject("updated") {
                    (args["update"] as? JsonObject)?.forEach { (id, patch) ->
                        if (id != "i1") return@forEach
                        patch.jsonObject["textSignature"]?.let { signature = it.jsonPrimitive.content }
                        put(id, JsonNull)
                    }
                }
            }
            "EmailSubmission/set" -> buildJsonObject {
                putJsonObject("created") {
                    (args["create"] as? JsonObject)?.forEach { (key, s) ->
                        val mailId = created[s.jsonObject["emailId"]!!.jsonPrimitive.content.removePrefix("#")]
                        list.firstOrNull { it.id == mailId }?.boxes = mutableSetOf("sent")
                        putJsonObject(key) { put("id", "s-$mailId") }
                    }
                }
            }
            "Quota/get" -> buildJsonObject {
                putJsonArray("list") {
                    quota?.let { (used, limit) ->
                        add(buildJsonObject { put("resourceType", "octets"); put("scope", "account"); put("used", used); put("hardLimit", limit); putJsonArray("types") { add(JsonPrimitive("Email")) } })
                    }
                }
            }
            else -> buildJsonObject { put("type", "unknownMethod") }
        }
    }

    private fun mailJson(m: FakeMail) = buildJsonObject {
        put("id", m.id)
        put("subject", m.subject)
        putJsonArray("from") { add(buildJsonObject { m.fromName?.let { put("name", it) }; put("email", m.fromEmail) }) }
        putJsonArray("to") { m.to.forEach { add(buildJsonObject { put("email", it) }) } }
        putJsonArray("cc") { m.cc.forEach { add(buildJsonObject { put("email", it) }) } }
        put("receivedAt", m.receivedAt)
        put("preview", (m.text ?: "HTML-Nachricht").replace('\n', ' ').take(120))
        putJsonObject("keywords") { if (m.seen) put("\$seen", true) }
        put("hasAttachment", m.attachment != null)
        putJsonObject("mailboxIds") { m.boxes.forEach { put(it, true) } }
        putJsonArray("messageId") { add(JsonPrimitive("${m.id}@example.test")) }
        // Wie ein echter Server: mit beiden Teilen zeigt textBody auf den Text und htmlBody auf das HTML.
        putJsonArray("textBody") { add(buildJsonObject { put("partId", if (m.text != null) "t" else "h"); put("type", if (m.text != null) "text/plain" else "text/html") }) }
        putJsonArray("htmlBody") { add(buildJsonObject { put("partId", if (m.html != null) "h" else "t"); put("type", if (m.html != null) "text/html" else "text/plain") }) }
        putJsonObject("bodyValues") {
            m.text?.let { putJsonObject("t") { put("value", it) } }
            m.html?.let { putJsonObject("h") { put("value", it) } }
        }
        putJsonArray("attachments") {
            m.attachment?.let { (n, data) -> add(buildJsonObject { put("blobId", "blob-${m.id}"); put("name", n); put("type", "application/pdf"); put("size", data.size); put("disposition", "attachment") }) }
            m.inline?.let { (cid, data) -> add(buildJsonObject { put("blobId", "inline-${m.id}"); put("name", "bild.png"); put("type", "image/png"); put("size", data.size); put("disposition", "inline"); put("cid", cid) }) }
        }
    }

    companion object {
        /** Ein Postfach mit Beispieldaten (für Tests und Bildschirmfotos). */
        fun withSampleData(): FakeMailServer = FakeMailServer().apply {
            deliver(FakeMail("m1", "Angebot für die neue Küche", "Schreinerei Holzmann", "info@holzmann.example.test", listOf(user), "2026-12-30T09:12:00Z",
                text = "Guten Tag Frau Beispiel,\n\nanbei erhalten Sie unser Angebot für die besprochene Küche.\nDie Lieferzeit beträgt etwa sechs Wochen.\n\nMit freundlichen Grüßen\nKarl Holzmann",
                attachment = "Angebot-2026-118.pdf" to ByteArray(48_213) { 1 }))
            deliver(FakeMail("m2", "Termin am Donnerstag", "Bernd Muster", "bob@example.test", listOf(user, "carla@example.test"), "2026-12-30T08:40:00Z",
                text = "Hallo Alice,\n\npasst dir Donnerstag um 14 Uhr? Wir wollten den Ablauf für den Workshop \ndurchgehen und die offenen Punkte klären. Den Raum habe ich schon \nreserviert, die Unterlagen liegen bereit.\n\n- bis zu 20 Teilnehmer\n- 120 Minuten\n\nAlle Einzelheiten stehen auf unserer Seite [1].\nFragen gern an bob@example.test.\n\nGruß\nBernd\n\nAm 29.12.2026 08:49, schrieb Alice:\n\n> UNSER PLAN\n> \n> Wir laden zu einer besonderen Reise ein: einer Reise durch Atem, \n> Klang und Bewegung. Getragen von Musik und einer ruhigen Stimme \n> öffnen wir einen Raum für Wahrnehmung.\n> \n> Dauer: 90 Minuten\n> \n> Gruppengröße: 10 bis 25 Personen\n> \n> Raum: Ein ruhiger Ort genügt. Alles Weitere bringen wir mit.\n> \n> Herzliche Grüße\n> Alice\n\n\nLinks:\n------\n[1] https://workshop.example.test/ablauf\n"))
            deliver(FakeMail("m3", "Ihre Rechnung Dezember", "Stadtwerke", "service@stadtwerke.example.test", listOf(user), "2026-12-29T16:05:00Z",
                html = "<html><head><style>p{color:red}</style><script>alert(1)</script></head><body><h1>Rechnung</h1><p>Ihre Rechnung für <b>Dezember</b> liegt bereit.</p><p><a href=\"https://stadtwerke.example.test/rechnung\">Zur Rechnung</a></p><img src=\"https://zaehler.example.test/pixel.gif\"></body></html>", seen = true))
            deliver(FakeMail("m4", "Fotos vom Wochenende", "Carla Test", "carla@example.test", listOf(user), "2026-12-28T19:30:00Z", text = "Schau mal, die Bilder sind fertig.\n\nGruß\nCarla",
                html = "<div style=\"display:none\">Vorschautext</div><h2>Fotos vom Wochenende</h2><p>Schau mal, die <b>Bilder</b> sind <i>fertig</i>.</p><ul><li>Freitag: Anreise</li><li>Samstag: Wanderung</li></ul><table><tr><th>Album</th><th>Bilder</th></tr><tr><td>Berge</td><td>48</td></tr></table><p>Alles liegt im <a href=\"https://fotos.example.test/album\">Album</a>.</p><blockquote><p>Hast du die Fotos schon?</p></blockquote><p>Gruß<br>Carla</p><img src=\"https://zaehler.example.test/p.gif\">", seen = true))
            deliver(FakeMail("m5", "Willkommen bei OpenMail", "OpenMail", "hallo@example.test", listOf(user), "2026-11-02T10:00:00Z", text = "Ihr Postfach ist eingerichtet.", seen = true))
            deliver(FakeMail("m6", "", null, "unbekannt@example.test", listOf(user), "2025-06-14T07:00:00Z", text = "Ohne Betreff.", seen = true))
            deliver(FakeMail("m7", "Alte Notiz", "Alice Beispiel", user, listOf(user), "2026-10-01T07:00:00Z", text = "Im Papierkorb.", seen = true, boxes = mutableSetOf("trash")))
            deliver(FakeMail("t1", "Anfrage über das Kontaktformular", "Website", "formular@example.test", listOf(shared), "2026-12-30T07:55:00Z", text = "Neue Anfrage eines Kunden."), account = "a2")
            deliver(FakeMail("t2", "Lieferschein 4471", "Lager", "lager@example.test", listOf(shared), "2026-12-29T11:00:00Z", text = "Lieferschein anbei.", seen = true), account = "a2")
        }
    }
}
