package de.openmail.mail

data class Address(val name: String?, val email: String) {
    fun display(): String = if (name.isNullOrBlank()) email else name
    fun full(): String = if (name.isNullOrBlank()) email else "$name <$email>"
}

data class Mailbox(
    val id: String,
    val name: String,
    val role: String?,
    val parentId: String?,
    val total: Int,
    val unread: Int,
    val sortOrder: Int,
)

data class EmailSummary(
    val id: String,
    val subject: String,
    val from: List<Address>,
    val receivedAt: String,
    val preview: String,
    val seen: Boolean,
    val hasAttachment: Boolean,
    val mailboxIds: Set<String>,
)

data class EmailPage(val items: List<EmailSummary>, val total: Int, val position: Int)

data class Attachment(val blobId: String, val name: String, val type: String, val size: Long)

/** Bild, das im HTML-Teil der Mail per `cid:` eingebettet ist. Kein Anhang. [cid] ohne spitze Klammern. */
data class InlineImage(val cid: String, val blobId: String, val type: String, val size: Long)

/** Rohdaten eines Mail-Teils aus der Liste `attachments` des Servers, vor der Trennung in Anhang und eingebettetes Bild. */
data class BodyPart(val blobId: String, val name: String?, val type: String, val size: Long, val disposition: String?, val cid: String?)

data class EmailDetail(
    val id: String,
    val subject: String,
    val from: List<Address>,
    val replyTo: List<Address>,
    val to: List<Address>,
    val cc: List<Address>,
    val receivedAt: String,
    val messageId: String?,
    val references: List<String>,
    val seen: Boolean,
    val mailboxIds: Set<String>,
    /** Klartext-Teil, falls die Mail einen hat. */
    val text: String?,
    /** HTML-Teil, falls die Mail einen hat. Wird nur ohne JavaScript und ohne Netzzugriff angezeigt. */
    val html: String?,
    /** Nur echte Anhänge. Eingebettete Bilder stehen in [inlineImages]. */
    val attachments: List<Attachment>,
    val inlineImages: List<InlineImage> = emptyList(),
)

/** Absender-Identität des Kontos am Server. [textSignature] teilen sich alle OpenMail-Apps dieses Postfachs. */
data class Identity(val id: String, val name: String?, val email: String, val textSignature: String)

data class OutgoingMail(
    val to: List<Address>,
    val cc: List<Address> = emptyList(),
    val subject: String,
    val body: String,
    val inReplyTo: String? = null,
    val references: List<String> = emptyList(),
)

data class JmapAccount(val id: String, val name: String, val isPersonal: Boolean, val isReadOnly: Boolean)

data class JmapSession(
    val apiUrl: okhttp3.HttpUrl,
    val downloadUrl: String,
    val uploadUrl: String,
    val accountId: String,
    val username: String,
    val accounts: List<JmapAccount> = emptyList(),
    /** Fähigkeiten des Servers (Schlüssel von `capabilities` der Sitzung). */
    val capabilities: Set<String> = emptySet(),
    /** Grenzen aus `urn:ietf:params:jmap:core`. Null = Server nennt keine. */
    val maxCallsInRequest: Int? = null,
    val maxObjectsInSet: Int? = null,
)

/** Ungelesene Mail eines Kontos (für Benachrichtigungen und die Sammelansicht). */
data class UnreadMail(val accountId: String, val accountName: String, val mail: EmailSummary)

/** Speichernutzung des Kontos in Bytes. [limitBytes] null = unbegrenzt oder unbekannt. */
data class QuotaInfo(val usedBytes: Long, val limitBytes: Long?)

/** Ergebnis von [JmapClient.scanUnread]: [checked] enthält nur Konten, die der Server fehlerfrei beantwortet hat. */
data class UnreadScan(val mails: List<UnreadMail>, val checked: Set<String>)
