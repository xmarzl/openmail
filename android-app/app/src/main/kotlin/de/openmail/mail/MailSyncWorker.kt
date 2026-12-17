package de.openmail.mail

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import kotlinx.coroutines.CancellationException

/**
 * Prüft im Hintergrund auf neue Mails und zeigt Benachrichtigungen. Ein Lauf: eine Sitzungsabfrage und zwei
 * JMAP-Anfragen, danach Ende. Keine Dauerschleife. Ohne Anmeldung oder bei ausgeschaltetem Schalter passiert nichts.
 */
class MailSyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as OpenMailApp
        if (!app.settings.notificationsEnabled) return Result.success()
        val stored = runCatching { app.store.load() }.getOrNull() ?: return Result.success()
        if (stored.accessToken == null && stored.refreshToken == null) return Result.success()
        val mail = runCatching { app.policy.normalize(stored.serverUrl) }.getOrNull() ?: return Result.success()
        val issuer = runCatching { app.policy.normalize(stored.issuerUrl) }.getOrNull() ?: return Result.success()

        val jmap = JmapClient(app.http, mail, SessionTokenSource(app.store, app.oauth, issuer), app.policy)
        return try {
            val accounts = jmap.session().accounts
            val scan = jmap.scanUnread(accounts)
            handle(app, accounts, scan)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SessionRevokedException) {
            // Gerät abgemeldet oder gesperrt: nie wieder versuchen. Die Oberfläche zeigt beim Öffnen den Login.
            MailSync.cancel(applicationContext)
            Result.success()
        } catch (e: NetworkException) {
            Result.retry()
        } catch (e: ServerException) {
            Result.retry()
        }
    }

    private fun handle(app: OpenMailApp, accounts: List<JmapAccount>, scan: UnreadScan) {
        val canNotify = Notifications.canNotify(app)
        val byAccount = scan.mails.groupBy { it.accountId }
        for (account in accounts) {
            // Konten, die der Server nicht fehlerfrei beantwortet hat, bleiben unberührt.
            if (account.id !in scan.checked) continue
            val unread = byAccount[account.id].orEmpty().map { it.mail }
            if (unread.isEmpty()) Notifications.cancel(app, account.id)
            val fresh = app.detector.check(account.id, unread)
            if (fresh.isEmpty()) continue
            if (canNotify) Notifications.show(app, account.id, account.name, fresh)
            // Auch ohne Berechtigung merken, damit später nicht alles auf einmal erscheint.
            app.detector.markNotified(account.id, fresh.map { it.id })
        }
    }
}
