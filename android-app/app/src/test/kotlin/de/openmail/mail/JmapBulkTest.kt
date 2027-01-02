package de.openmail.mail

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Sammelaktionen, konten-übergreifende Abfragen und Speicheranzeige des JmapClient (Mock-Server). */
class JmapBulkTest {
    private lateinit var server: MockWebServer
    private lateinit var dispatcher: PathDispatcher
    private val requests = mutableListOf<Pair<String, JsonObject>>()

    private val a1 = JmapAccount("acc1", "alice@example.test", isPersonal = true, isReadOnly = false)
    private val a2 = JmapAccount("acc2", "info@example.test", isPersonal = false, isReadOnly = false)
    private val a3 = JmapAccount("acc3", "team@example.test", isPersonal = false, isReadOnly = false)

    private fun client() = JmapClient(testClient(), server.baseUrl(), FixedTokens(), cleartextPolicy)

    private fun session(capabilities: String = """"urn:ietf:params:jmap:core":{}""") {
        val b = server.url("/")
        dispatcher.on("/.well-known/jmap") {
            json("""{"capabilities":{$capabilities},"apiUrl":"${b}jmap","downloadUrl":"${b}dl/{accountId}/{blobId}/{name}?accept={type}",
                "uploadUrl":"${b}up/{accountId}","username":"alice@example.test","primaryAccounts":{"urn:ietf:params:jmap:mail":"acc1"}}""")
        }
    }

    @Before fun setUp() {
        server = MockWebServer()
        dispatcher = PathDispatcher()
        server.dispatcher = dispatcher
        server.start()
        session()
    }

    @After fun tearDown() = server.shutdown()

    private fun methodCalls(r: RecordedRequest): List<Pair<String, JsonObject>> =
        Json.parseToJsonElement(r.body.readUtf8()).jsonObject["methodCalls"]!!.jsonArray.map {
            it.jsonArray[0].toString().trim('"') to it.jsonArray[1].jsonObject
        }

    /** Antwortet auf /jmap mit [respond] und zeichnet die Methodenaufrufe auf. */
    private fun api(respond: (List<Pair<String, JsonObject>>) -> String) {
        dispatcher.on("/jmap") { r ->
            val calls = methodCalls(r)
            requests += calls
            json("""{"methodResponses":[${respond(calls)}]}""")
        }
    }

    private fun mail(id: String, at: String, seen: Boolean = false, boxes: String = """"in":true""") =
        """{"id":"$id","subject":"S $id","from":[{"name":"Bob","email":"bob@example.test"}],"receivedAt":"$at","preview":"p",
            "keywords":{${if (seen) "\"\\${'$'}seen\":true" else ""}},"hasAttachment":false,"mailboxIds":{$boxes}}"""

    // --- unreadByAccount ---------------------------------------------------------------------------------------

    @Test fun `unreadByAccount fragt alle Konten in einer Anfrage und liest den Posteingang`() = runTest {
        var requestCount = 0
        dispatcher.on("/jmap") { r ->
            requestCount++
            val calls = methodCalls(r)
            requests += calls
            json("""{"methodResponses":[
                ["Mailbox/get",{"list":[{"id":"x","role":"sent","unreadEmails":9},{"id":"in1","role":"inbox","unreadEmails":3}]},"c0"],
                ["Mailbox/get",{"list":[{"id":"in2","role":"inbox","unreadEmails":0}]},"c1"]]}""")
        }
        val r = client().unreadByAccount(listOf(a1, a2))
        assertEquals(mapOf("acc1" to 3, "acc2" to 0), r)
        assertEquals(1, requestCount)
        assertEquals(listOf("acc1", "acc2"), requests.map { it.second["accountId"].toString().trim('"') })
        assertEquals("Mailbox/get", requests[0].first)
        val props = requests[0].second["properties"].toString()
        assertTrue(props, props.contains("role") && props.contains("unreadEmails"))
    }

    @Test fun `Konto mit Fehler fehlt im Ergebnis`() = runTest {
        api { """["Mailbox/get",{"list":[{"id":"in1","role":"inbox","unreadEmails":2}]},"c0"],["error",{"type":"forbidden"},"c1"]""" }
        assertEquals(mapOf("acc1" to 2), client().unreadByAccount(listOf(a1, a2)))
    }

    @Test fun `Konto ohne Posteingang fehlt im Ergebnis`() = runTest {
        api { """["Mailbox/get",{"list":[{"id":"x","role":"sent","unreadEmails":1}]},"c0"]""" }
        assertTrue(client().unreadByAccount(listOf(a1)).isEmpty())
    }

