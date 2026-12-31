import Foundation
import BackgroundTasks
import UserNotifications
import OpenMailKern

/// Prüfung auf neue Mails im Hintergrund und die lokale Systemmeldung dazu.
///
/// iOS erlaubt ohne Push-Server keine verlässliche Abfrage: `BGAppRefreshTask` ist eine Bitte an das System.
/// Wann und ob iOS die App weckt, entscheidet iOS (Nutzung der App, Akku, Netz). Es kann Stunden dauern.
/// Die Meldung nennt nur die Anzahl. Kein Absender, kein Betreff, kein Inhalt.
enum MailCheck {
    static let taskId = "de.openmail.ios.refresh"
    private static let notificationId = "neue-nachrichten"

    /// Bittet iOS um den nächsten Lauf, frühestens in 15 Minuten.
    static func schedule() {
        let request = BGAppRefreshTaskRequest(identifier: taskId)
        request.earliestBeginDate = Date(timeIntervalSinceNow: 15 * 60)
        try? BGTaskScheduler.shared.submit(request)
    }

    static func cancel() {
        BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: taskId)
    }

    /// Beim Abmelden und bei Sperre: Zeitplan weg, gemerkte IDs weg, Meldungen weg.
    static func onLogout(_ env: AppEnvironment) {
        NewMailDetector(store: env.notified).clear()
        if env.isDemo { return }
        cancel()
        UNUserNotificationCenter.current().removeAllDeliveredNotifications()
        UNUserNotificationCenter.current().removeAllPendingNotificationRequests()
    }

    /// Ein Lauf: eine Sitzungsabfrage und höchstens zwei JMAP-Anfragen je Block. Liefert die Zahl der neuen Mails.
    /// Der erste Lauf je Konto merkt nur den Zustand und meldet nichts. Fehler beenden den Lauf still.
    @discardableResult
    static func run(_ env: AppEnvironment) async -> Int {
        guard env.settings.notificationsEnabled, let session = env.store.load(),
              let mail = URL(string: session.serverUrl), let issuer = URL(string: session.issuerUrl) else { return 0 }
        let oauth = OAuthClient(http: env.http, policy: env.policy)
        let tokens = SessionTokenSource(store: env.store, oauth: oauth, issuer: issuer)
        let client = JmapClient(http: env.http, base: mail, tokens: tokens, policy: env.policy)
        do {
            let accounts = try await client.session().accounts
            let scan = try await client.scanUnread(accounts)
            let detector = NewMailDetector(store: env.notified)
            var count = 0
            for account in accounts where scan.checked.contains(account.id) {
                let fresh = detector.check(accountId: account.id, unread: scan.mails.filter { $0.accountId == account.id }.map { $0.mail })
                if fresh.isEmpty { continue }
                count += fresh.count
                detector.markNotified(accountId: account.id, ids: fresh.map { $0.id })
            }
            if count > 0 && !env.isDemo { await notify(count) }
            return count
        } catch is SessionRevokedError {
            // Die Anmeldung ist am Server ungültig. Der Token-Speicher ist schon leer. Nicht weiter prüfen.
            onLogout(env)
            return 0
        } catch {
            return 0
        }
    }

    private static func notify(_ count: Int) async {
        let center = UNUserNotificationCenter.current()
        let settings = await center.notificationSettings()
        guard settings.authorizationStatus == .authorized || settings.authorizationStatus == .provisional else { return }
        let content = UNMutableNotificationContent()
        content.title = "OpenMail"
        content.body = newMailNotificationText(count: count)
        content.sound = .default
        try? await center.add(UNNotificationRequest(identifier: notificationId, content: content, trigger: nil))
    }
}
