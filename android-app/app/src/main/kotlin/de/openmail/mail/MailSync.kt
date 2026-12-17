package de.openmail.mail

import android.content.Context
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Steuerung der Hintergrundprüfung (WorkManager, kein Google-Push). Das Minimum von 15 Minuten setzt Android.
 * Die Oberfläche ruft diese Funktionen. Nach Anmeldung und beim Einschalten: [schedule]. Beim Ausschalten: [cancel].
 */
object MailSync {
    const val WORK_NAME = "openmail_mail_sync"
    const val WORK_NAME_NOW = "openmail_mail_sync_now"

    private val needsNetwork = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** Legt die regelmäßige Prüfung an oder ändert den Abstand. Der laufende Zeitplan wird dabei ersetzt, nicht verdoppelt. */
    fun schedule(context: Context, intervalMinutes: Int) {
        val minutes = AppSettings.normalizeInterval(intervalMinutes).toLong()
        val request = PeriodicWorkRequestBuilder<MailSyncWorker>(minutes, TimeUnit.MINUTES)
            .setConstraints(needsNetwork)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** Beendet die regelmäßige und eine eventuell wartende einmalige Prüfung. */
    fun cancel(context: Context) {
        val wm = WorkManager.getInstance(context.applicationContext)
        wm.cancelUniqueWork(WORK_NAME)
        wm.cancelUniqueWork(WORK_NAME_NOW)
    }

    /** Einmalige Prüfung sofort (Knopf „Jetzt prüfen“). Läuft nur mit Netz. */
    fun runNow(context: Context) {
        val request = OneTimeWorkRequestBuilder<MailSyncWorker>().setConstraints(needsNetwork).build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(WORK_NAME_NOW, ExistingWorkPolicy.REPLACE, request)
    }

    /** Abmeldung: Prüfung beenden, gemerkte Mail-IDs vergessen, angezeigte Benachrichtigungen entfernen. */
    fun onLogout(context: Context) {
        cancel(context)
        val app = context.applicationContext as OpenMailApp
        app.detector.clear()
        Notifications.cancelAll(app)
    }
}
