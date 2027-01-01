package de.openmail.mail

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

/**
 * Benachrichtigungen über neue Mails. Auf dem Sperrbildschirm steht nur „Neue Nachricht“ (öffentliche Ersatzversion).
 * Absender und Betreff zeigt nur die private Version. Nie Textkörper, nie Logs.
 */
object Notifications {
    const val CHANNEL_ID = "neue_nachrichten"
    private const val CHANNEL_NAME = "Neue Nachrichten"
    /** Bis zu so viele Zeilen zeigt die Sammelbenachrichtigung (Android kürzt ohnehin). */
    const val MAX_LINES = 5

    // --- Reine Textlogik (ohne Android, per Unit-Test geprüft) -------------------------------------------------

    /** „1 neue Nachricht“ / „3 neue Nachrichten“. */
    fun summaryText(count: Int): String = if (count == 1) "1 neue Nachricht" else "$count neue Nachrichten"

    /** Text der öffentlichen Ersatzversion: verrät nur, dass etwas da ist (und bei mehreren, wie viele). */
    fun publicText(count: Int): String = if (count == 1) "Neue Nachricht" else summaryText(count)

    /** Eine Zeile „Absender: Betreff“, einzeilig und gekürzt. */
    fun lineFor(mail: EmailSummary): String {
        val who = mail.from.firstOrNull()?.display().orEmpty().clean().ifEmpty { "Unbekannt" }
        val subject = mail.subject.clean().ifEmpty { "(ohne Betreff)" }
        return "$who: $subject".take(MAX_LINE_CHARS)
    }

    /** Stabile Benachrichtigungs-ID je Konto (eine Meldung je Konto, neue ersetzt alte). */
    fun idFor(accountId: String): Int = 0x4F4D0000 or (accountId.hashCode() and 0xFFFF)

    /** Text der Meldung über ein gefundenes Update. Nur die Versionsnummer, sonst nichts. */
    fun updateAvailableText(version: String): String = "OpenMail ${version.clean().take(MAX_VERSION_CHARS)} kann installiert werden."

    /** Text der Meldung, wenn das Update geladen und geprüft ist und Android noch eine Bestätigung braucht. */
    fun updateReadyText(): String = "Geladen und geprüft. Tippen zum Installieren."

    /**
     * Hinweis unter dem Schalter, ob Android die Hintergrundprüfung bremst. Null = kein Hinweis (Benachrichtigungen aus).
     */
    fun backgroundHint(notificationsOn: Boolean, batteryUnrestricted: Boolean): String? = when {
        !notificationsOn -> null
        batteryUnrestricted -> "Hintergrundprüfung: Android schränkt OpenMail nicht ein."
        else -> "Android spart bei OpenMail Akku. Dann kommen Benachrichtigungen oft erst, wenn die App geöffnet wird. " +
            "Für pünktliche Benachrichtigungen das Akku-Sparen für OpenMail ausschalten."
    }

    private const val MAX_VERSION_CHARS = 32
    private const val MAX_LINE_CHARS = 160
    private fun String.clean() = replace(Regex("[\\p{Cntrl}\\s]+"), " ").trim()

    // --- Android -----------------------------------------------------------------------------------------------

    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(CHANNEL_ID, CHANNEL_NAME, NotificationManager.IMPORTANCE_HIGH).apply {
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannel(channel)
    }

