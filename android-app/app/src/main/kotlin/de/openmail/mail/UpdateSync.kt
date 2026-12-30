package de.openmail.mail

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.core.content.IntentCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Automatische Update-Suche im Hintergrund: höchstens einmal täglich, nur mit Netz, ohne Token.
 * Abschaltbar in den Einstellungen ([AppSettings.autoUpdateCheck]). Die manuelle Suche bleibt davon unberührt.
 */
object UpdateSync {
    const val WORK_NAME = "openmail_update_check"
    private const val INTERVAL_HOURS = 24L

    /** Legt die tägliche Suche an. Ein bestehender Zeitplan bleibt, damit ein App-Start die Frist nicht neu beginnt. */
    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<UpdateWorker>(INTERVAL_HOURS, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .setInitialDelay(INTERVAL_HOURS, TimeUnit.HOURS)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
    }

    /** Zielordner der geladenen APK. Nur dieser Ordner ist für den Installer freigegeben (`file_paths.xml`). */
    fun updateDir(context: Context): File = File(context.cacheDir, "updates")
}

/**
 * Ein Lauf: eine Abfrage bei der Update-Quelle. Gefunden: Benachrichtigung „Update verfügbar“ (je Version einmal).
 * Mit [AppSettings.autoUpdateInstall] lädt und prüft der Lauf die APK und übergibt sie dem System, aber nur,
 * wenn die App gerade nicht offen ist (das Installieren beendet die App).
 */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as OpenMailApp
        val settings = app.settings
        if (!settings.autoUpdateCheck) return Result.success()
        val result = try {
            app.updater.check(BuildConfig.VERSION_NAME)
        } catch (e: CancellationException) {
            throw e
        } catch (e: NetworkException) {
            return Result.retry()
        } catch (e: Exception) {
            // Kein Release, GitHub bremst, Antwort unlesbar: morgen wieder. Keine Meldung, kein Log.
            return Result.success()
        }
        settings.lastUpdateCheckAt = System.currentTimeMillis()
        val info = (result as? UpdateResult.Available)?.info ?: return Result.success()

        if (settings.autoUpdateInstall && !app.inForeground) {
            try {
                val dir = UpdateSync.updateDir(app).apply { deleteRecursively(); mkdirs() }
                val target = File(dir, safeFileName(info.apkName))
                app.updater.download(info, target)
                withContext(Dispatchers.IO) { UpdateInstaller.install(app, target) }
                return Result.success()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Laden, Prüfsumme oder Übergabe gescheitert: wie ohne Schalter nur melden.
            }
        }
        if (shouldNotifyUpdate(info.version, settings.notifiedUpdateVersion)) {
            Notifications.showUpdateAvailable(app, info.version)
            settings.notifiedUpdateVersion = info.version
        }
        return Result.success()
    }
}

/**
 * Übergibt eine geladene und geprüfte APK über eine Installer-Sitzung an Android.
 * Ab Android 12 bittet die Sitzung um Installieren ohne Rückfrage. Android gewährt das nur, wenn die App sich selbst
 * aktualisiert, der Signierschlüssel gleich ist und „Unbekannte Apps installieren“ erlaubt wurde.
 * In jedem anderen Fall meldet Android „Bestätigung nötig“ und [UpdateInstallReceiver] zeigt die Rückfrage.
 */
object UpdateInstaller {
    const val ACTION_STATUS = "de.openmail.mail.UPDATE_STATUS"

    fun install(context: Context, apk: File) {
        val installer = context.packageManager.packageInstaller
        // Alte, nie bestätigte Sitzungen dieser App aufräumen.
        installer.mySessions.forEach { runCatching { installer.abandonSession(it.sessionId) } }
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(apk.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        try {
            installer.openSession(id).use { session ->
                session.openWrite("openmail.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val status = Intent(context, UpdateInstallReceiver::class.java).setAction(ACTION_STATUS)
                // Android trägt das Ergebnis in den Intent ein, deshalb veränderlich. Der Empfänger ist nicht exportiert.
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
                session.commit(PendingIntent.getBroadcast(context, id, status, flags).intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(id) }
            throw e
        }
    }
}

/** Ergebnis der Installer-Sitzung. Braucht Android eine Bestätigung, öffnet die App sie (offen) oder meldet sie (Hintergrund). */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != UpdateInstaller.ACTION_STATUS) return
        val app = context.applicationContext as OpenMailApp
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java) ?: return
                // Nur die Rückfrage des Systems, nie ein Ziel in der eigenen App.
                if (confirm.component?.packageName == context.packageName) return
                if (app.inForeground) {
                    runCatching { context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { Notifications.showUpdateReady(context, confirm) }
                } else {
                    Notifications.showUpdateReady(context, confirm)
                }
            }
            else -> Notifications.showUpdateFailed(context)
        }
    }
}

/** Nach einem Update der App: Zeitpläne neu anlegen und (bei automatischem Installieren) kurz melden, was geschehen ist. */
class AppUpdatedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.applicationContext as OpenMailApp
        val settings = app.settings
        Notifications.cancelUpdate(context)
        UpdateSync.updateDir(context).deleteRecursively()
        if (settings.autoUpdateCheck) UpdateSync.schedule(context)
        if (settings.notificationsEnabled) MailSync.schedule(context, settings.syncIntervalMinutes)
        if (settings.autoUpdateInstall) Notifications.showUpdated(context, BuildConfig.VERSION_NAME)
    }
}
