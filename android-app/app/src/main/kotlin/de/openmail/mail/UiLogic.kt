package de.openmail.mail

import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Reine Logik der Oberfläche (ohne Android und Compose), damit sie per Unit-Test geprüft werden kann.
 */

// --- Ordner ---------------------------------------------------------------------------------------------------

/** Anzeigename eines Ordners: bekannte Rollen deutsch, sonst der Name vom Server. */
// --- Farbschema -------------------------------------------------------------------------------------------------

const val THEME_SYSTEM = "system"
const val THEME_LIGHT = "light"
const val THEME_DARK = "dark"

/** Reihenfolge und Beschriftung der Auswahl in den Einstellungen. */
val THEME_CHOICES = listOf(THEME_SYSTEM to "Wie das Gerät", THEME_LIGHT to "Hell", THEME_DARK to "Dunkel")

fun normalizeTheme(value: String?): String = if (value == THEME_LIGHT || value == THEME_DARK) value else THEME_SYSTEM

/** Dunkel ja oder nein: die Wahl des Nutzers, bei „system“ die Einstellung des Geräts. */
fun useDarkTheme(theme: String?, systemDark: Boolean): Boolean = when (normalizeTheme(theme)) {
    THEME_DARK -> true
    THEME_LIGHT -> false
    else -> systemDark
}

/** Nur Papierkorb und Spam lassen sich als Ganzes leeren. */
fun canEmpty(box: Mailbox?): Boolean = box != null && (box.role == "trash" || box.role == "junk")

/** Rückfrage vor dem Leeren. Nennt Ordner und Anzahl und sagt klar, dass es kein Zurück gibt. */
fun emptyQuestion(box: Mailbox, total: Int): String {
    val what = if (total == 1) "Die eine Nachricht" else "Alle $total Nachrichten"
    return "$what in „${roleName(box)}“ endgültig löschen? Das lässt sich nicht rückgängig machen."
}

fun roleName(box: Mailbox): String = when (box.role) {
    "inbox" -> "Posteingang"
    "drafts" -> "Entwürfe"
    "sent" -> "Gesendet"
    "trash" -> "Papierkorb"
    "junk" -> "Spam"
    "archive" -> "Archiv"
    else -> box.name
}

/** Reihenfolge im seitlichen Menü: Posteingang, Entwürfe, Gesendet, Archiv, Spam, Papierkorb, dann die übrigen. */
fun roleOrder(role: String?): Int = when (role) {
    "inbox" -> 0; "drafts" -> 1; "sent" -> 2; "archive" -> 3; "junk" -> 4; "trash" -> 5; else -> 6
}

fun sortMailboxes(boxes: List<Mailbox>): List<Mailbox> =
    boxes.sortedWith(compareBy({ roleOrder(it.role) }, { it.sortOrder }, { it.name }))

// --- Konten ---------------------------------------------------------------------------------------------------

/** Eine Zeile der Kontoauswahl. [unread] null = Zahl unbekannt (Server hat dieses Konto nicht beantwortet). */
data class AccountRow(val account: JmapAccount, val unread: Int?, val active: Boolean)

/** Eigenes Konto zuerst, danach geteilte Postfächer alphabetisch. Das aktive Konto steht mit in der Liste. */
fun accountRows(accounts: List<JmapAccount>, unread: Map<String, Int>, activeId: String?): List<AccountRow> =
    accounts.distinctBy { it.id }
        .sortedWith(compareBy<JmapAccount>({ !it.isPersonal }, { it.name.lowercase(Locale.ROOT) }, { it.id }))
        .map { AccountRow(it, unread[it.id], it.id == activeId) }

/** Summe der ungelesenen Mails im Posteingang über alle Konten (für die Glocke). */
fun totalUnread(unread: Map<String, Int>): Int = unread.values.sumOf { it.coerceAtLeast(0) }

/** Plakette der Glocke: höchstens „99+“. */
fun badgeText(count: Int): String = if (count > 99) "99+" else count.toString()

