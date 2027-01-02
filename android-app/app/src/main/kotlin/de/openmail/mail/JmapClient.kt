package de.openmail.mail

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import java.io.File
import java.net.URLEncoder
import java.time.Instant

/** JMAP (RFC 8620, RFC 8621) gegen Stalwart. Alle Aufrufe mit Bearer-Token, bei 401 genau ein Refresh-Versuch. */
class JmapClient(
    private val http: OkHttpClient,
    private val base: HttpUrl,
    private val tokens: TokenSource,
    private val policy: ServerPolicy,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private var cached: JmapSession? = null

    /** Gewähltes Konto (eigenes oder geteiltes Postfach). Null heißt: das primäre Mail-Konto der Sitzung. */
    @Volatile var activeAccount: String? = null

    private fun JmapSession.acct() = activeAccount ?: accountId

    // --- Sitzung ---------------------------------------------------------------------------------------------

    suspend fun session(): JmapSession {
        cached?.let { return it }
        val url = base.newBuilder().encodedPath("/.well-known/jmap").build()
        val j = authed({ Request.Builder().url(url).get() }) { r ->
            if (r.code != 200) throw ServerException("JMAP-Sitzung nicht lesbar (HTTP ${r.code})")
            parseObject(r)
        }
        val core = (j["capabilities"] as? JsonObject)?.get(CORE) as? JsonObject
        val accountId = j["primaryAccounts"]?.jsonObject?.str(MAIL) ?: throw ServerException("Kein Mail-Konto in der JMAP-Sitzung")
        val s = JmapSession(
            apiUrl = policy.adopt(j.str("apiUrl") ?: throw ServerException("apiUrl fehlt"), base),
            downloadUrl = j.str("downloadUrl") ?: throw ServerException("downloadUrl fehlt"),
            uploadUrl = j.str("uploadUrl") ?: throw ServerException("uploadUrl fehlt"),
            accountId = accountId,
            username = j.str("username").orEmpty(),
            accounts = accountsOf(j["accounts"] as? JsonObject, accountId),
            capabilities = (j["capabilities"] as? JsonObject)?.keys.orEmpty(),
            maxCallsInRequest = core?.int("maxCallsInRequest")?.takeIf { it > 0 },
            maxObjectsInSet = core?.int("maxObjectsInSet")?.takeIf { it > 0 },
        )
        cached = s
        return s
    }

    // --- Lesen -----------------------------------------------------------------------------------------------

    suspend fun mailboxes(): List<Mailbox> {
        val s = session()
        val r = call(listOf(CORE, MAIL), listOf(
            "Mailbox/get" to buildJsonObject {
                put("accountId", s.acct())
                putJsonArray("properties") { listOf("id", "name", "role", "parentId", "totalEmails", "unreadEmails", "sortOrder").forEach { add(JsonPrimitive(it)) } }
            },
        ))
        return r[0].args.arr("list").map {
            val o = it.jsonObject
            Mailbox(
                id = o.str("id").orEmpty(),
                name = o.str("name").orEmpty(),
                role = o.str("role"),
                parentId = o.str("parentId"),
                total = o.int("totalEmails") ?: 0,
                unread = o.int("unreadEmails") ?: 0,
                sortOrder = o.int("sortOrder") ?: 0,
            )
        }
    }

    suspend fun emails(mailboxId: String, position: Int = 0, limit: Int = 50): EmailPage {
        val s = session()
        val r = call(listOf(CORE, MAIL), listOf(
            "Email/query" to buildJsonObject {
                put("accountId", s.acct())
                putJsonObject("filter") { put("inMailbox", mailboxId) }
                putJsonArray("sort") { add(buildJsonObject { put("property", "receivedAt"); put("isAscending", false) }) }
                put("position", position)
                put("limit", limit)
                put("calculateTotal", true)
            },
            "Email/get" to buildJsonObject {
                put("accountId", s.acct())
                putJsonObject("#ids") { put("resultOf", "c0"); put("name", "Email/query"); put("path", "/ids") }
                putJsonArray("properties") { SUMMARY_PROPERTIES.forEach { add(JsonPrimitive(it)) } }
            },
        ))
        val items = r[1].args.arr("list").map { summary(it.jsonObject) }
        return EmailPage(items, r[0].args.int("total") ?: items.size, r[0].args.int("position") ?: position)
    }

    suspend fun email(id: String): EmailDetail {
        val s = session()
        val r = call(listOf(CORE, MAIL), listOf(
            "Email/get" to buildJsonObject {
                put("accountId", s.acct())
                putJsonArray("ids") { add(JsonPrimitive(id)) }
                putJsonArray("properties") {
                    listOf(
                        "id", "subject", "from", "replyTo", "to", "cc", "receivedAt", "messageId", "references",
                        "keywords", "mailboxIds", "textBody", "htmlBody", "attachments", "bodyValues",
                    ).forEach { add(JsonPrimitive(it)) }
                }
                put("fetchTextBodyValues", true)
                put("fetchHTMLBodyValues", true)
                put("maxBodyValueBytes", MAX_BODY_BYTES)
            },
        ))
        val o = r[0].args.arr("list").firstOrNull()?.jsonObject ?: throw ServerException("Nachricht nicht gefunden")
        val values = o["bodyValues"]?.jsonObject ?: JsonObject(emptyMap())
        fun body(parts: String): String? {
            val list = o[parts]?.jsonArray ?: return null
            val text = list.mapNotNull { values[it.jsonObject.str("partId")]?.jsonObject?.str("value") }.joinToString("\n")
            return text.ifEmpty { null }
        }
        val textBody = o["textBody"]?.jsonArray?.firstOrNull()?.jsonObject
        val htmlBody = o["htmlBody"]?.jsonArray?.firstOrNull()?.jsonObject
        val text = if (textBody?.str("type") == "text/plain") body("textBody") else null
        val html = if (htmlBody?.str("type") == "text/html") body("htmlBody") else null
        val parts = splitParts(
            (o["attachments"] as? JsonArray).orEmpty().mapNotNull {
                val a = it.jsonObject
                val blob = a.str("blobId") ?: return@mapNotNull null
                BodyPart(
                    blob, a.str("name"), a.str("type") ?: "application/octet-stream",
                    (a["size"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L, a.str("disposition"), a.str("cid"),
                )
            },
            html,
        )
        return EmailDetail(
            id = o.str("id").orEmpty(),
            subject = o.str("subject").orEmpty(),
            from = addresses(o["from"]),
            replyTo = addresses(o["replyTo"]),
            to = addresses(o["to"]),
            cc = addresses(o["cc"]),
            receivedAt = o.str("receivedAt").orEmpty(),
            messageId = (o["messageId"] as? JsonArray)?.firstOrNull()?.let { (it as? JsonPrimitive)?.content },
            references = (o["references"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.content }.orEmpty(),
            seen = keywordSet(o["keywords"], "\$seen"),
            mailboxIds = (o["mailboxIds"] as? JsonObject)?.keys.orEmpty(),
            text = text,
            html = html,
            attachments = parts.attachments,
            inlineImages = parts.inline,
        )
    }

    // --- Ändern ----------------------------------------------------------------------------------------------

    suspend fun setSeen(id: String, seen: Boolean) {
        val s = session()
        val r = call(listOf(CORE, MAIL), listOf(
            "Email/set" to buildJsonObject {
                put("accountId", s.acct())
                putJsonObject("update") { putJsonObject(id) { put("keywords/\$seen", if (seen) JsonPrimitive(true) else JsonNull) } }
            },
        ))
        requireUpdated(r[0].args, id)
    }

    /** Verschiebt in den Papierkorb. Liegt die Mail schon dort, wird sie endgültig gelöscht. */
    suspend fun delete(id: String, mailboxIds: Set<String>, trashId: String?) {
        val s = session()
        val args = if (trashId == null || trashId in mailboxIds) {
            buildJsonObject {
                put("accountId", s.acct())
                putJsonArray("destroy") { add(JsonPrimitive(id)) }
            }
        } else {
            buildJsonObject {
                put("accountId", s.acct())
                putJsonObject("update") { putJsonObject(id) { putJsonObject("mailboxIds") { put(trashId, true) } } }
            }
        }
        val r = call(listOf(CORE, MAIL), listOf("Email/set" to args))
        if (trashId == null || trashId in mailboxIds) {
            val destroyed = r[0].args.arr("destroyed").map { (it as JsonPrimitive).content }
            if (id !in destroyed) throw ServerException("Löschen abgelehnt (${notType(r[0].args, "notDestroyed", id)})")
        } else {
            requireUpdated(r[0].args, id)
        }
    }

    /** Die Absender-Identität des aktiven Kontos: die mit der eigenen Adresse, sonst die erste. Mit Signatur. */
    suspend fun identity(): Identity {
        val s = session()
        val list = call(listOf(CORE, SUBMISSION), listOf(
            "Identity/get" to buildJsonObject { put("accountId", s.acct()) },
        ))[0].args.arr("list").map { it.jsonObject }
        val o = list.firstOrNull { it.str("email").equals(s.username, ignoreCase = true) }
            ?: list.firstOrNull() ?: throw ServerException("Keine Absender-Identität am Server")
        return Identity(o.str("id").orEmpty(), o.str("name"), o.str("email").orEmpty(), o.str("textSignature").orEmpty())
    }

    /** Speichert die Signatur an der Absender-Identität am Server. Alle OpenMail-Apps dieses Postfachs lesen sie von dort. */
    suspend fun setSignature(text: String) {
        val s = session()
        val id = identity().id
        val r = call(listOf(CORE, SUBMISSION), listOf(
            "Identity/set" to buildJsonObject {
                put("accountId", s.acct())
                putJsonObject("update") { putJsonObject(id) { put("textSignature", text.take(SIGNATURE_MAX_CHARS)) } }
            },
        ))
        if ((r[0].args["updated"] as? JsonObject)?.containsKey(id) != true) {
            throw ServerException("Signatur speichern abgelehnt (${notType(r[0].args, "notUpdated", id)})")
        }
    }

    /** Legt die Mail in Entwürfe an und sendet sie in einem Request. Danach liegt sie in Gesendet. */
    suspend fun send(mail: OutgoingMail) {
        val s = session()
        val boxes = mailboxes()
        val drafts = boxes.firstOrNull { it.role == "drafts" }?.id ?: throw ServerException("Ordner Entwürfe fehlt am Server")
        val sent = boxes.firstOrNull { it.role == "sent" }?.id ?: throw ServerException("Ordner Gesendet fehlt am Server")
        val identity = identity()
        val from = buildJsonArray {
            add(buildJsonObject {
                identity.name?.takeIf { it.isNotBlank() }?.let { put("name", it) }
                put("email", identity.email)
            })
        }
        fun addrs(list: List<Address>) = buildJsonArray {
            list.forEach { a -> add(buildJsonObject { a.name?.takeIf { it.isNotBlank() }?.let { put("name", it) }; put("email", a.email) }) }
        }
        val email = buildJsonObject {
            put("from", from)
            put("to", addrs(mail.to))
            if (mail.cc.isNotEmpty()) put("cc", addrs(mail.cc))
            put("subject", mail.subject)
            mail.inReplyTo?.let { put("inReplyTo", buildJsonArray { add(JsonPrimitive(it)) }) }
            if (mail.references.isNotEmpty()) put("references", buildJsonArray { mail.references.forEach { add(JsonPrimitive(it)) } })
            putJsonObject("mailboxIds") { put(drafts, true) }
            putJsonObject("keywords") { put("\$draft", true); put("\$seen", true) }
            putJsonArray("textBody") { add(buildJsonObject { put("partId", "t"); put("type", "text/plain") }) }
            putJsonObject("bodyValues") { putJsonObject("t") { put("value", mail.body) } }
        }
        val r = call(listOf(CORE, MAIL, SUBMISSION), listOf(
            "Email/set" to buildJsonObject {
                put("accountId", s.acct())
                putJsonObject("create") { put("e1", email) }
            },
            "EmailSubmission/set" to buildJsonObject {
                put("accountId", s.acct())
                putJsonObject("create") {
                    putJsonObject("s1") { put("emailId", "#e1"); put("identityId", identity.id) }
                }
                putJsonObject("onSuccessUpdateEmail") {
                    putJsonObject("#s1") {
                        put("keywords/\$draft", JsonNull)
                        put("mailboxIds/$drafts", JsonNull)
                        put("mailboxIds/$sent", true)
                    }
                }
            },
        ))
        if (r[0].args["created"]?.jsonObject?.get("e1") == null) {
            throw ServerException("Anlegen der Nachricht abgelehnt (${notType(r[0].args, "notCreated", "e1")})")
        }
        if (r[1].args["created"]?.jsonObject?.get("s1") == null) {
            throw ServerException("Senden abgelehnt (${notType(r[1].args, "notCreated", "s1")})")
        }
    }

    /** Sammel-Update für das aktive Konto. Bei Teilfehlern wirft es [ServerException] mit Anzahl und Fehlertyp. */
    suspend fun setSeen(ids: List<String>, seen: Boolean) {
        val patch = buildJsonObject { put("keywords/\$seen", if (seen) JsonPrimitive(true) else JsonNull) }
        emailSet(ids.distinct().map { it to patch }, emptyList())
    }

    /**
     * Ein Email/set: Mails im Papierkorb (oder ohne bekannten Papierkorb) werden endgültig gelöscht,
     * alle anderen in den Papierkorb verschoben. Bei Teilfehlern wirft es [ServerException] mit Anzahl und Fehlertyp.
     */
    suspend fun trashOrDestroy(items: List<EmailSummary>, trashId: String?) {
        val (destroy, move) = items.distinctBy { it.id }.partition { trashId == null || trashId in it.mailboxIds }
        val toTrash = buildJsonObject { putJsonObject("mailboxIds") { put(trashId.orEmpty(), true) } }
        emailSet(move.map { it.id to toTrash }, destroy.map { it.id })
    }

    /**
     * Leert einen Ordner endgültig (Papierkorb, Spam). Mails, die nur dort liegen, werden gelöscht. Mails, die auch in
     * einem anderen Ordner liegen, verlieren nur diesen Ordner. Arbeitet in Blöcken, bis der Ordner leer ist.
     * Liefert die Zahl der bearbeiteten Mails. Bei Teilfehlern wirft es [ServerException].
     */
    suspend fun emptyMailbox(mailboxId: String): Int {
        val s = session()
        val block = (s.maxObjectsInSet ?: DEFAULT_MAX_OBJECTS_IN_SET).coerceIn(1, 250)
        val remove = buildJsonObject { put("mailboxIds/$mailboxId", JsonNull) }
        var done = 0
        repeat(MAX_EMPTY_ROUNDS) {
            val r = call(listOf(CORE, MAIL), listOf(
                "Email/query" to buildJsonObject {
                    put("accountId", s.acct())
                    putJsonObject("filter") { put("inMailbox", mailboxId) }
                    put("position", 0)
                    put("limit", block)
                },
                "Email/get" to buildJsonObject {
                    put("accountId", s.acct())
                    putJsonObject("#ids") { put("resultOf", "c0"); put("name", "Email/query"); put("path", "/ids") }
                    putJsonArray("properties") { add(JsonPrimitive("id")); add(JsonPrimitive("mailboxIds")) }
                },
            ))
            val mails = r[1].args.arr("list").mapNotNull { e ->
                val o = e.jsonObject
                val id = o.str("id") ?: return@mapNotNull null
                id to (o["mailboxIds"] as? JsonObject)?.keys.orEmpty()
            }
            if (mails.isEmpty()) return done
            val (only, shared) = mails.partition { (_, boxes) -> boxes.all { it == mailboxId } }
            emailSet(shared.map { it.first to remove }, only.map { it.first })
            done += mails.size
        }
        return done
    }

    /** „Rückgängig“: setzt die Postfächer jeder Mail auf die ursprünglichen ([EmailSummary.mailboxIds]). */
    suspend fun restore(items: List<EmailSummary>) {
        emailSet(items.distinctBy { it.id }.map { m ->
            m.id to buildJsonObject { putJsonObject("mailboxIds") { m.mailboxIds.forEach { put(it, true) } } }
        }, emptyList())
    }

    // --- Konten übergreifend ---------------------------------------------------------------------------------

    private class InboxInfo(val id: String, val unread: Int)

    /** Posteingang je Konto (eine Anfrage je Block). Konten mit Fehler oder ohne Posteingang fehlen. */
    private suspend fun inboxes(accounts: List<JmapAccount>): Map<String, InboxInfo> {
        val result = LinkedHashMap<String, InboxInfo>()
        if (accounts.isEmpty()) return result
        val s = session()
        for (chunk in accounts.distinctBy { it.id }.chunked(accountsPerRequest(s, 1))) {
            val r = callRaw(listOf(CORE, MAIL), chunk.map { a ->
                "Mailbox/get" to buildJsonObject {
                    put("accountId", a.id)
                    putJsonArray("properties") { listOf("id", "role", "unreadEmails").forEach { add(JsonPrimitive(it)) } }
                }
            })
            chunk.forEachIndexed { i, a ->
                val resp = r.firstOrNull { it.id == "c$i" }?.takeUnless { it.isError } ?: return@forEachIndexed
                val inbox = resp.args.arr("list").mapNotNull { it as? JsonObject }.firstOrNull { it.str("role") == "inbox" }
                val id = inbox?.str("id") ?: return@forEachIndexed
                result[a.id] = InboxInfo(id, inbox.int("unreadEmails") ?: 0)
            }
        }
        return result
    }

    /** Konto-ID -> ungelesene Mails im Posteingang. Konten, die der Server mit Fehler beantwortet, fehlen. */
    suspend fun unreadByAccount(accounts: List<JmapAccount>): Map<String, Int> =
        inboxes(accounts).mapValues { it.value.unread }

    /** Ungelesene Mails aller Konten, neueste zuerst. Konten mit Fehler fehlen (siehe [scanUnread]). */
    suspend fun unreadMails(accounts: List<JmapAccount>, perAccount: Int = 10): List<UnreadMail> =
        scanUnread(accounts, perAccount).mails

    /**
     * Wie [unreadMails], meldet aber zusätzlich, welche Konten fehlerfrei beantwortet wurden.
     * Ein Konto ohne ungelesene Mails steht in [UnreadScan.checked], ein Konto mit Fehler nicht.
     */
    suspend fun scanUnread(accounts: List<JmapAccount>, perAccount: Int = 10): UnreadScan {
        val boxes = inboxes(accounts)
        val targets = accounts.distinctBy { it.id }.filter { it.id in boxes }
        val s = session()
        val mails = mutableListOf<UnreadMail>()
        val checked = linkedSetOf<String>()
        for (chunk in targets.chunked(accountsPerRequest(s, 2))) {
            val calls = chunk.flatMapIndexed { i, a ->
                listOf(
                    "Email/query" to buildJsonObject {
                        put("accountId", a.id)
                        putJsonObject("filter") { put("inMailbox", boxes.getValue(a.id).id); put("notKeyword", "\$seen") }
                        putJsonArray("sort") { add(buildJsonObject { put("property", "receivedAt"); put("isAscending", false) }) }
                        put("limit", perAccount.coerceAtLeast(1))
                    },
                    "Email/get" to buildJsonObject {
                        put("accountId", a.id)
                        putJsonObject("#ids") { put("resultOf", "c${2 * i}"); put("name", "Email/query"); put("path", "/ids") }
                        putJsonArray("properties") { SUMMARY_PROPERTIES.forEach { add(JsonPrimitive(it)) } }
                    },
                )
            }
            val r = callRaw(listOf(CORE, MAIL), calls)
            chunk.forEachIndexed { i, a ->
                val q = r.firstOrNull { it.id == "c${2 * i}" }
                val g = r.firstOrNull { it.id == "c${2 * i + 1}" }
                if (q == null || q.isError || g == null || g.isError) return@forEachIndexed
                checked += a.id
                g.args.arr("list").forEach { e -> (e as? JsonObject)?.let { mails += UnreadMail(a.id, a.name, summary(it)) } }
            }
        }
        return UnreadScan(mails.sortedByDescending { receivedInstant(it.mail.receivedAt) }, checked)
    }

    /**
     * Speichernutzung des aktiven Kontos (RFC 9425, Typ `octets`, Eintrag mit Bereich `account`).
     * Null, wenn der Server kein Quota anbietet oder keinen passenden Eintrag liefert.
     */
    suspend fun quota(): QuotaInfo? {
        val s = session()
        if (QUOTA !in s.capabilities) return null
        val resp = callRaw(listOf(CORE, QUOTA), listOf(
            "Quota/get" to buildJsonObject { put("accountId", s.acct()) },
        )).firstOrNull()?.takeUnless { it.isError } ?: return null
        val entries = resp.args.arr("list").mapNotNull { it as? JsonObject }
            .filter { it.str("resourceType") == "octets" && (it.str("scope") ?: "account") == "account" }
        val entry = entries.firstOrNull { e -> (e["types"] as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.content == "Email" } }
            ?: entries.firstOrNull() ?: return null
        val used = entry.long("used") ?: return null
        // Grenze 0 oder fehlend heißt unbegrenzt/unbekannt, nie „voll“.
        val limit = (entry.long("hardLimit") ?: entry.long("softLimit"))?.takeIf { it > 0 }
        return QuotaInfo(used, limit)
    }

    // --- Anhänge ---------------------------------------------------------------------------------------------

    /** Lädt den Blob in [target]. Bricht bei mehr als [MAX_DOWNLOAD_BYTES] ab und löscht die Teildatei. */
    suspend fun download(attachment: Attachment, target: File) {
        val s = session()
        val raw = s.downloadUrl
            .replace("{accountId}", enc(s.acct()))
            .replace("{blobId}", enc(attachment.blobId))
            .replace("{name}", enc(attachment.name))
            .replace("{type}", enc(attachment.type))
        val url = policy.adopt(raw, base)
        authed({ Request.Builder().url(url).get() }) { r ->
            if (r.code != 200) throw ServerException("Download fehlgeschlagen (HTTP ${r.code})")
            val body = r.body ?: throw ServerException("Download ohne Inhalt")
            withContext(Dispatchers.IO) {
                var total = 0L
                try {
                    target.outputStream().use { out ->
                        body.byteStream().use { input ->
                            val buf = ByteArray(16 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > MAX_DOWNLOAD_BYTES) throw ServerException("Anhang zu groß")
                                out.write(buf, 0, n)
                            }
                        }
                    }
                } catch (e: Exception) {
                    target.delete()
                    throw e
                }
            }
        }
    }

    /**
     * Lädt einen kleinen Blob in den Speicher (eingebettete Bilder). Mehr als [maxBytes] bricht ab.
     * Geht nur an den eigenen Mailserver, mit Anmeldung, nie an fremde Adressen.
     */
    suspend fun downloadBytes(blobId: String, type: String, maxBytes: Long): ByteArray {
        val s = session()
        val raw = s.downloadUrl
            .replace("{accountId}", enc(s.acct()))
            .replace("{blobId}", enc(blobId))
            .replace("{name}", "bild")
            .replace("{type}", enc(type))
        val url = policy.adopt(raw, base)
        return authed({ Request.Builder().url(url).get() }) { r ->
            if (r.code != 200) throw ServerException("Download fehlgeschlagen (HTTP ${r.code})")
            val body = r.body ?: throw ServerException("Download ohne Inhalt")
            withContext(Dispatchers.IO) {
                val out = java.io.ByteArrayOutputStream()
                body.byteStream().use { input ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        if (out.size() + n > maxBytes) throw ServerException("Bild zu groß")
                        out.write(buf, 0, n)
                    }
                }
                out.toByteArray()
            }
        }
    }

    // --- Intern ----------------------------------------------------------------------------------------------

    private class Resp(val id: String, val name: String, val args: JsonObject) {
        val isError get() = name == "error"
    }

    /** Wie [callRaw], wirft aber bei dem ersten Methodenfehler eine [ServerException]. */
    private suspend fun call(using: List<String>, calls: List<Pair<String, JsonObject>>): List<Resp> =
        callRaw(using, calls).also { all ->
            all.firstOrNull { it.isError }?.let { throw ServerException("JMAP-Fehler: ${it.args.str("type").orEmpty()}") }
        }

    /** Eine Anfrage. Methodenfehler stehen als Antwort `error` in der Liste, damit ein Konto die anderen nicht mitreißt. */
    private suspend fun callRaw(using: List<String>, calls: List<Pair<String, JsonObject>>): List<Resp> {
        val s = session()
        val body = buildJsonObject {
            putJsonArray("using") { using.forEach { add(JsonPrimitive(it)) } }
            putJsonArray("methodCalls") {
                calls.forEachIndexed { i, (name, args) -> add(buildJsonArray { add(JsonPrimitive(name)); add(args); add(JsonPrimitive("c$i")) }) }
            }
        }.toString().toRequestBody("application/json".toMediaType())
        val j = authed({ Request.Builder().url(s.apiUrl).post(body) }) { r ->
            if (r.code != 200) throw ServerException("JMAP-Aufruf fehlgeschlagen (HTTP ${r.code})")
            parseObject(r)
        }
        val responses = j["methodResponses"] as? JsonArray ?: throw ServerException("methodResponses fehlt")
        return responses.map {
            val a = it.jsonArray
            Resp((a[2] as JsonPrimitive).content, (a[0] as JsonPrimitive).content, a[1].jsonObject)
        }
    }

    /** Mehrere Email/set in Blöcken (maxObjectsInSet). Alle Blöcke werden versucht, Fehler am Ende gemeldet. */
    private suspend fun emailSet(updates: List<Pair<String, JsonObject>>, destroy: List<String>) {
        val work = updates.map { it.first to (it.second as JsonObject?) } + destroy.map { it to null }
        if (work.isEmpty()) return
        val s = session()
        var failed = 0
        val types = sortedSetOf<String>()
        for (chunk in work.chunked((s.maxObjectsInSet ?: DEFAULT_MAX_OBJECTS_IN_SET).coerceAtLeast(1))) {
            val upd = chunk.filter { it.second != null }
            val del = chunk.filter { it.second == null }
            val args = buildJsonObject {
                put("accountId", s.acct())
                if (upd.isNotEmpty()) putJsonObject("update") { upd.forEach { (id, patch) -> put(id, patch!!) } }
                if (del.isNotEmpty()) putJsonArray("destroy") { del.forEach { add(JsonPrimitive(it.first)) } }
            }
            val a = call(listOf(CORE, MAIL), listOf("Email/set" to args))[0].args
            val updated = (a["updated"] as? JsonObject)?.keys.orEmpty()
            val destroyed = a.arr("destroyed").mapNotNull { (it as? JsonPrimitive)?.content }.toSet()
            for ((id, patch) in chunk) {
                val ok = if (patch != null) id in updated else id in destroyed
                if (!ok) {
                    failed++
                    types += notType(a, if (patch != null) "notUpdated" else "notDestroyed", id)
                }
            }
        }
        if (failed > 0) throw ServerException("$failed von ${work.size} Nachrichten abgelehnt (${types.joinToString(", ")})")
    }

    /** Wie viele Konten in eine Anfrage passen, wenn jedes [callsPerAccount] Methodenaufrufe braucht. */
    private fun accountsPerRequest(s: JmapSession, callsPerAccount: Int) =
        ((s.maxCallsInRequest ?: DEFAULT_MAX_CALLS) / callsPerAccount).coerceAtLeast(1)

    /** Führt eine Anfrage mit Bearer-Token aus. Bei 401: Token erneuern und genau einmal wiederholen. */
    private suspend fun <T> authed(build: () -> Request.Builder, handle: suspend (Response) -> T): T {
        var token = tokens.token(null)
        var retried = false
        while (true) {
            val response = http.send(build().header("Authorization", "Bearer $token").build())
            if (response.code == 401) {
                response.close()
                if (retried) throw SessionRevokedException()
                token = tokens.token(token)
                retried = true
                continue
            }
            return response.use { handle(it) }
        }
    }

    private suspend fun parseObject(r: Response): JsonObject = try {
        json.parseToJsonElement(r.text()).jsonObject
    } catch (e: Exception) {
        throw ServerException("Serverantwort unlesbar")
    }

    /** Konten der Sitzung, die Mail können. Das primäre Konto steht vorn. Geteilte Postfächer haben `isPersonal=false`. */
    private fun accountsOf(accounts: JsonObject?, primary: String): List<JmapAccount> {
        val list = accounts?.mapNotNull { (id, v) ->
            val o = v as? JsonObject ?: return@mapNotNull null
            val caps = o["accountCapabilities"] as? JsonObject
            if (caps != null && !caps.containsKey(MAIL)) return@mapNotNull null
            JmapAccount(
                id = id,
                name = o.str("name").orEmpty().ifEmpty { id },
                isPersonal = (o["isPersonal"] as? JsonPrimitive)?.booleanOrNull ?: true,
                isReadOnly = (o["isReadOnly"] as? JsonPrimitive)?.booleanOrNull ?: false,
            )
        }.orEmpty()
        return list.sortedByDescending { it.id == primary }.ifEmpty { listOf(JmapAccount(primary, primary, true, false)) }
    }

    private fun summary(o: JsonObject) = EmailSummary(
        id = o.str("id").orEmpty(),
        subject = o.str("subject").orEmpty(),
        from = addresses(o["from"]),
        receivedAt = o.str("receivedAt").orEmpty(),
        preview = o.str("preview").orEmpty(),
        seen = keywordSet(o["keywords"], "\$seen"),
        hasAttachment = (o["hasAttachment"] as? JsonPrimitive)?.booleanOrNull ?: false,
        mailboxIds = (o["mailboxIds"] as? JsonObject)?.keys.orEmpty(),
    )

    private fun addresses(e: JsonElement?): List<Address> = (e as? JsonArray).orEmpty().mapNotNull {
        val o = it as? JsonObject ?: return@mapNotNull null
        Address(o.str("name"), o.str("email") ?: return@mapNotNull null)
    }

    private fun keywordSet(e: JsonElement?, keyword: String) =
        ((e as? JsonObject)?.get(keyword) as? JsonPrimitive)?.booleanOrNull == true

    private fun JsonObject.long(name: String): Long? = (this[name] as? JsonPrimitive)?.longOrNull

    private fun receivedInstant(s: String): Instant = runCatching { Instant.parse(s) }.getOrDefault(Instant.EPOCH)

    private fun JsonObject.arr(name: String): JsonArray = this[name] as? JsonArray ?: JsonArray(emptyList())

    private fun requireUpdated(args: JsonObject, id: String) {
        if ((args["updated"] as? JsonObject)?.containsKey(id) != true) {
            throw ServerException("Änderung abgelehnt (${notType(args, "notUpdated", id)})")
        }
    }

    private fun notType(args: JsonObject, field: String, id: String) =
        (args[field] as? JsonObject)?.get(id)?.jsonObject?.str("type") ?: "unbekannt"

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    companion object {
        const val CORE = "urn:ietf:params:jmap:core"
        const val MAIL = "urn:ietf:params:jmap:mail"
        const val SUBMISSION = "urn:ietf:params:jmap:submission"
        const val QUOTA = "urn:ietf:params:jmap:quota"
        /** Ohne Angabe des Servers rechnen wir vorsichtig (RFC 8620 verlangt mindestens 16). */
        const val DEFAULT_MAX_CALLS = 8
        const val DEFAULT_MAX_OBJECTS_IN_SET = 100
        private val SUMMARY_PROPERTIES = listOf("id", "subject", "from", "receivedAt", "preview", "keywords", "hasAttachment", "mailboxIds")
        const val MAX_BODY_BYTES = 512 * 1024
        /** Obergrenze der Runden beim Leeren eines Ordners, damit ein störrischer Server keine Endlosschleife auslöst. */
        const val MAX_EMPTY_ROUNDS = 400
        const val MAX_DOWNLOAD_BYTES = 50L * 1024 * 1024
    }
}