    @Test fun `maxCallsInRequest teilt die Anfragen in Blöcke`() = runTest {
        val b = server.url("/")
        dispatcher.on("/.well-known/jmap") {
            json("""{"capabilities":{"urn:ietf:params:jmap:core":{"maxCallsInRequest":2}},"apiUrl":"${b}jmap","downloadUrl":"${b}d","uploadUrl":"${b}u",
                "username":"u","primaryAccounts":{"urn:ietf:params:jmap:mail":"acc1"}}""")
        }
        val sizes = mutableListOf<Int>()
        dispatcher.on("/jmap") { r ->
            val calls = methodCalls(r)
            sizes += calls.size
            val parts = calls.mapIndexed { i, c -> """["Mailbox/get",{"list":[{"id":"in-${c.second["accountId"].toString().trim('"')}","role":"inbox","unreadEmails":${i + 1}}]},"c$i"]""" }
            json("""{"methodResponses":[${parts.joinToString(",")}]}""")
        }
        val r = client().unreadByAccount(listOf(a1, a2, a3))
        assertEquals(listOf(2, 1), sizes)
        assertEquals(setOf("acc1", "acc2", "acc3"), r.keys)
        assertEquals(1, r["acc3"])
    }

    // --- unreadMails -------------------------------------------------------------------------------------------

    private fun unreadApi(secondFails: Boolean = false) {
        dispatcher.on("/jmap") { r ->
            val calls = methodCalls(r)
            requests += calls
            if (calls[0].first == "Mailbox/get") {
                json("""{"methodResponses":[
                    ["Mailbox/get",{"list":[{"id":"in1","role":"inbox","unreadEmails":2}]},"c0"],
                    ["Mailbox/get",{"list":[{"id":"in2","role":"inbox","unreadEmails":1}]},"c1"]]}""")
            } else {
                val acc2 = if (secondFails) """["error",{"type":"serverFail"},"c2"],["error",{"type":"invalidResultReference"},"c3"]"""
                else """["Email/query",{"ids":["m3"]},"c2"],["Email/get",{"list":[${mail("m3", "2026-12-14T12:00:00Z", boxes = "\"in2\":true")}]},"c3"]"""
                json("""{"methodResponses":[
                    ["Email/query",{"ids":["m1","m2"]},"c0"],
                    ["Email/get",{"list":[${mail("m1", "2026-12-14T10:00:00Z", boxes = "\"in1\":true")},${mail("m2", "2026-12-14T11:00:00.500Z", boxes = "\"in1\":true")}]},"c1"],
                    $acc2]}""")
            }
        }
    }

    @Test fun `unreadMails holt erst die Posteingänge und dann je Konto Abfrage mit Rückverweis`() = runTest {
        unreadApi()
        val mails = client().unreadMails(listOf(a1, a2), perAccount = 7)
        assertEquals(listOf("Mailbox/get", "Mailbox/get", "Email/query", "Email/get", "Email/query", "Email/get"), requests.map { it.first })
        val q = requests[2].second
        assertEquals("acc1", q["accountId"].toString().trim('"'))
        val filter = q["filter"]!!.jsonObject
        assertEquals("in1", filter["inMailbox"].toString().trim('"'))
        assertEquals("${'$'}seen", filter["notKeyword"].toString().trim('"'))
        assertEquals("7", q["limit"].toString())
        assertTrue(q["sort"].toString().contains("\"isAscending\":false"))
        // Rückverweis des Kontos 2 zeigt auf dessen eigene Abfrage (c2), nicht auf die des ersten.
        assertTrue(requests[5].second["#ids"].toString().contains("\"resultOf\":\"c2\""))
        assertEquals("acc2", requests[4].second["accountId"].toString().trim('"'))
        // Gesamt nach Empfangszeit absteigend (auch mit Sekundenbruchteilen).
        assertEquals(listOf("m3", "m2", "m1"), mails.map { it.mail.id })
        assertEquals(listOf("acc2", "acc1", "acc1"), mails.map { it.accountId })
        assertEquals("info@example.test", mails[0].accountName)
        assertFalse(mails.any { it.mail.seen })
    }

    @Test fun `scanUnread trennt leeres Konto von fehlerhaftem Konto`() = runTest {
        unreadApi(secondFails = true)
        val scan = client().scanUnread(listOf(a1, a2))
        assertEquals(listOf("m2", "m1"), scan.mails.map { it.mail.id })
        assertEquals(setOf("acc1"), scan.checked)
    }

    @Test fun `unreadMails ohne Konten sendet nichts`() = runTest {
        api { error("darf nicht aufgerufen werden") }
        assertTrue(client().unreadMails(emptyList()).isEmpty())
        assertTrue(requests.isEmpty())
    }

    // --- Sammelaktionen ----------------------------------------------------------------------------------------