// --- Mehrfachauswahl ------------------------------------------------------------------------------------------

/** Zustand der Mehrfachauswahl in der Nachrichtenliste. Unveränderlich, Reihenfolge der Auswahl bleibt erhalten. */
data class MailSelection(val ids: Set<String> = emptySet()) {
    val active: Boolean get() = ids.isNotEmpty()
    val count: Int get() = ids.size

    operator fun contains(id: String) = id in ids

    /** Langes Drücken: beginnt die Auswahl mit dieser Zeile (oder fügt sie hinzu). */
    fun start(id: String) = MailSelection(ids + id)

    /** Tippen in der Auswahl: an- und abwählen. Fällt die letzte Zeile weg, endet die Auswahl. */
    fun toggle(id: String) = MailSelection(if (id in ids) ids - id else ids + id)

    fun selectAll(all: List<String>) = MailSelection(all.toCollection(LinkedHashSet()))

    fun allSelected(all: List<String>) = all.isNotEmpty() && all.all { it in ids }

    /** Entfernt Zeilen, die es nicht mehr gibt. */
    fun prune(existing: Collection<String>): MailSelection {
        val keep = existing.toSet()
        return MailSelection(ids.filterTo(LinkedHashSet()) { it in keep })
    }

    fun clear() = MailSelection()
}

/** Was der Knopf „markieren“ in der Auswahl tut: sind alle schon gelesen, markiert er ungelesen, sonst gelesen. */
fun markAsSeenTarget(selected: List<EmailSummary>): Boolean = selected.any { !it.seen }

/**
 * Stellt gelöschte Zeilen an ihrer alten Stelle wieder her. [before] ist die Liste vor dem Löschen,
 * [current] die jetzige Liste (kann inzwischen länger sein, zum Beispiel durch Nachladen).
 */
fun reinsertRows(before: List<EmailSummary>, current: List<EmailSummary>, removed: List<EmailSummary>): List<EmailSummary> {
    val present = (current.map { it.id } + removed.map { it.id }).toSet()
    val byId = (before + current + removed).associateBy { it.id }
    val ordered = before.map { it.id }.filter { it in present }
    val rest = current.map { it.id }.filter { it !in ordered }
    // Aktuelle Werte (zum Beispiel „gelesen“) haben Vorrang vor dem Stand von vorher.
    val now = current.associateBy { it.id }
    return (ordered + rest).mapNotNull { now[it] ?: byId[it] }
}

// --- Absenderkreis ----------------------------------------------------------------------------------------------

/** Anfangsbuchstabe des Absenders (Großbuchstabe), „?“ wenn der Name keinen Buchstaben oder keine Ziffer enthält. */
fun initialOf(name: String): String {
    var i = 0
    while (i < name.length) {
        val cp = name.codePointAt(i)
        if (Character.isLetterOrDigit(cp)) return String(Character.toChars(cp)).uppercase(Locale.ROOT)
        i += Character.charCount(cp)
    }
    return "?"
}

/** Anzahl der Kreisfarben. Die Oberfläche ordnet jedem Index eine Farbe zu. */
const val AVATAR_COLORS = 8

/** Stabiler Farbindex 0 bis [AVATAR_COLORS] minus 1 aus dem Namen (Groß-/Kleinschreibung egal). */
fun avatarColorIndex(name: String): Int = Math.floorMod(name.trim().lowercase(Locale.ROOT).hashCode(), AVATAR_COLORS)

// --- Empfängerzeile ---------------------------------------------------------------------------------------------

/**
 * Kurzfassung der Empfänger für die Leseansicht: „an mich“, „an mich, Ben“, „an Anna, Ben und 3 weitere“.
 * [self] ist die eigene Adresse. Ohne Empfänger: leer.
 */
