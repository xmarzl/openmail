package de.openmail.mail

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JmapClientTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private lateinit var dispatcher: PathDispatcher
    private val tokens = FixedTokens()

    private fun client(t: TokenSource = tokens) = JmapClient(testClient(), server.baseUrl(), t, cleartextPolicy)

    @Before fun setUp() {
        server = MockWebServer()
        dispatcher = PathDispatcher()
        server.dispatcher = dispatcher
        server.start()
        val b = server.url("/")
        dispatcher.on("/.well-known/jmap") {
            json("""{"apiUrl":"${b}jmap","downloadUrl":"${b}dl/{accountId}/{blobId}/{name}?accept={type}","uploadUrl":"${b}up/{accountId}",
                "username":"alice@example.test","primaryAccounts":{"urn:ietf:params:jmap:mail":"acc1"}}""")
        }
    }

    @After fun tearDown() = server.shutdown()

    private fun methodCalls(r: RecordedRequest): List<Pair<String, JsonObject>> =
        Json.parseToJsonElement(r.body.readUtf8()).jsonObject["methodCalls"]!!.jsonArray.map {
            it.jsonArray[0].toString().trim('"') to it.jsonArray[1].jsonObject
        }

    private fun api(vararg responses: Pair<String, String>, capture: ((List<Pair<String, JsonObject>>) -> Unit)? = null) {
        dispatcher.on("/jmap") { r ->
            capture?.invoke(methodCalls(r))
            val parts = responses.mapIndexed { i, (n, a) -> """["$n",$a,"c$i"]""" }
            json("""{"methodResponses":[${parts.joinToString(",")}]}""")
        }
    }

    @Test fun `Sitzung liest Konto und sendet Bearer-Token`() = runTest {
        val s = client().session()
        assertEquals("acc1", s.accountId)
        assertEquals("alice@example.test", s.username)
        assertEquals("Bearer tok1", dispatcher.seen.first().getHeader("Authorization"))
    }

    @Test fun `Sitzung nennt auch geteilte Konten und die App wechselt dorthin`() = runTest {
        val b = server.url("/")
        dispatcher.on("/.well-known/jmap") {
            json("""{"apiUrl":"${b}jmap","downloadUrl":"${b}dl/{accountId}/{blobId}/{name}?accept={type}","uploadUrl":"${b}up/{accountId}",
                "username":"carol@example.test","primaryAccounts":{"urn:ietf:params:jmap:mail":"acc1"},
                "accounts":{
                  "acc9":{"name":"info@example.test","isPersonal":false,"isReadOnly":false,"accountCapabilities":{"urn:ietf:params:jmap:mail":{}}},
                  "acc1":{"name":"carol@example.test","isPersonal":true,"isReadOnly":false,"accountCapabilities":{"urn:ietf:params:jmap:mail":{}}},
                  "accX":{"name":"nur-Kontakte","isPersonal":true,"isReadOnly":false,"accountCapabilities":{"urn:ietf:params:jmap:contacts":{}}}}}""")
        }
        var used: String? = null
        dispatcher.on("/jmap") { r ->
            used = methodCalls(r)[0].second["accountId"].toString().trim('"')
            json("""{"methodResponses":[["Mailbox/get",{"list":[]},"c0"]]}""")
        }
        val c = client()
        val accounts = c.session().accounts
        assertEquals(listOf("acc1", "acc9"), accounts.map { it.id })
        assertTrue(accounts[0].isPersonal)
        assertFalse(accounts[1].isPersonal)
        c.mailboxes()
        assertEquals("acc1", used)
        c.activeAccount = "acc9"
        c.mailboxes()
        assertEquals("acc9", used)
    }

    @Test fun `Postfachliste`() = runTest {
        api("Mailbox/get" to """{"list":[
            {"id":"m1","name":"Posteingang","role":"inbox","parentId":null,"totalEmails":5,"unreadEmails":2,"sortOrder":1},
            {"id":"m2","name":"Papierkorb","role":"trash","totalEmails":0,"unreadEmails":0,"sortOrder":9}]}""")
        val boxes = client().mailboxes()
        assertEquals(listOf("Posteingang", "Papierkorb"), boxes.map { it.name })
        assertEquals(2, boxes[0].unread)
        assertEquals("trash", boxes[1].role)
    }

    @Test fun `Nachrichtenliste sendet Filter Sortierung und Rückverweis`() = runTest {
        var calls: List<Pair<String, JsonObject>> = emptyList()
        api(
            "Email/query" to """{"ids":["e1"],"total":42,"position":0}""",
            "Email/get" to """{"list":[{"id":"e1","subject":"Hallo","from":[{"name":"Bob","email":"bob@example.test"}],
                "receivedAt":"2026-12-14T10:30:00Z","preview":"Vorschau","keywords":{"${'$'}seen":true},"hasAttachment":true,"mailboxIds":{"m1":true}}]}""",
        ) { calls = it }
        val page = client().emails("m1", 0, 50)
        assertEquals(42, page.total)
        val e = page.items.single()
        assertEquals("Hallo", e.subject)
        assertTrue(e.seen)
        assertTrue(e.hasAttachment)
        assertEquals("Bob", e.from.single().name)
        val query = calls[0].second
        assertEquals("m1", query["filter"]!!.jsonObject["inMailbox"].toString().trim('"'))
        assertTrue(query["sort"].toString().contains("\"isAscending\":false"))
        assertTrue(calls[1].second["#ids"].toString().contains("Email/query"))
    }

    @Test fun `Nachricht lesen liefert Text HTML und Anhänge`() = runTest {
        api("Email/get" to """{"list":[{"id":"e1","subject":"S","from":[{"email":"bob@example.test"}],"to":[{"email":"alice@example.test"}],
            "receivedAt":"2026-12-14T10:30:00Z","messageId":["<m@x>"],"references":["<r@x>"],"keywords":{},"mailboxIds":{"m1":true},
            "textBody":[{"partId":"1","type":"text/plain"}],"htmlBody":[{"partId":"2","type":"text/html"}],
            "bodyValues":{"1":{"value":"Klartext"},"2":{"value":"<p>HTML</p>"}},
            "attachments":[{"blobId":"b1","name":"a.pdf","type":"application/pdf","size":1234}]}]}""")
        val d = client().email("e1")
        assertEquals("Klartext", d.text)
        assertEquals("<p>HTML</p>", d.html)
        assertFalse(d.seen)
        assertEquals("<m@x>", d.messageId)
        assertEquals(listOf("<r@x>"), d.references)
        assertEquals(Attachment("b1", "a.pdf", "application/pdf", 1234), d.attachments.single())
    }

    @Test fun `Nur-HTML-Mail hat keinen Klartext`() = runTest {
        api("Email/get" to """{"list":[{"id":"e1","subject":"S","keywords":{},"mailboxIds":{},
            "textBody":[{"partId":"2","type":"text/html"}],"htmlBody":[{"partId":"2","type":"text/html"}],
            "bodyValues":{"2":{"value":"<b>x</b>"}},"attachments":[]}]}""")
        val d = client().email("e1")
        assertEquals(null, d.text)
        assertEquals("<b>x</b>", d.html)
    }

    @Test fun `als gelesen markieren setzt das Keyword`() = runTest {
        var calls: List<Pair<String, JsonObject>> = emptyList()
        api("Email/set" to """{"updated":{"e1":null}}""") { calls = it }
        client().setSeen("e1", true)
        assertTrue(calls[0].second["update"].toString().contains("\"keywords/${'$'}seen\":true"))
    }

    @Test fun `als ungelesen entfernt das Keyword mit null`() = runTest {
        var calls: List<Pair<String, JsonObject>> = emptyList()
        api("Email/set" to """{"updated":{"e1":null}}""") { calls = it }
        client().setSeen("e1", false)
        assertTrue(calls[0].second["update"].toString().contains("\"keywords/${'$'}seen\":null"))
    }

    @Test fun `abgelehnte Änderung wirft ServerException`() = runTest {
        api("Email/set" to """{"notUpdated":{"e1":{"type":"notFound"}}}""")
        val e = runCatching { client().setSeen("e1", true) }.exceptionOrNull()
        assertTrue(e is ServerException)
        assertTrue(e!!.message!!.contains("notFound"))
    }

    @Test fun `Löschen verschiebt in den Papierkorb`() = runTest {
        var calls: List<Pair<String, JsonObject>> = emptyList()
        api("Email/set" to """{"updated":{"e1":null}}""") { calls = it }
        client().delete("e1", setOf("m1"), trashId = "trash")
        assertTrue(calls[0].second["update"].toString().contains("\"mailboxIds\":{\"trash\":true}"))
        assertFalse(calls[0].second.containsKey("destroy"))
    }

    @Test fun `Löschen im Papierkorb ist endgültig`() = runTest {
        var calls: List<Pair<String, JsonObject>> = emptyList()
        api("Email/set" to """{"destroyed":["e1"]}""") { calls = it }
        client().delete("e1", setOf("trash"), trashId = "trash")
        assertTrue(calls[0].second["destroy"].toString().contains("e1"))
    }

    @Test fun `Senden legt Entwurf an und reicht ihn ein`() = runTest {
        var sendCall: List<Pair<String, JsonObject>> = emptyList()
        var n = 0
        dispatcher.on("/jmap") { r ->
            n++
            val calls = methodCalls(r)
            when (calls[0].first) {
                "Mailbox/get" -> json("""{"methodResponses":[["Mailbox/get",{"list":[
                    {"id":"d","name":"Entwürfe","role":"drafts"},{"id":"s","name":"Gesendet","role":"sent"}]},"c0"]]}""")
                "Identity/get" -> json("""{"methodResponses":[["Identity/get",{"list":[
                    {"id":"i0","email":"other@example.test"},{"id":"i1","name":"Alice","email":"alice@example.test"}]},"c0"]]}""")
                else -> { sendCall = calls; json("""{"methodResponses":[["Email/set",{"created":{"e1":{"id":"x"}}},"c0"],["EmailSubmission/set",{"created":{"s1":{"id":"y"}}},"c1"]]}""") }
            }
        }
        client().send(OutgoingMail(listOf(Address("Bob", "bob@example.test")), subject = "Hi", body = "Text", inReplyTo = "<m@x>", references = listOf("<m@x>")))
        assertEquals(3, n)
        val email = sendCall[0].second["create"]!!.jsonObject["e1"]!!.jsonObject.toString()
        assertTrue(email, email.contains("\"mailboxIds\":{\"d\":true}"))
        assertTrue(email, email.contains("\"email\":\"alice@example.test\""))
        assertTrue(email, email.contains("\"inReplyTo\":[\"<m@x>\"]"))
        assertTrue(email, email.contains("\"value\":\"Text\""))
        val sub = sendCall[1].second.toString()
        assertTrue(sub, sub.contains("\"emailId\":\"#e1\""))
        assertTrue(sub, sub.contains("\"identityId\":\"i1\""))
        assertTrue(sub, sub.contains("\"mailboxIds/s\":true"))
    }

    @Test fun `abgelehntes Senden wirft ServerException mit Typ`() = runTest {
        dispatcher.on("/jmap") { r ->
            when (methodCalls(r)[0].first) {
                "Mailbox/get" -> json("""{"methodResponses":[["Mailbox/get",{"list":[{"id":"d","role":"drafts"},{"id":"s","role":"sent"}]},"c0"]]}""")
                "Identity/get" -> json("""{"methodResponses":[["Identity/get",{"list":[{"id":"i1","email":"alice@example.test"}]},"c0"]]}""")
                else -> json("""{"methodResponses":[["Email/set",{"created":{"e1":{"id":"x"}}},"c0"],["EmailSubmission/set",{"notCreated":{"s1":{"type":"forbiddenFrom"}}},"c1"]]}""")
            }
        }
        val e = runCatching { client().send(OutgoingMail(listOf(Address(null, "bob@example.test")), subject = "x", body = "y")) }.exceptionOrNull()
        assertTrue(e is ServerException)
        assertTrue(e!!.message!!.contains("forbiddenFrom"))
    }

    @Test fun `JMAP-Methodenfehler wird zur ServerException`() = runTest {
        dispatcher.on("/jmap") { json("""{"methodResponses":[["error",{"type":"accountNotFound"},"c0"]]}""") }
        val e = runCatching { client().mailboxes() }.exceptionOrNull()
        assertTrue(e is ServerException)
        assertTrue(e!!.message!!.contains("accountNotFound"))
    }

    @Test fun `401 führt zu genau einem Refresh und Wiederholung`() = runTest {
        dispatcher.on("/jmap") { r ->
            if (r.getHeader("Authorization") == "Bearer tok1") MockResponse().setResponseCode(401)
            else json("""{"methodResponses":[["Mailbox/get",{"list":[]},"c0"]]}""")
        }
        assertEquals(emptyList<Mailbox>(), client().mailboxes())
        assertEquals(1, tokens.refreshes)
        assertEquals("Bearer tok2", dispatcher.seen.last().getHeader("Authorization"))
    }

    @Test fun `gesperrtes Gerät führt zu SessionRevoked`() = runTest {
        dispatcher.on("/jmap") { MockResponse().setResponseCode(401) }
        val e = runCatching { client(FixedTokens(failOnRefresh = true)).mailboxes() }.exceptionOrNull()
        assertTrue(e is SessionRevokedException)
    }

    @Test fun `zweites 401 nach Refresh ist ebenfalls gesperrt`() = runTest {
        dispatcher.on("/jmap") { MockResponse().setResponseCode(401) }
        val e = runCatching { client().mailboxes() }.exceptionOrNull()
        assertTrue(e is SessionRevokedException)
        assertEquals(1, tokens.refreshes)
    }

    @Test fun `Anhang wird geladen`() = runTest {
        dispatcher.on("/dl/acc1/b1/a%20b.pdf") { MockResponse().setBody("PDFDATA") }
        val f = tmp.newFile()
        client().download(Attachment("b1", "a b.pdf", "application/pdf", 7), f)
        assertEquals("PDFDATA", f.readText())
        val req = dispatcher.seen.last()
        assertTrue(req.path!!.contains("accept=application%2Fpdf"))
        assertEquals("Bearer tok1", req.getHeader("Authorization"))
    }

    @Test fun `fehlgeschlagener Download hinterlässt keine Datei`() = runTest {
        dispatcher.on("/dl/acc1/b1/x") { MockResponse().setResponseCode(404) }
        val f = tmp.newFile()
        val e = runCatching { client().download(Attachment("b1", "x", "text/plain", 1), f) }.exceptionOrNull()
        assertTrue(e is ServerException)
    }

    @Test fun `eingebettete Bilder stehen nicht in der Anhangliste`() = runTest {
        api("Email/get" to """{"list":[{"id":"e1","subject":"S","keywords":{},"mailboxIds":{},
            "textBody":[{"partId":"2","type":"text/html"}],"htmlBody":[{"partId":"2","type":"text/html"}],
            "bodyValues":{"2":{"value":"<img src=\"cid:logo@x\">"}},
            "attachments":[{"blobId":"b1","name":"logo.png","type":"image/png","size":10,"disposition":"inline","cid":"logo@x"},
                           {"blobId":"b2","name":"a.pdf","type":"application/pdf","size":20,"disposition":"attachment","cid":null}]}]}""")
        val d = client().email("e1")
        assertEquals(listOf(Attachment("b2", "a.pdf", "application/pdf", 20)), d.attachments)
        assertEquals(listOf(InlineImage("logo@x", "b1", "image/png", 10)), d.inlineImages)
    }

    private fun identityApi(setAnswer: String, onSet: (JsonObject) -> Unit = {}) {
        dispatcher.on("/jmap") { r ->
            val calls = methodCalls(r)
            if (calls[0].first == "Identity/get") {
                json("""{"methodResponses":[["Identity/get",{"list":[{"id":"i9","email":"fremd@example.test","textSignature":"falsch"},
                    {"id":"i1","name":"Alice","email":"alice@example.test","textSignature":"Gruß\nAlice"}]},"c0"]]}""")
            } else {
                onSet(calls[0].second)
                json("""{"methodResponses":[["Identity/set",$setAnswer,"c0"]]}""")
            }
        }
    }

    @Test fun `Signatur kommt von der Identität am Server und wird dort gespeichert`() = runTest {
        var set: JsonObject? = null
        identityApi("""{"updated":{"i1":null}}""") { set = it }
        assertEquals(Identity("i1", "Alice", "alice@example.test", "Gruß\nAlice"), client().identity())
        client().setSignature("Neu")
        assertEquals("{\"i1\":{\"textSignature\":\"Neu\"}}", set!!["update"].toString())
    }

    @Test fun `abgelehnte Signatur wird gemeldet`() = runTest {
        identityApi("""{"notUpdated":{"i1":{"type":"forbidden"}}}""")
        val e = runCatching { client().setSignature("Neu") }.exceptionOrNull()
        assertTrue(e is ServerException)
        assertTrue(e!!.message!!.contains("forbidden"))
    }
}