    @Test fun `Sammel-Markieren sendet ein Email-set für alle Mails`() = runTest {
        api { """["Email/set",{"updated":{"e1":null,"e2":null,"e3":null}},"c0"]""" }
        client().setSeen(listOf("e1", "e2", "e3", "e2"), true)
        assertEquals(1, requests.size)
        val upd = requests[0].second["update"]!!.jsonObject
        assertEquals(setOf("e1", "e2", "e3"), upd.keys)
        assertTrue(upd.values.all { it.toString() == "{\"keywords/${'$'}seen\":true}" })
    }

    @Test fun `Sammel-Markieren als ungelesen setzt null`() = runTest {
        api { """["Email/set",{"updated":{"e1":null}},"c0"]""" }
        client().setSeen(listOf("e1"), false)
        assertEquals("{\"keywords/${'$'}seen\":null}", requests[0].second["update"]!!.jsonObject["e1"].toString())
    }

    @Test fun `Sammel-Markieren mit leerer Liste sendet nichts`() = runTest {
        api { error("darf nicht aufgerufen werden") }
        client().setSeen(emptyList(), true)
        assertTrue(requests.isEmpty())
    }

    @Test fun `Sammel-Markieren meldet Teilfehler mit Anzahl und Typ`() = runTest {
        api { """["Email/set",{"updated":{"e1":null},"notUpdated":{"e2":{"type":"notFound"},"e3":{"type":"forbidden"}}},"c0"]""" }
        val e = runCatching { client().setSeen(listOf("e1", "e2", "e3"), true) }.exceptionOrNull()
        assertTrue(e is ServerException)
        assertTrue(e!!.message, e.message!!.contains("2 von 3") && e.message!!.contains("notFound") && e.message!!.contains("forbidden"))
    }

    @Test fun `Sammelaktion teilt nach maxObjectsInSet`() = runTest {
        val b = server.url("/")
        dispatcher.on("/.well-known/jmap") {
            json("""{"capabilities":{"urn:ietf:params:jmap:core":{"maxObjectsInSet":2}},"apiUrl":"${b}jmap","downloadUrl":"${b}d","uploadUrl":"${b}u",
                "username":"u","primaryAccounts":{"urn:ietf:params:jmap:mail":"acc1"}}""")
        }
        dispatcher.on("/jmap") { r ->
            val calls = methodCalls(r)
            val upd = calls[0].second["update"]!!.jsonObject.keys
            requests += calls
            json("""{"methodResponses":[["Email/set",{"updated":{${upd.joinToString(",") { "\"$it\":null" }}}},"c0"]]}""")
        }
        client().setSeen(listOf("e1", "e2", "e3"), true)
        assertEquals(2, requests.size)
    }

    private fun summary(id: String, vararg boxes: String) =
        EmailSummary(id, "S", emptyList(), "2026-12-14T10:00:00Z", "", true, false, boxes.toSet())

    @Test fun `trashOrDestroy verschiebt und löscht in einem Email-set`() = runTest {
        api { """["Email/set",{"updated":{"a":null},"destroyed":["b"]},"c0"]""" }
        client().trashOrDestroy(listOf(summary("a", "in"), summary("b", "trash")), "trash")
        assertEquals(1, requests.size)
        val args = requests[0].second
        assertEquals("{\"a\":{\"mailboxIds\":{\"trash\":true}}}", args["update"].toString())
        assertEquals("[\"b\"]", args["destroy"].toString())
    }

    @Test fun `trashOrDestroy ohne Papierkorb löscht alles endgültig`() = runTest {
        api { """["Email/set",{"destroyed":["a","b"]},"c0"]""" }
        client().trashOrDestroy(listOf(summary("a", "in"), summary("b", "x")), null)
        val args = requests[0].second
        assertFalse(args.containsKey("update"))
        assertEquals("[\"a\",\"b\"]", args["destroy"].toString())
    }

    @Test fun `trashOrDestroy meldet Teilfehler mit Anzahl und Typ`() = runTest {
        api { """["Email/set",{"updated":{"a":null},"notUpdated":{"c":{"type":"notFound"}},"notDestroyed":{"b":{"type":"forbidden"}}},"c0"]""" }
        val e = runCatching {
            client().trashOrDestroy(listOf(summary("a", "in"), summary("b", "trash"), summary("c", "in")), "trash")
        }.exceptionOrNull()
        assertTrue(e is ServerException)
        assertTrue(e!!.message, e.message!!.contains("2 von 3") && e.message!!.contains("notFound") && e.message!!.contains("forbidden"))
    }

