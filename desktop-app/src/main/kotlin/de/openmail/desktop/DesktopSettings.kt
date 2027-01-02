package de.openmail.desktop

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.Properties

/**
 * Einstellungen der App als einfache Datei im Datenordner. Nicht verschlüsselt: hier stehen keine Tokens und keine
 * Mailadressen. Nur Schalter, Prüfabstand und die zuletzt benutzten Anmeldefelder (Serveradressen, Client-ID).
 */
class DesktopSettings(private val file: File) {
    private val props = Properties()

    init {
        runCatching { if (file.exists()) file.inputStream().use { props.load(it) } }
    }

    /** Benachrichtigungen über neue Mails, solange die App läuft. */
    var notificationsEnabled: Boolean
        @Synchronized get() = props.getProperty(K_NOTIFY, "true") == "true"
        set(value) = put(K_NOTIFY to value.toString())

    /** Prüfabstand in Minuten. Erlaubt sind [ALLOWED_INTERVALS]. Andere Werte werden auf den nächsten erlaubten gesetzt. */
    var syncIntervalMinutes: Int
        @Synchronized get() = normalizeInterval(props.getProperty(K_INTERVAL)?.toIntOrNull() ?: DEFAULT_INTERVAL)
        set(value) = put(K_INTERVAL to normalizeInterval(value).toString())

    /** Farbschema: „system“, „light“ oder „dark“. */
    var theme: String
        @Synchronized get() = de.openmail.mail.normalizeTheme(props.getProperty(K_THEME))
        set(value) = put(K_THEME to de.openmail.mail.normalizeTheme(value))

    /** Sucht ohne Zutun nach neuen Versionen (höchstens einmal am Tag). Aus: nur die manuelle Suche. */
    var autoUpdateCheck: Boolean
        @Synchronized get() = props.getProperty(K_UPDATE_CHECK, "true") == "true"
        set(value) = put(K_UPDATE_CHECK to value.toString())

    /** Lädt eine gefundene Version von selbst und startet die Installation. Vorgabe aus. */
    var autoUpdateInstall: Boolean
        @Synchronized get() = props.getProperty(K_UPDATE_INSTALL, "false") == "true"
        set(value) = put(K_UPDATE_INSTALL to value.toString())

    /** Zeitpunkt der letzten automatischen Suche (Millisekunden). 0 = noch nie. */
    var lastUpdateCheck: Long
        @Synchronized get() = props.getProperty(K_UPDATE_LAST)?.toLongOrNull() ?: 0L
        set(value) = put(K_UPDATE_LAST to value.toString())

    val lastLoginMail: String @Synchronized get() = props.getProperty(K_LOGIN_MAIL, "")
    val lastLoginIssuer: String @Synchronized get() = props.getProperty(K_LOGIN_ISSUER, "")
    val lastLoginClientId: String @Synchronized get() = props.getProperty(K_LOGIN_CLIENT, "")

    /** Die Anmeldefelder wurden schon einmal gespeichert. Dann gelten auch leere Werte (bewusst leer). */
    val hasStoredLogin: Boolean @Synchronized get() = props.getProperty(K_LOGIN_SAVED) == "true"

    /** Merkt die tatsächlich benutzten Anmeldefelder. Keine Tokens. */
    fun saveLogin(mail: String, issuer: String, clientId: String) =
        put(K_LOGIN_MAIL to mail, K_LOGIN_ISSUER to issuer, K_LOGIN_CLIENT to clientId, K_LOGIN_SAVED to "true")

    @Synchronized
    private fun put(vararg pairs: Pair<String, String>) {
        pairs.forEach { props.setProperty(it.first, it.second) }
        // Erst in eine Nachbardatei, dann umbenennen: ein Absturz hinterlässt nie eine halbe Datei.
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.outputStream().use { props.store(it, "OpenMail") }
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        const val DEFAULT_INTERVAL = 5
        val ALLOWED_INTERVALS = listOf(1, 5, 15, 30)
        private const val K_THEME = "theme"
        private const val K_NOTIFY = "notifications_enabled"
        private const val K_INTERVAL = "sync_interval_minutes"
        private const val K_UPDATE_CHECK = "auto_update_check"
        private const val K_UPDATE_INSTALL = "auto_update_install"
        private const val K_UPDATE_LAST = "last_update_check"
        private const val K_LOGIN_MAIL = "last_login_mail"
        private const val K_LOGIN_ISSUER = "last_login_issuer"
        private const val K_LOGIN_CLIENT = "last_login_client_id"
        private const val K_LOGIN_SAVED = "last_login_saved"

        /** Nächster erlaubter Wert. Bei Gleichstand der kleinere. */
        fun normalizeInterval(minutes: Int): Int =
            ALLOWED_INTERVALS.minByOrNull { kotlin.math.abs(it - minutes) } ?: DEFAULT_INTERVAL
    }
}