fun recipientSummary(to: List<Address>, cc: List<Address>, self: String, shown: Int = 2): String {
    val all = (to + cc).distinctBy { it.email.lowercase(Locale.ROOT) }
    if (all.isEmpty()) return ""
    val names = all.map { if (it.email.equals(self, ignoreCase = true)) "mich" else it.display() }
        .sortedBy { if (it == "mich") 0 else 1 }
    val rest = names.size - shown
    return "an " + names.take(shown).joinToString(", ") + when {
        rest <= 0 -> ""
        rest == 1 -> " und 1 weiteren"
        else -> " und $rest weitere"
    }
}

// --- Datum ------------------------------------------------------------------------------------------------------

private val TIME = DateTimeFormatter.ofPattern("HH:mm")
private val DAY_MONTH = DateTimeFormatter.ofPattern("dd.MM.")
private val FULL_DATE = DateTimeFormatter.ofPattern("dd.MM.yy")

/** Kürzel für die Liste: heute die Uhrzeit, dieses Jahr „14.12.“, früher „14.12.25“. Unlesbares bleibt unverändert. */
fun formatListDate(iso: String, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String = try {
    val t: ZonedDateTime = OffsetDateTime.parse(iso).atZoneSameInstant(zone)
    val today = now.atZone(zone).toLocalDate()
    when {
        t.toLocalDate() == today -> t.format(TIME)
        t.year == today.year -> t.format(DAY_MONTH)
        else -> t.format(FULL_DATE)
    }
} catch (e: Exception) {
    iso
}

// --- Speicheranzeige --------------------------------------------------------------------------------------------

/**
 * Text und Balken der Speicheranzeige. [fraction] null = kein Balken (keine Grenze bekannt).
 * [critical] ab 90 Prozent: die Oberfläche färbt den Balken dann um.
 */
data class QuotaText(val text: String, val fraction: Float?, val percent: Int?, val critical: Boolean)

const val QUOTA_CRITICAL_PERCENT = 90

/** Bytes als „1,2 GB“, „10 GB“, „350 MB“. Eine Nachkommastelle, „,0“ entfällt. */
fun formatQuotaBytes(bytes: Long): String {
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.coerceAtLeast(0).toDouble()
    var unit = 0
    while (value >= 1024 && unit < units.lastIndex) { value /= 1024; unit++ }
    if (unit == 0) return "${value.toLong()} B"
    val rounded = String.format(Locale.GERMANY, "%.1f", value)
    return (if (rounded.endsWith(",0")) rounded.dropLast(2) else rounded) + " " + units[unit]
}

fun formatQuota(info: QuotaInfo?): QuotaText {
    if (info == null) return QuotaText("Für dieses Postfach ist kein Limit eingestellt. Der Platz endet erst, wenn die Festplatte des Servers voll ist.", null, null, false)
    val limit = info.limitBytes
    if (limit == null || limit <= 0) return QuotaText("${formatQuotaBytes(info.usedBytes)} belegt", null, null, false)
    val percent = Math.round(info.usedBytes.coerceAtLeast(0).toDouble() * 100.0 / limit).toInt()
    return QuotaText(
        text = "${formatQuotaBytes(info.usedBytes)} belegt von ${formatQuotaBytes(limit)}",
        fraction = (info.usedBytes.toFloat() / limit.toFloat()).coerceIn(0f, 1f),
        percent = percent,
        critical = percent >= QUOTA_CRITICAL_PERCENT,
    )
}

// --- Host-Anzeige -----------------------------------------------------------------------------------------------

/** Nur der Host (mit Port, falls nicht Standard) für die Info-Zeile. Nie Pfad, nie Zugangsdaten. */
fun hostOf(url: okhttp3.HttpUrl?): String =
    if (url == null) "" else if (url.port == okhttp3.HttpUrl.defaultPort(url.scheme)) url.host else "${url.host}:${url.port}"

// --- Anmeldefelder ----------------------------------------------------------------------------------------------

/**
 * Anfangswerte der Anmeldefelder (Mailserver, Anmeldeserver, Client-ID).
 * Ein gespeicherter Wert gewinnt, wenn er nicht leer ist, sonst gilt die Vorgabe aus dem Build, je Feld einzeln.
 * Ist [hasStoredLogin] gesetzt, gilt der gespeicherte Wert auch leer (z. B. Anmeldeserver bewusst leer).
 */
fun initialLoginFields(
    stored: Triple<String, String, String>,
    defaults: Triple<String, String, String>,
    hasStoredLogin: Boolean = false,
): Triple<String, String, String> {
    fun pick(s: String, d: String) = if (hasStoredLogin || s.isNotEmpty()) s else d
    return Triple(pick(stored.first, defaults.first), pick(stored.second, defaults.second), pick(stored.third, defaults.third))
}

/**
 * Felder aus einer vorhandenen Sitzung (Migration älterer Versionen, die die Felder nicht speicherten).
 * Ist der Anmeldeserver gleich dem Mailserver (Stalwart meldet selbst an), bleibt er leer.
 */
fun loginFieldsFromSession(serverUrl: String, issuerUrl: String, clientId: String): Triple<String, String, String> =
    // Meldet der Mailserver selbst an (Stalwart), war die Client-ID dynamisch vergeben: Feld leer lassen, damit neu registriert wird.
    if (issuerUrl == serverUrl) Triple(serverUrl, "", "") else Triple(serverUrl, issuerUrl, clientId)

// --- Updates ----------------------------------------------------------------------------------------------------

/** Mindestabstand der automatischen Update-Suche beim App-Start. Die Hintergrundsuche läuft höchstens täglich. */
const val UPDATE_START_GAP_MS = 60L * 60L * 1000L

/** Automatische Suche fällig? Nie gesucht, Abstand abgelaufen oder die Uhr wurde zurückgestellt. */
fun updateCheckDue(lastCheckMs: Long, nowMs: Long, gapMs: Long = UPDATE_START_GAP_MS): Boolean =
    lastCheckMs <= 0L || nowMs < lastCheckMs || nowMs - lastCheckMs >= gapMs

/** Jede gefundene Version meldet sich genau einmal per Benachrichtigung. */
fun shouldNotifyUpdate(version: String, notifiedVersion: String): Boolean = version.isNotBlank() && version != notifiedVersion

/** Was das System beim automatischen Installieren zulässt. */
enum class AutoInstallSupport {
    /** Android 12 oder neuer und „Unbekannte Apps installieren“ erlaubt: Installieren ohne Rückfrage ist möglich. */
    SILENT,
    /** Älteres Android: Das System fragt bei jedem Update nach. */
    CONFIRM,
    /** Die Erlaubnis „Unbekannte Apps installieren“ fehlt noch. */
    NEEDS_PERMISSION,
}

/** [sdkInt]: Android-API-Stufe. Ohne Rückfrage geht es erst ab Stufe 31 (Android 12). */
fun autoInstallSupport(sdkInt: Int, mayInstallPackages: Boolean): AutoInstallSupport = when {
    !mayInstallPackages -> AutoInstallSupport.NEEDS_PERMISSION
    sdkInt >= 31 -> AutoInstallSupport.SILENT
    else -> AutoInstallSupport.CONFIRM
}

/** Ehrlicher Hinweis unter dem Schalter „Updates automatisch laden und installieren“. */
fun autoInstallHint(support: AutoInstallSupport): String = when (support) {
    AutoInstallSupport.SILENT ->
        "Die App lädt und prüft das Update im Hintergrund. Android installiert es ohne Rückfrage, wenn das Gerät das zulässt. Sonst erscheint eine Meldung zum Bestätigen."
    AutoInstallSupport.CONFIRM ->
        "Die App lädt und prüft das Update im Hintergrund. Diese Android-Version fragt vor dem Installieren immer nach."
    AutoInstallSupport.NEEDS_PERMISSION ->
        "Android erlaubt dieser App das Installieren noch nicht. Bitte „Unbekannte Apps installieren“ für OpenMail erlauben."
}
