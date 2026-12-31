import Foundation
import SwiftUI
import UIKit
import UserNotifications
import OpenMailKern

enum Route: Hashable {
    case reading
    case settings
    case unread
}

struct LoginState {
    var server = ""
    var issuer = ""
    var clientId = ""
    var busy = false
    var code: DeviceCode?
    var error: String?
    /// Hinweis nach Abmelden oder Sperre.
    var notice: String?
}

/// Zustand der Leseansicht. Die Wahl „Text-Ansicht“ gilt nur für die offene Mail.
struct ReadingState {
    var summary: EmailSummary?
    var detail: EmailDetail?
    var loading = false
    var preferText = false
    var headerOpen = false
    var expandedQuotes = Set<Int>()
}

struct ComposeState: Identifiable {
    let id = UUID()
    var title = "Neue Nachricht"
    var to = ""
    var cc = ""
    var subject = ""
    var body = ""
    var inReplyTo: String?
    var references: [String] = []
    var sending = false
    var error: String?
}

struct Snack: Identifiable, Equatable {
    let id = UUID()
    let text: String
    var undo = false
}

struct SharedFile: Identifiable {
    let id = UUID()
    let url: URL
}

/// Zustand und Abläufe der App. Ansichten halten keinen eigenen Zustand zu Mails, Auswahl oder Konten.
@MainActor
@Observable
final class MailModel {
    let env: AppEnvironment

    var loggedIn = false
    var login = LoginState()
    var path: [Route] = []
    var drawerOpen = false
    var accountsOpen = false

    var username = ""
    var accounts: [JmapAccount] = []
    var activeAccountId: String?
    var unreadByAccount: [String: Int] = [:]
    var boxes: [Mailbox] = []
    var currentBoxId: String?
    var messages: [EmailSummary] = []
    var total = 0
    var busy = false
    var selection = MailSelection()

    var reading = ReadingState()
    var pendingLink: String?
    var compose: ComposeState?
    var sharedFile: SharedFile?
    var snack: Snack?
    var unreadMails: [UnreadMail] = []
    var unreadLoading = false

    var notificationsEnabled = false
    var notificationsDenied = false
    var quota: QuotaText?
    var mailHost = ""
    var issuerHost = ""

    private var client: JmapClient?
    private var loginTask: Task<Void, Never>?
    private var snackTask: Task<Void, Never>?
    private var undo: (before: [EmailSummary], removed: [EmailSummary], accountId: String?)?

    init(env: AppEnvironment) {
        self.env = env
        let fields = initialLoginFields(stored: env.settings.loginFields, defaults: LoginFields(), hasStoredLogin: env.settings.hasStoredLogin)
        login.server = fields.server
        login.issuer = fields.issuer
        login.clientId = fields.clientId
        notificationsEnabled = env.settings.notificationsEnabled
    }

    // --- Abgeleitet ----------------------------------------------------------------------------------------------

    var currentBox: Mailbox? { boxes.first { $0.id == currentBoxId } }
    var trashId: String? { boxes.first { $0.role == "trash" }?.id }
    var inTrash: Bool { currentBox?.role == "trash" }
    var activeAccount: JmapAccount? { accounts.first { $0.id == activeAccountId } ?? accounts.first }
    var accountLabel: String { activeAccount?.name ?? username }
    var accountRowsList: [AccountRow] { accountRows(accounts, unread: unreadByAccount, activeId: activeAccount?.id) }
    var bellCount: Int { totalUnread(unreadByAccount) }
    var selectedMails: [EmailSummary] { messages.filter { selection.contains($0.id) } }
    var appVersion: String { Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "" }
    /// Eigene Adresse für „an mich“ und „Allen antworten“: das aktive Konto, sonst der Benutzername.
    var selfAddress: String { activeAccount?.name.contains("@") == true ? activeAccount!.name : username }

    // --- Start und Anmeldung -------------------------------------------------------------------------------------

    func start() async {
        if let session = env.store.load(), connect(session) {
            loggedIn = true
            await refresh()
            if notificationsEnabled && !env.isDemo { MailCheck.schedule() }
        }
        await applyDemoScreen()
    }