    /** Android nimmt die App vom Akku-Sparen aus (Doze, App-Standby). Bei einem Fehler: unbekannt, also kein Hinweis. */
    fun batteryUnrestricted(context: Context): Boolean = runCatching {
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) ?: true
    }.getOrDefault(true)

    /** Berechtigung (ab Android 13) erteilt und Benachrichtigungen für die App nicht abgeschaltet. */
    fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    /**
     * Zeigt für [accountName] eine Meldung über [mails] (neueste zuerst). Eine Mail: Absender und Betreff.
     * Mehrere: Sammelmeldung „n neue Nachrichten“ mit Konto als Untertitel. Ohne Berechtigung passiert nichts.
     */
    @SuppressLint("MissingPermission")
    fun show(context: Context, accountId: String, accountName: String, mails: List<EmailSummary>) {
        if (mails.isEmpty() || !canNotify(context)) return
        ensureChannel(context)
        val id = idFor(accountId)
        val open = PendingIntent.getActivity(
            context, id,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val public = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mail)
            .setContentTitle(publicText(mails.size))
            .build()
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mail)
            .setSubText(accountName)
            .setCategory(NotificationCompat.CATEGORY_EMAIL)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(public)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(false)
        if (mails.size == 1) {
            val m = mails.single()
            builder.setContentTitle(m.from.firstOrNull()?.display().orEmpty().clean().ifEmpty { "Unbekannt" })
                .setContentText(m.subject.clean().ifEmpty { "(ohne Betreff)" })
        } else {
            val style = NotificationCompat.InboxStyle().setSummaryText(accountName)
            mails.take(MAX_LINES).forEach { style.addLine(lineFor(it)) }
            builder.setContentTitle(summaryText(mails.size))
                .setContentText(accountName)
                .setStyle(style)
        }
        NotificationManagerCompat.from(context).notify(id, builder.build())
    }

    /** Nimmt die Meldung eines Kontos weg (z. B. wenn es dort nichts Ungelesenes mehr gibt). */
    fun cancel(context: Context, accountId: String) {
        NotificationManagerCompat.from(context).cancel(idFor(accountId))
    }

    /** Alle Meldungen der App (Abmeldung). */
    fun cancelAll(context: Context) {
        NotificationManagerCompat.from(context).cancelAll()
    }

    // --- Updates -----------------------------------------------------------------------------------------------

    const val UPDATE_CHANNEL_ID = "updates"
    const val UPDATE_NOTIFICATION_ID = 0x4F4E0001
    /** Zusatz im Intent der Update-Meldung: Die App öffnet die Update-Karte. Enthält nie Mail-Daten. */
    const val EXTRA_OPEN = "de.openmail.mail.OPEN"
    const val OPEN_UPDATES = "updates"

    private fun ensureUpdateChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel(UPDATE_CHANNEL_ID, "Updates", NotificationManager.IMPORTANCE_LOW))
    }

    @SuppressLint("MissingPermission")
    private fun showUpdate(context: Context, title: String, text: String, open: PendingIntent) {
        if (!canNotify(context)) return
        ensureUpdateChannel(context)
        val n = NotificationCompat.Builder(context, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_mail)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .build()
        NotificationManagerCompat.from(context).notify(UPDATE_NOTIFICATION_ID, n)
    }

    private fun openUpdates(context: Context): PendingIntent = PendingIntent.getActivity(
        context, UPDATE_NOTIFICATION_ID,
        Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN, OPEN_UPDATES)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** „Update verfügbar“: Tippen öffnet die App bei der Update-Karte. Ohne Berechtigung passiert nichts. */
    fun showUpdateAvailable(context: Context, version: String) =
        showUpdate(context, "Update verfügbar", updateAvailableText(version), openUpdates(context))

    /** Das Update ist geladen und geprüft, Android verlangt eine Bestätigung: Tippen öffnet die Rückfrage des Systems. */
    fun showUpdateReady(context: Context, confirm: Intent) = showUpdate(
        context, "Update bereit", updateReadyText(),
        PendingIntent.getActivity(context, UPDATE_NOTIFICATION_ID + 1, confirm, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
    )

    fun showUpdateFailed(context: Context) =
        showUpdate(context, "Update nicht installiert", "Bitte in der App erneut versuchen.", openUpdates(context))

    fun showUpdated(context: Context, version: String) =
        showUpdate(context, "OpenMail aktualisiert", "Version ${version.clean().take(MAX_VERSION_CHARS)} ist installiert.", openUpdates(context))

    fun cancelUpdate(context: Context) {
        NotificationManagerCompat.from(context).cancel(UPDATE_NOTIFICATION_ID)
    }
}
