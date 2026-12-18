package de.openmail.mail

import android.content.Context
import android.content.SharedPreferences

/**
 * Einstellungen der App. Einfache `SharedPreferences`, nicht verschlüsselt: hier stehen keine Tokens und keine
 * Mailadressen. Nur die zuletzt benutzten Anmeldefelder (Serveradressen, Client-ID) liegen hier, damit sie nach
 * Updates und Abmeldung wieder vorbelegt sind.
 */
class AppSettings(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE))

    /** Benachrichtigungen über neue Mails. Aus: keine Hintergrundprüfung. */
    var notificationsEnabled: Boolean
        get() = prefs.getBoolean(K_NOTIFY, true)
        set(value) { prefs.edit().putBoolean(K_NOTIFY, value).apply() }

    /** Prüfabstand in Minuten. Erlaubt sind [ALLOWED_INTERVALS]. Andere Werte werden auf den nächsten erlaubten gesetzt. */
    var syncIntervalMinutes: Int
        get() = normalizeInterval(prefs.getInt(K_INTERVAL, DEFAULT_INTERVAL))
        set(value) { prefs.edit().putInt(K_INTERVAL, normalizeInterval(value)).apply() }

    /** Zuletzt benutzter Mailserver (JMAP) der Anmeldeseite. Leer = nie gesetzt. */
    val lastLoginMail: String get() = prefs.getString(K_LOGIN_MAIL, "") ?: ""

    /** Zuletzt benutzter Anmeldeserver. Leer heißt nach [hasStoredLogin]: der Mailserver meldet selbst an. */
    val lastLoginIssuer: String get() = prefs.getString(K_LOGIN_ISSUER, "") ?: ""

    /** Zuletzt benutzte Client-ID. Leer heißt nach [hasStoredLogin]: dynamisch registrieren. */
    val lastLoginClientId: String get() = prefs.getString(K_LOGIN_CLIENT, "") ?: ""

    /** Die Anmeldefelder wurden schon einmal gespeichert. Dann gelten auch leere Werte (bewusst leer). */
    val hasStoredLogin: Boolean get() = prefs.getBoolean(K_LOGIN_SAVED, false)

    /** Merkt die tatsächlich benutzten Anmeldefelder. Keine Tokens. */
    fun saveLogin(mail: String, issuer: String, clientId: String) {
        prefs.edit()
            .putString(K_LOGIN_MAIL, mail)
            .putString(K_LOGIN_ISSUER, issuer)
            .putString(K_LOGIN_CLIENT, clientId)
            .putBoolean(K_LOGIN_SAVED, true)
            .apply()
    }

    companion object {
        const val FILE = "openmail_settings"
        const val DEFAULT_INTERVAL = 15
        /** 15 Minuten ist das Minimum von WorkManager. */
        val ALLOWED_INTERVALS = listOf(15, 30, 60)
        private const val K_NOTIFY = "notifications_enabled"
        private const val K_INTERVAL = "sync_interval_minutes"
        private const val K_LOGIN_MAIL = "last_login_mail"
        private const val K_LOGIN_ISSUER = "last_login_issuer"
        private const val K_LOGIN_CLIENT = "last_login_client_id"
        private const val K_LOGIN_SAVED = "last_login_saved"

        /** Nächster erlaubter Wert. Bei Gleichstand der kleinere. */
        fun normalizeInterval(minutes: Int): Int =
            ALLOWED_INTERVALS.minByOrNull { kotlin.math.abs(it - minutes) } ?: DEFAULT_INTERVAL
    }
}