    private func connect(_ session: StoredSession) -> Bool {
        guard let mail = URL(string: session.serverUrl), let issuer = URL(string: session.issuerUrl),
              (try? env.policy.check(mail)) != nil, (try? env.policy.check(issuer)) != nil else {
            env.store.clear()
            return false
        }
        let oauth = OAuthClient(http: env.http, policy: env.policy)
        let tokens = SessionTokenSource(store: env.store, oauth: oauth, issuer: issuer)
        client = JmapClient(http: env.http, base: mail, tokens: tokens, policy: env.policy)
        mailHost = hostOf(mail)
        issuerHost = hostOf(issuer)
        return true
    }

    func startLogin() {
        guard !login.busy else { return }
        login.error = nil
        login.notice = nil
        login.busy = true
        let fields = LoginFields(server: login.server, issuer: login.issuer, clientId: login.clientId)
        loginTask = Task { [weak self] in
            guard let self else { return }
            do {
                let config = try LoginConfig.resolve(mail: fields.server, issuer: fields.issuer, clientId: fields.clientId, policy: self.env.policy)
                let oauth = OAuthClient(http: self.env.http, policy: self.env.policy)
                let setup = try await oauth.prepare(issuer: config.issuerURL, fixedClientId: config.clientId, clientName: "OpenMail iOS")
                let code = try await oauth.startDevice(setup.endpoints, clientId: setup.clientId, scope: setup.scope)
                self.login.code = code
                let tokens = try await oauth.awaitDevice(setup.endpoints, clientId: setup.clientId, code: code)
                let session = StoredSession(serverUrl: config.mailURL.absoluteString, issuerUrl: config.issuerURL.absoluteString,
                                            clientId: setup.clientId, accessToken: tokens.access, refreshToken: tokens.refresh)
                self.env.store.save(session)
                // Ohne gespeicherte Anmeldung kann die App nicht arbeiten. Dann lieber ehrlich abbrechen.
                guard self.env.store.load() != nil else {
                    self.login.code = nil
                    self.login.busy = false
                    self.login.error = "Die Anmeldung ließ sich nicht im Schlüsselbund speichern."
                    return
                }
                self.env.settings.saveLogin(fields)
                self.login.code = nil
                self.login.busy = false
                if self.connect(session) {
                    self.loggedIn = true
                    await self.refresh()
                    if self.notificationsEnabled && !self.env.isDemo { MailCheck.schedule() }
                }
            } catch is CancellationError {
                self.login.code = nil
                self.login.busy = false
            } catch {
                self.login.code = nil
                self.login.busy = false
                self.login.error = self.message(error)
            }
        }
    }

    func cancelLogin() {
        loginTask?.cancel()
        loginTask = nil
        login.code = nil
        login.busy = false
    }

    /// Öffnet die Anmeldeseite im Browser. Die Adresse kommt vom Server und läuft durch dieselbe Prüfung (nur HTTPS).
    func openVerification() {
        guard let code = login.code, let base = try? env.policy.normalize(login.issuer.trimmingCharacters(in: .whitespaces).isEmpty ? login.server : login.issuer),
              let url = try? env.policy.adopt(code.verificationUriComplete ?? code.verificationUri, base: base) else {
            login.error = "Die Adresse der Anmeldeseite ist ungültig."
            return
        }
        if env.isDemo { return }
        UIApplication.shared.open(url)
    }

    func logout() {
        endSession(notice: "Abgemeldet. Die Tokens sind auf diesem Gerät gelöscht.")
    }

    private func handleRevoked() {
        guard loggedIn else { return }
        endSession(notice: "Dieses Gerät ist am Server abgemeldet oder gesperrt. Bitte neu anmelden.")
    }

    private func endSession(notice: String) {
        env.store.clear()
        MailCheck.onLogout(env)
        clearAttachments()
        client = nil
        loggedIn = false
        path = []
        drawerOpen = false
        accountsOpen = false
        accounts = []
        unreadByAccount = [:]
        boxes = []
        messages = []
        total = 0
        selection = MailSelection()
        reading = ReadingState()
        pendingLink = nil
        compose = nil
        sharedFile = nil
        unreadMails = []
        quota = nil
        undo = nil
        snack = nil
        activeAccountId = nil
        currentBoxId = nil
        login.code = nil
        login.busy = false
        login.error = nil
        login.notice = notice
    }

