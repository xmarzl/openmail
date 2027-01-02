package de.openmail.mail

import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** Lesbare Größe, zum Beispiel "1,5 MB". */
fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.GERMANY, "%.0f KB", kb)
    return String.format(Locale.GERMANY, "%.1f MB", kb / 1024.0)
}

/** ISO-8601-Zeit des Servers in lokaler Kurzform. Unlesbares bleibt unverändert. */
fun formatDate(iso: String, zone: ZoneId = ZoneId.systemDefault(), locale: Locale = Locale.GERMANY): String = try {
    OffsetDateTime.parse(iso).atZoneSameInstant(zone)
        .format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT).withLocale(locale))
} catch (e: Exception) {
    iso
}

/** Dateiname ohne Pfadteile und Steuerzeichen. Schützt vor Pfad-Tricks beim Speichern von Anhängen. */
fun safeFileName(name: String): String {
    val cleaned = name.substringAfterLast('/').substringAfterLast('\\')
        .filter { it.code >= 32 && it != ':' && it != '*' && it != '?' && it != '"' && it != '<' && it != '>' && it != '|' }
        .trim().trimStart('.')
    return cleaned.ifEmpty { "anhang" }.take(100)
}

fun List<Address>.display(): String = joinToString(", ") { it.display() }

/** Entwurf für eine Antwort auf [original]. [self] ist die eigene Adresse (wird bei "Allen antworten" ausgelassen). */
fun buildReply(original: EmailDetail, self: String, all: Boolean): OutgoingMail {
    val primary = original.replyTo.ifEmpty { original.from }
    val others = if (all) (original.to + original.cc).filter { !it.email.equals(self, ignoreCase = true) && primary.none { p -> p.email.equals(it.email, true) } } else emptyList()
    val subject = if (original.subject.startsWith("Re:", ignoreCase = true)) original.subject else "Re: ${original.subject}"
    val who = original.from.firstOrNull()?.full() ?: "Unbekannt"
    val quoted = (original.text ?: "").lines().joinToString("\n") { "> $it" }
    return OutgoingMail(
        to = primary,
        cc = if (all) others else emptyList(),
        subject = subject,
        body = "\n\nAm ${formatDate(original.receivedAt)} schrieb $who:\n$quoted\n",
        inReplyTo = original.messageId,
        references = original.references + listOfNotNull(original.messageId),
    )
}

/** Längste Signatur, die die Apps speichern. */
const val SIGNATURE_MAX_CHARS = 2000

/**
 * Setzt die Signatur in einen neuen Entwurf: zwei Leerzeilen zum Schreiben, die übliche Trennzeile „-- “, die Signatur,
 * darunter der bisherige Text (bei Antworten das Zitat). Ohne Signatur bleibt der Text unverändert.
 */
fun withSignature(body: String, signature: String): String {
    val sig = signature.trim()
    if (sig.isEmpty()) return body
    val rest = body.trim('\n')
    return "\n\n-- \n$sig" + if (rest.isEmpty()) "\n" else "\n\n$rest\n"
}

/** Entwurf zum Schreiben mit eingesetzter Signatur. Ohne Vorlage und ohne Signatur: null (leeres Fenster). */
fun draftWithSignature(draft: OutgoingMail?, signature: String): OutgoingMail? = when {
    signature.isBlank() -> draft
    draft == null -> OutgoingMail(to = emptyList(), subject = "", body = withSignature("", signature))
    else -> draft.copy(body = withSignature(draft.body, signature))
}

/** Zerlegt eine Eingabe wie "Anna <a@x.de>, b@y.de" in Adressen. Ungültige Einträge werden gemeldet. */
fun parseAddresses(input: String): Pair<List<Address>, List<String>> {
    val ok = mutableListOf<Address>()
    val bad = mutableListOf<String>()
    input.split(',', ';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.forEach { part ->
        val m = Regex("^(?:\"?([^\"<]*?)\"?\\s*)?<([^<>\\s]+)>$").matchEntire(part)
        val email = m?.groupValues?.get(2) ?: part
        val name = m?.groupValues?.get(1)?.trim()?.ifEmpty { null }
        if (EMAIL.matches(email)) ok += Address(name, email) else bad += part
    }
    return ok to bad
}

private val EMAIL = Regex("^[^@\\s<>,;]+@[^@\\s<>,;]+\\.[^@\\s<>,;]+$")