    @Test fun `Ordner leeren löscht endgültig, lässt Mails in anderen Ordnern stehen und hört bei leerem Ordner auf`() = runTest {
        var round = 0
        api { calls ->
            when (calls[0].first) {
                "Email/query" -> {
                    round++
                    val list = if (round == 1) """{"id":"a","mailboxIds":{"trash":true}},{"id":"b","mailboxIds":{"trash":true,"label":true}}""" else ""
                    """["Email/query",{"ids":[]},"c0"],["Email/get",{"list":[$list]},"c1"]"""
                }
                else -> """["Email/set",{"updated":{"b":null},"destroyed":["a"]},"c0"]"""
            }
        }
        assertEquals(2, client().emptyMailbox("trash"))
        val set = requests.single { it.first == "Email/set" }.second
        assertEquals("[\"a\"]", set["destroy"].toString())
        assertEquals("{\"b\":{\"mailboxIds/trash\":null}}", set["update"].toString())
        assertEquals(2, requests.count { it.first == "Email/query" })
        assertEquals("{\"inMailbox\":\"trash\"}", requests.first { it.first == "Email/query" }.second["filter"].toString())
    }

    @Test fun `Ordner leeren meldet abgelehnte Mails und läuft nicht endlos`() = runTest {
        api { calls ->
            if (calls[0].first == "Email/query") """["Email/query",{"ids":[]},"c0"],["Email/get",{"list":[{"id":"a","mailboxIds":{"trash":true}}]},"c1"]"""
            else """["Email/set",{"notDestroyed":{"a":{"type":"forbidden"}}},"c0"]"""
        }
        val e = runCatching { client().emptyMailbox("trash") }.exceptionOrNull()
        assertTrue(e is ServerException)
        assertTrue(e!!.message, e.message!!.contains("forbidden"))
        assertEquals(1, requests.count { it.first == "Email/set" })
    }

    @Test fun `restore setzt die ursprünglichen Postfächer zurück`() = runTest {
        api { """["Email/set",{"updated":{"a":null,"b":null}},"c0"]""" }
        client().restore(listOf(summary("a", "in"), summary("b", "in", "label")))
        assertEquals(1, requests.size)
        val upd = requests[0].second["update"]!!.jsonObject
        assertEquals("{\"mailboxIds\":{\"in\":true}}", upd["a"].toString())
        assertEquals("{\"mailboxIds\":{\"in\":true,\"label\":true}}", upd["b"].toString())
    }

    @Test fun `restore einer gelöschten Mail wirft ServerException`() = runTest {
        api { """["Email/set",{"notUpdated":{"a":{"type":"notFound"}}},"c0"]""" }
        val e = runCatching { client().restore(listOf(summary("a", "in"))) }.exceptionOrNull()
        assertTrue(e is ServerException && e.message!!.contains("1 von 1") && e.message!!.contains("notFound"))
    }

    // --- Speicheranzeige ---------------------------------------------------------------------------------------

    private val quotaCap = """"urn:ietf:params:jmap:core":{},"urn:ietf:params:jmap:quota":{}"""

    @Test fun `quota ohne Capability ist null und sendet nichts`() = runTest {
        api { error("darf nicht aufgerufen werden") }
        assertNull(client().quota())
        assertTrue(requests.isEmpty())
    }

    @Test fun `quota nimmt den Eintrag octets für das Konto`() = runTest {
        session(quotaCap)
        api { """["Quota/get",{"list":[
            {"id":"q1","resourceType":"count","used":5,"hardLimit":100,"scope":"account"},
            {"id":"q2","resourceType":"octets","used":1000,"hardLimit":5000,"softLimit":4000,"scope":"global"},
            {"id":"q3","resourceType":"octets","used":1234,"hardLimit":5000,"softLimit":4000,"scope":"account"}]},"c0"]""" }
        val q = client().quota()
        assertEquals(QuotaInfo(1234, 5000), q)
        assertEquals("Quota/get", requests[0].first)
        assertEquals("acc1", requests[0].second["accountId"].toString().trim('"'))
    }

    @Test fun `quota nimmt softLimit wenn kein hardLimit da ist und null bei unbegrenzt`() = runTest {
        session(quotaCap)
        api { """["Quota/get",{"list":[{"id":"q","resourceType":"octets","used":10,"softLimit":99,"scope":"account"}]},"c0"]""" }
        assertEquals(QuotaInfo(10, 99), client().quota())
        api { """["Quota/get",{"list":[{"id":"q","resourceType":"octets","used":10,"scope":"account"}]},"c0"]""" }
        assertEquals(QuotaInfo(10, null), client().quota())
    }

    @Test fun `quota ohne passenden Typ oder bei Methodenfehler ist null`() = runTest {
        session(quotaCap)
        api { """["Quota/get",{"list":[{"id":"q","resourceType":"count","used":1,"scope":"account"}]},"c0"]""" }
        assertNull(client().quota())
        api { """["error",{"type":"unknownMethod"},"c0"]""" }
        assertNull(client().quota())
    }
}