    // --- Fehler --------------------------------------------------------------------------------------------------

    private func message(_ error: Error) -> String {
        if let e = error as? OpenMailError { return e.message }
        return "Unerwarteter Fehler (\(type(of: error)))"
    }

    /// Führt einen Ablauf aus. Sperre führt zur Anmeldung, andere Fehler erscheinen als Meldung am unteren Rand.
    @discardableResult
    private func run(showBusy: Bool = true, _ work: (JmapClient) async throws -> Void) async -> Bool {
        guard let client else { return false }
        if showBusy { busy = true }
        defer { if showBusy { busy = false } }
        do {
            try await work(client)
            return true
        } catch is SessionRevokedError {
            handleRevoked()
        } catch is CancellationError {
        } catch {
            show(message(error))
        }
        return false
    }

    func show(_ text: String, undo: Bool = false) {
        let s = Snack(text: text, undo: undo)
        snack = s
        snackTask?.cancel()
        snackTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: (undo ? 6 : 4) * 1_000_000_000)
            guard !Task.isCancelled, let self, self.snack == s else { return }
            self.snack = nil
            if undo { self.undo = nil }
        }
    }

    func dismissSnack() {
        snack = nil
    }

    // --- Liste ---------------------------------------------------------------------------------------------------

    func refresh() async {
        await run { client in
            let session = try await client.session()
            self.username = session.username
            self.accounts = session.accounts
            if self.activeAccountId == nil { self.activeAccountId = session.accountId }
            try await self.loadBoxes(client)
            try await self.loadMessages(client)
            self.unreadByAccount = (try? await client.unreadByAccount(session.accounts)) ?? self.unreadByAccount
        }
    }

    private func loadBoxes(_ client: JmapClient) async throws {
        boxes = sortMailboxes(try await client.mailboxes())
        if currentBox == nil { currentBoxId = (boxes.first { $0.role == "inbox" } ?? boxes.first)?.id }
    }

    private func loadMessages(_ client: JmapClient) async throws {
        guard let box = currentBoxId else {
            messages = []
            total = 0
            return
        }
        let page = try await client.emails(mailboxId: box, position: 0, limit: 50)
        messages = page.items
        total = page.total
        selection = selection.prune(messages.map { $0.id })
    }

    func loadMore() async {
        guard let box = currentBoxId, messages.count < total, !busy else { return }
        await run { client in
            let page = try await client.emails(mailboxId: box, position: self.messages.count, limit: 50)
            let known = Set(self.messages.map { $0.id })
            self.messages += page.items.filter { !known.contains($0.id) }
            self.total = page.total
        }
    }

    func selectBox(_ box: Mailbox) async {
        drawerOpen = false
        currentBoxId = box.id
        selection = MailSelection()
        messages = []
        total = 0
        await run { client in try await self.loadMessages(client) }
    }

    func selectAccount(_ account: JmapAccount) async {
        accountsOpen = false
        guard account.id != activeAccount?.id else { return }
        await switchAccount(account.id)
    }

    private func switchAccount(_ id: String) async {
        // „Rückgängig“ gilt nur im Konto, in dem gelöscht wurde.
        undo = nil
        if snack?.undo == true { snack = nil }
        activeAccountId = id
        currentBoxId = nil
        boxes = []
        messages = []
        total = 0
        selection = MailSelection()
        await run { client in
            await client.setActiveAccount(id)
            try await self.loadBoxes(client)
            try await self.loadMessages(client)
        }
    }

    // --- Mehrfachauswahl -----------------------------------------------------------------------------------------

    func startSelection(_ id: String) { selection = selection.start(id) }
    func toggleSelection(_ id: String) { selection = selection.toggle(id) }
    func clearSelection() { selection = selection.clear() }

    func selectAllMessages() {
        let all = messages.map { $0.id }
        selection = selection.allSelected(all) ? selection.clear() : selection.selectAll(all)
    }

    func markSelected() async {
        let chosen = selectedMails
        guard !chosen.isEmpty else { return }
        let seen = markAsSeenTarget(chosen)
        let ids = chosen.map { $0.id }
        selection = selection.clear()
        let ok = await run { client in try await client.setSeen(ids: ids, seen: seen) }
        if ok {
            let set = Set(ids)
            messages = messages.map { m in
                var m = m
                if set.contains(m.id) { m.seen = seen }
                return m
            }
        }
        await refreshCounts()
    }

    func deleteSelected() async {
        let chosen = selectedMails
        selection = selection.clear()
        await deleteMails(chosen)
    }

    /// Löscht in den Papierkorb (mit „Rückgängig“). Im Papierkorb oder ohne Papierkorb endgültig.
    func deleteMails(_ mails: [EmailSummary]) async {
        guard !mails.isEmpty else { return }
        let trash = trashId
        let permanent = trash == nil || mails.allSatisfy { $0.mailboxIds.contains(trash!) }
        let before = messages
        let ids = Set(mails.map { $0.id })
        withAnimation { messages.removeAll { ids.contains($0.id) } }
        total = max(total - mails.count, 0)
        let ok = await run(showBusy: false) { client in try await client.trashOrDestroy(mails, trashId: trash) }
        if ok {
            if permanent {
                undo = nil
                show("Endgültig gelöscht")
            } else {
                undo = (before, mails, activeAccount?.id)
                show(mails.count == 1 ? "Nachricht gelöscht" : "\(mails.count) Nachrichten gelöscht", undo: true)
            }
            await refreshCounts()
        } else if loggedIn {
            await run { client in try await self.loadMessages(client) }
        }
    }

    func undoDelete() async {
        guard let u = undo, u.accountId == activeAccount?.id else { return }
        undo = nil
        snack = nil
        let ok = await run { client in try await client.restore(u.removed) }
        if ok {
            let inBox = u.removed.filter { m in self.currentBoxId.map { m.mailboxIds.contains($0) } ?? false }
            withAnimation { messages = reinsertRows(before: u.before, current: messages, removed: inBox) }
            total += inBox.count
            await refreshCounts()
        }
    }

    private func refreshCounts() async {
        await run(showBusy: false) { client in
            self.boxes = sortMailboxes(try await client.mailboxes())
            self.unreadByAccount = (try? await client.unreadByAccount(self.accounts)) ?? self.unreadByAccount
        }
    }

    // --- Lesen ---------------------------------------------------------------------------------------------------

    func open(_ mail: EmailSummary) async {
        reading = ReadingState(summary: mail, loading: true)
        pendingLink = nil
        if path.last != .reading { path.append(.reading) }
        await run(showBusy: false) { client in
            var detail = try await client.email(id: mail.id)
            if !detail.seen {
                try await client.setSeen(id: mail.id, seen: true)
                detail.seen = true
                self.updateSeen(mail.id, true)
            }
            if self.reading.summary?.id == mail.id { self.reading.detail = detail }
        }
        if reading.summary?.id == mail.id { reading.loading = false }
        await refreshCounts()
    }

    private func updateSeen(_ id: String, _ seen: Bool) {
        if let i = messages.firstIndex(where: { $0.id == id }) { messages[i].seen = seen }
        if let i = unreadMails.firstIndex(where: { $0.mail.id == id }), seen { unreadMails.remove(at: i) }
    }

    func toggleSeenCurrent() async {
        guard let d = reading.detail else { return }
        let target = !d.seen
        let ok = await run(showBusy: false) { client in try await client.setSeen(id: d.id, seen: target) }
        if ok {
            if reading.detail?.id == d.id { reading.detail?.seen = target }
            updateSeen(d.id, target)
            await refreshCounts()
        }
    }

    func deleteCurrent() async {
        guard let d = reading.detail else { return }
        let summary = messages.first { $0.id == d.id } ?? reading.summary
            ?? EmailSummary(id: d.id, subject: d.subject, from: d.from, receivedAt: d.receivedAt, preview: "", seen: d.seen, hasAttachment: !d.attachments.isEmpty, mailboxIds: d.mailboxIds)
        closeReading()
        await deleteMails([summary])
    }

    func closeReading() {
        pendingLink = nil
        if path.last == .reading { path.removeLast() }
    }

    func toggleBodyView() { reading.preferText.toggle() }
    func toggleHeader() { reading.headerOpen.toggle() }

    func toggleQuote(_ index: Int) {
        if reading.expandedQuotes.contains(index) { reading.expandedQuotes.remove(index) } else { reading.expandedQuotes.insert(index) }
    }

    // --- Links ---------------------------------------------------------------------------------------------------

    /// Ein Tipp öffnet nie direkt. Er zeigt nur das volle Ziel. Erlaubt sind http, https und mailto.
    func askLink(_ url: String) {
        guard isAllowedLink(url) else {
            show("Dieser Link wird nicht geöffnet (nur http, https und mailto).")
            return
        }
        pendingLink = url
    }

    func dismissLink() { pendingLink = nil }

    func copyLink() {
        guard let url = pendingLink else { return }
        UIPasteboard.general.string = url
        pendingLink = nil
        show("Adresse kopiert")
    }

    /// „Öffnen“: Erst jetzt verlässt das Ziel die App. `mailto:` öffnet das eigene Schreiben-Fenster.
    func openLink() {
        guard let url = pendingLink else { return }
        pendingLink = nil
        guard isAllowedLink(url) else {
            show("Dieser Link wird nicht geöffnet (nur http, https und mailto).")
            return
        }
        if url.lowercased().hasPrefix("mailto:") {
            let addresses = mailtoAddresses(url)
            if addresses.isEmpty {
                show("Die Adresse ist ungültig.")
            } else {
                compose = ComposeState(to: addresses.joined(separator: ", "))
            }
            return
        }
        guard let target = URL(string: url), !env.isDemo else {
            if !env.isDemo { show("Die Adresse ist ungültig.") }
            return
        }
        UIApplication.shared.open(target)
    }

    // --- Schreiben -----------------------------------------------------------------------------------------------

    func newMessage() {
        compose = ComposeState()
    }

    func reply(all: Bool) {
        guard let d = reading.detail else { return }
        let draft = buildReply(d, me: selfAddress, all: all)
        compose = ComposeState(title: "Antwort", to: draft.to.map { $0.full() }.joined(separator: ", "), cc: draft.cc.map { $0.full() }.joined(separator: ", "),
                               subject: draft.subject, body: draft.body, inReplyTo: draft.inReplyTo, references: draft.references)
    }

    func send() async {
        guard var c = compose, !c.sending else { return }
        let to = parseAddresses(c.to)
        let cc = parseAddresses(c.cc)
        if to.ok.isEmpty {
            compose?.error = "Empfänger fehlt"
            return
        }
        if let bad = (to.bad + cc.bad).first {
            compose?.error = "Ungültige Adresse: \(bad)"
            return
        }
        c.sending = true
        c.error = nil
        compose = c
        let mail = OutgoingMail(to: to.ok, cc: cc.ok, subject: c.subject, body: c.body, inReplyTo: c.inReplyTo, references: c.references)
        guard let client else { return }
        do {
            try await client.send(mail)
            compose = nil
            show("Nachricht gesendet")
            await refreshCounts()
            if currentBox?.role == "sent" { await run { client in try await self.loadMessages(client) } }
        } catch is SessionRevokedError {
            handleRevoked()
        } catch {
            compose?.sending = false
            compose?.error = message(error)
        }
    }

    // --- Anhänge -------------------------------------------------------------------------------------------------

    private var attachmentDir: URL {
        FileManager.default.urls(for: .cachesDirectory, in: .userDomainMask)[0].appendingPathComponent("anhaenge", isDirectory: true)
    }

    /// Lädt den Anhang in den Cache der App und übergibt ihn dem Teilen-Blatt des Systems. Die App öffnet ihn nie selbst.
    func openAttachment(_ attachment: Attachment) async {
        let dir = attachmentDir
        let file = dir.appendingPathComponent(safeFileName(attachment.name))
        let ok = await run { client in
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            let data = try await client.download(attachment)
            try data.write(to: file, options: [.atomic, .completeFileProtection])
        }
        if ok { sharedFile = SharedFile(url: file) }
    }

    private func clearAttachments() {
        try? FileManager.default.removeItem(at: attachmentDir)
    }

    // --- Neue Nachrichten über alle Konten -----------------------------------------------------------------------

    func showUnread() async {
        accountsOpen = false
        if path.last != .unread { path.append(.unread) }
        unreadLoading = true
        await run(showBusy: false) { client in
            self.unreadMails = try await client.unreadMails(self.accounts, perAccount: 20)
        }
        unreadLoading = false
    }

    /// Öffnet die Mail im richtigen Konto.
    func openUnread(_ item: UnreadMail) async {
        if item.accountId != activeAccount?.id { await switchAccount(item.accountId) }
        await open(item.mail)
    }

    // --- Einstellungen -------------------------------------------------------------------------------------------

    func showSettings() async {
        drawerOpen = false
        if path.last != .settings { path.append(.settings) }
        await refreshNotificationState()
        guard let session = env.store.load(), let mail = URL(string: session.serverUrl), let issuer = URL(string: session.issuerUrl) else { return }
        // Eigener Client ohne Kontowahl: zeigt den Speicher des Hauptkontos und stellt das aktive Konto nie um.
        let tokens = SessionTokenSource(store: env.store, oauth: OAuthClient(http: env.http, policy: env.policy), issuer: issuer)
        let own = JmapClient(http: env.http, base: mail, tokens: tokens, policy: env.policy)
        do {
            quota = formatQuota(try await own.quota())
        } catch is SessionRevokedError {
            handleRevoked()
        } catch {
            quota = nil
        }
    }

    private func refreshNotificationState() async {
        guard !env.isDemo else { return }
        let status = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
        notificationsDenied = status == .denied
        if status == .denied && notificationsEnabled { setNotifications(false) }
    }

    private func setNotifications(_ on: Bool) {
        notificationsEnabled = on
        env.settings.notificationsEnabled = on
        guard !env.isDemo else { return }
        if on { MailCheck.schedule() } else { MailCheck.cancel() }
    }

    /// Die Berechtigung fragt die App erst, wenn der Nutzer den Schalter einschaltet.
    func toggleNotifications(_ on: Bool) async {
        guard on else {
            setNotifications(false)
            return
        }
        if env.isDemo {
            setNotifications(true)
            return
        }
        let granted = (try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge])) ?? false
        notificationsDenied = !granted
        setNotifications(granted)
        if granted { await MailCheck.run(env) }
    }

    func checkNow() async {
        show("Prüfung gestartet")
        await MailCheck.run(env)
        await refresh()
    }

    func openSystemSettings() {
        guard let url = URL(string: UIApplication.openSettingsURLString) else { return }
        UIApplication.shared.open(url)
    }

    // --- Demo ----------------------------------------------------------------------------------------------------

    /// Nur Demo-Modus (Debug-Build): springt nach dem Start direkt in eine Ansicht, für Bildschirmfotos ohne Bedienung.
    private func applyDemoScreen() async {
        #if DEBUG
        guard env.isDemo, let screen = env.demoScreen else { return }
        switch screen {
        case "code":
            login.server = "mail.example.test"
            startLogin()
        case "anmeldung":
            login.server = ""
        case "schluesselbund":
            login.notice = KeychainStore.selfTest()
        case "menue":
            drawerOpen = true
        case "konten":
            accountsOpen = true
        case "auswahl":
            if messages.count > 2 { selection = MailSelection([messages[1].id, messages[2].id]) }
        case "lesen-html", "lesen-text", "link":
            if let m = messages.first(where: { $0.id == "m4" }) { await open(m) }
            if screen == "lesen-text" { reading.preferText = true }
            if screen == "link" { askLink("https://fotos.example.test/album?nr=48") }
        case "lesen-zitat":
            if let m = messages.first(where: { $0.id == "m2" }) { await open(m) }
        case "lesen-anhang":
            if let m = messages.first(where: { $0.id == "m1" }) { await open(m) }
        case "schreiben":
            if let m = messages.first(where: { $0.id == "m2" }) { await open(m) }
            reply(all: true)
            let quoted = compose?.body ?? ""
            compose?.body = "Hallo Bernd,\n\nDonnerstag um 14 Uhr passt.\n\nGruß\nAlice" + quoted
        case "neu":
            newMessage()
        case "einstellungen":
            await showSettings()
        case "neue":
            await showUnread()
        case "geloescht":
            if let m = messages.first(where: { $0.id == "m5" }) { await deleteMails([m]) }
        default:
            break
        }
        #endif
    }
}
