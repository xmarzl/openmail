package de.openmail.mail

import android.content.Context
import android.content.SharedPreferences

/**
 * Einstellungen der App. Einfache `SharedPreferences`, nicht verschlüsselt: hier steht nichts Sensibles,
 * vor allem keine Tokens und keine Mailadressen.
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

    companion object {
        const val FILE = "openmail_settings"
        const val DEFAULT_INTERVAL = 15
        /** 15 Minuten ist das Minimum von WorkManager. */
        val ALLOWED_INTERVALS = listOf(15, 30, 60)
        private const val K_NOTIFY = "notifications_enabled"
        private const val K_INTERVAL = "sync_interval_minutes"

        /** Nächster erlaubter Wert. Bei Gleichstand der kleinere. */
        fun normalizeInterval(minutes: Int): Int =
            ALLOWED_INTERVALS.minByOrNull { kotlin.math.abs(it - minutes) } ?: DEFAULT_INTERVAL
    }
}
