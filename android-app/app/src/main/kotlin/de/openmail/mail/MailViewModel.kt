package de.openmail.mail

import android.app.Application
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import okhttp3.HttpUrl
import java.io.File

sealed interface Screen {
    data object Login : Screen
    /** Startansicht: Nachrichtenliste des gewählten Ordners im aktiven Konto. */
    data object Messages : Screen
    data class Reading(val id: String) : Screen
    data class Composing(val draft: OutgoingMail?) : Screen
    data object Settings : Screen
    /** „Neue Nachrichten“: ungelesene Mails über alle Konten (Glocke). */
    data object Unread : Screen
}

/** Stand der Einstellungen für die Oberfläche. [notificationsOn] gilt nur, wenn Schalter an UND Android es erlaubt. */
data class SettingsUi(
    val notificationsOn: Boolean = false,
    val intervalMinutes: Int = AppSettings.DEFAULT_INTERVAL,
    /** Der Nutzer hat die Berechtigung abgelehnt: die Oberfläche zeigt den Hinweis, wo man sie erlaubt. */
    val permissionDenied: Boolean = false,
    /** Android nimmt die App vom Akku-Sparen aus. Ohne das verschiebt Android die Hintergrundprüfung oft um Stunden. */
    val batteryUnrestricted: Boolean = true,
    /** Farbschema: „system“, „light“ oder „dark“ ([AppSettings.theme]). */
    val theme: String = AppSettings.THEME_SYSTEM,
    /** Automatisch nach Updates suchen (täglich im Hintergrund und beim App-Start). */
    val autoUpdateCheck: Boolean = true,
    /** Gefundene Updates automatisch laden und installieren. */
    val autoUpdateInstall: Boolean = false,
    /** Was Android beim automatischen Installieren zulässt (Hinweistext unter dem Schalter). */
    val installSupport: AutoInstallSupport = AutoInstallSupport.NEEDS_PERMISSION,
)

/** Zustand der Leseansicht. Wird beim Öffnen einer Mail zurückgesetzt. */
data class ReadingUi(
    /** Text-Ansicht statt der Original-Ansicht (HTML), wenn die Mail beide Teile hat. Vorgabe: HTML. */
    val showText: Boolean = false,
    /** Aufgeklappte lange Zitate (Index des Abschnitts aus [segmentBody]). */
    val expandedQuotes: Set<Int> = emptySet(),
    val recipientsOpen: Boolean = false,
    /** Angetippter Link. Die Oberfläche zeigt das vollständige Ziel und öffnet erst nach Bestätigung. */
    val pendingLink: String? = null,
    /** Der Nutzer hat für diese Mail „Bilder laden“ getippt: Bilder aus dem Internet (nur HTTPS) sind erlaubt. */
    val remoteImages: Boolean = false,
    /** Geladene eingebettete Bilder dieser Mail: Content-ID zu `data:`-Adresse. Kommen vom eigenen Mailserver. */
    val inlineData: Map<String, String> = emptyMap(),
)

data class LoginState(
    val server: String = BuildConfig.DEFAULT_MAIL_URL,
    val issuer: String = BuildConfig.DEFAULT_ISSUER_URL,
    val clientId: String = BuildConfig.DEFAULT_CLIENT_ID,
    val busy: Boolean = false,
    val code: DeviceCode? = null,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val current: String) : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val info: UpdateInfo) : UpdateState
    data class Failed(val message: String) : UpdateState
}

data class UiState(
    val screen: Screen = Screen.Login,
    val login: LoginState = LoginState(),
    val username: String = "",
    val accounts: List<JmapAccount> = emptyList(),
    val activeAccountId: String? = null,
    val boxes: List<Mailbox> = emptyList(),
    val currentBox: Mailbox? = null,
    val messages: List<EmailSummary> = emptyList(),
    val total: Int = 0,
    val selection: MailSelection = MailSelection(),
    /** Nach „Rückgängig“: Zeile, zu der die Liste scrollt (danach null). */
    val scrollToId: String? = null,
    /** Ungelesene Mails im Posteingang je Konto (Konto-ID). Fehlende Konten: Zahl unbekannt. */
    val unreadByAccount: Map<String, Int> = emptyMap(),
    val unreadMails: List<UnreadMail> = emptyList(),
    val unreadLoading: Boolean = false,
    val quota: QuotaInfo? = null,
    val quotaLoaded: Boolean = false,
    val settings: SettingsUi = SettingsUi(),
    val mailHost: String = "",
    val issuerHost: String = "",
    val detail: EmailDetail? = null,
    /** Ordner, für den gerade die Rückfrage „endgültig löschen?“ offen ist. */
    val confirmEmptyBoxId: String? = null,
    /** Signatur des aktiven Kontos vom Server. Leer: keine. [signatureKey] zählt hoch, wenn sie neu vom Server kommt. */
    val signature: String = "",
    val signatureKey: Int = 0,
    val reading: ReadingUi = ReadingUi(),
    val busy: Boolean = false,
    val error: String? = null,
    val info: String? = null,
    val update: UpdateState = UpdateState.Idle,
)

sealed interface UiEvent {
    data class OpenAttachment(val uri: Uri, val mime: String) : UiEvent
    data class OpenUrl(val url: String) : UiEvent
    data class InstallApk(val uri: Uri) : UiEvent
    /** Meldung nach dem Löschen. [undoable]: die Oberfläche zeigt „Rückgängig“ und ruft [MailViewModel.undoDelete]. */
    data class Deleted(val text: String, val undoable: Boolean) : UiEvent
    /** Eine offene „Rückgängig“-Meldung ist nicht mehr gültig (Kontowechsel, Abmeldung). */
    data object DismissUndo : UiEvent
}

/** So viele ungelesene Mails je Konto zeigt „Neue Nachrichten“ (die Plakette der Glocke zählt alle). */
private const val UNREAD_LIST_PER_ACCOUNT = 50

/** Zuletzt gelöschte Mails samt Konto, damit „Rückgängig“ nie im falschen Konto wirkt. */
private class DeletedBatch(val accountId: String?, val items: List<EmailSummary>)

class MailViewModel(app: Application) : AndroidViewModel(app) {
    private val container = app as OpenMailApp
    private val store = container.store
    private val policy = container.policy
    private val settings = container.settings

    private val _state = MutableStateFlow(UiState(login = storedLoginState(), settings = SettingsUi(theme = settings.theme)))
    val state: StateFlow<UiState> = _state.asStateFlow()
    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events

    private var jmap: JmapClient? = null
    private var tokenSource: SessionTokenSource? = null
    private var mailBase: HttpUrl? = null
    private var issuerBase: HttpUrl? = null
    private var loginJob: Job? = null
    private var lastDeleted: DeletedBatch? = null
    /** Zählt Konto- und Ordnerwechsel. Späte Antworten einer alten Ansicht werden verworfen. */
    private var viewKey = 0
    private var pending = 0

    /** Anmeldefelder: zuletzt benutzte Werte, sonst die Vorgaben aus dem Build. */
    private fun storedLoginState(): LoginState {
        val (mail, issuer, clientId) = initialLoginFields(
            stored = Triple(settings.lastLoginMail, settings.lastLoginIssuer, settings.lastLoginClientId),
            defaults = Triple(BuildConfig.DEFAULT_MAIL_URL, BuildConfig.DEFAULT_ISSUER_URL, BuildConfig.DEFAULT_CLIENT_ID),
            hasStoredLogin = settings.hasStoredLogin,
        )
        return LoginState(server = mail, issuer = issuer, clientId = clientId)
    }

    init {
        val stored = runCatching { store.load() }.getOrNull()
        if (stored != null && !settings.hasStoredLogin) {
            // Update von einer Version, die die Felder nicht speicherte: aus der Sitzung übernehmen.
            val (mail, issuer, clientId) = loginFieldsFromSession(stored.serverUrl, stored.issuerUrl, stored.clientId)
            settings.saveLogin(mail, issuer, clientId)
            _state.update { it.copy(login = storedLoginState()) }
        }
        if (stored?.refreshToken != null || stored?.accessToken != null) {
            startSession(stored!!)
            if (jmap != null) {
                _state.update { it.copy(screen = Screen.Messages) }
                refresh()
            }
        }
        refreshSettings()
        autoCheckUpdate()
    }

    // --- Login -----------------------------------------------------------------------------------------------

    fun setServer(text: String) = _state.update { it.copy(login = it.login.copy(server = text), error = null) }
    fun setIssuer(text: String) = _state.update { it.copy(login = it.login.copy(issuer = text), error = null) }
    fun setClientId(text: String) = _state.update { it.copy(login = it.login.copy(clientId = text), error = null) }

    fun startLogin() {
        if (_state.value.login.busy) return
        val l = _state.value.login
        _state.update { it.copy(login = it.login.copy(busy = true), error = null, info = null) }
        loginJob = viewModelScope.launch {
            try {
                val config = LoginConfig.resolve(l.server, l.issuer, l.clientId, policy)
                val oauth = container.oauth
                // Discovery und Anmeldung nur beim Anmeldeserver. Der Mailserver sieht nur JMAP.
                val setup = oauth.prepare(config.issuerUrl, config.clientId, "OpenMail Android")
                val code = oauth.startDevice(setup.endpoints, setup.clientId, setup.scope)
                issuerBase = config.issuerUrl
                _state.update { it.copy(login = it.login.copy(code = code)) }
                openVerification(code, config.issuerUrl)
                val tokens = oauth.awaitDevice(setup.endpoints, setup.clientId, code)
                val stored = StoredSession(config.mailUrl.toString(), config.issuerUrl.toString(), setup.clientId, tokens.access, tokens.refresh)
                store.save(stored)
                settings.saveLogin(l.server.trim(), l.issuer.trim(), l.clientId.trim())
                startSession(stored)
                _state.update { it.copy(screen = Screen.Messages, login = LoginState(server = l.server, issuer = l.issuer, clientId = l.clientId), error = null) }
                refresh()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(login = it.login.copy(busy = false, code = null), error = message(e)) }
            }
        }
    }

    fun cancelLogin() {
        loginJob?.cancel()
        _state.update { it.copy(login = it.login.copy(busy = false, code = null)) }
    }

    fun openVerification() {
        val code = _state.value.login.code ?: return
        val b = issuerBase ?: return
        openVerification(code, b)
    }

    private fun openVerification(code: DeviceCode, baseUrl: HttpUrl) {
        val raw = code.verificationUriComplete ?: code.verificationUri
        val url = runCatching { policy.adopt(raw, baseUrl) }.getOrNull() ?: return
        _events.tryEmit(UiEvent.OpenUrl(url.toString()))
    }

    fun logout() {
        loginJob?.cancel()
        store.clear()
        clearAttachmentCache()
        endSession()
        _state.value = UiState(login = storedLoginState(), update = _state.value.update, info = "Abgemeldet. Die Tokens sind auf diesem Gerät gelöscht.")
        refreshSettings()
    }

    /** Gemeinsamer Abbau bei Abmeldung und Sperre: Hintergrundprüfung, gemerkte IDs und Meldungen weg. */
    private fun endSession() {
        jmap = null
        tokenSource = null
        mailBase = null
        issuerBase = null
        lastDeleted = null
        viewKey++
        _events.tryEmit(UiEvent.DismissUndo)
        MailSync.onLogout(getApplication())
    }

    private fun startSession(stored: StoredSession) {
        val mail = runCatching { policy.normalize(stored.serverUrl) }.getOrNull()
        val issuer = runCatching { policy.normalize(stored.issuerUrl) }.getOrNull()
        if (mail == null || issuer == null) {
            store.clear()
            return
        }
        issuerBase = issuer
        mailBase = mail
        val source = SessionTokenSource(store, container.oauth, issuer)
        tokenSource = source
        jmap = JmapClient(container.http, mail, source, policy)
        _state.update { it.copy(mailHost = hostOf(mail), issuerHost = hostOf(issuer)) }
        viewModelScope.launch {
            source.revoked.collect { onRevoked() }
        }
        // Benachrichtigungen: Kanal anlegen und Hintergrundprüfung planen, wenn der Schalter an ist.
        if (settings.notificationsEnabled) {
            Notifications.ensureChannel(getApplication())
            MailSync.schedule(getApplication(), settings.syncIntervalMinutes)
        }
    }

    /** Server lehnt das Gerät ab. Lokal ist schon alles gelöscht. Zurück zum Login. */
    private fun onRevoked() {
        store.clear()
        clearAttachmentCache()
        endSession()
        _state.value = UiState(login = storedLoginState(), update = _state.value.update, error = "Dieses Gerät ist am Server abgemeldet oder gesperrt. Bitte neu anmelden.")
        refreshSettings()
    }

    // --- Laden -----------------------------------------------------------------------------------------------

    /** Alles neu: Konten, Ordner, Liste des gewählten Ordners und Ungelesen-Zahlen (Aktualisieren-Knopf, Start). */
    fun refresh() = op {
        val key = viewKey
        loadBoxes()
        if (key != viewKey) return@op
        loadMessages()
        refreshUnreadAll()
    }

    /** Konten und Ordner des aktiven Kontos. Ohne gewählten Ordner (oder bei Wechsel) gilt der Posteingang. */
    private suspend fun loadBoxes() {
        val client = jmap ?: return
        val key = viewKey
        val session = client.session()
        val boxes = sortMailboxes(client.mailboxes())
        if (key != viewKey) return
        val active = client.activeAccount ?: session.accountId
        _state.update { s ->
            val box = boxes.firstOrNull { it.id == s.currentBox?.id }
                ?: boxes.firstOrNull { it.role == "inbox" } ?: boxes.firstOrNull()
            s.copy(
                boxes = boxes, currentBox = box, username = session.username,
                accounts = session.accounts, activeAccountId = active,
                unreadByAccount = patchedUnread(s.unreadByAccount, active, boxes),
            )
        }
        loadSignature()
    }

    private fun patchedUnread(map: Map<String, Int>, account: String, boxes: List<Mailbox>): Map<String, Int> =
        boxes.firstOrNull { it.role == "inbox" }?.let { map + (account to it.unread) } ?: map

    private suspend fun loadMessages() {
        val client = jmap ?: return
        val box = _state.value.currentBox ?: return
        val key = viewKey
        val page = client.emails(box.id)
        if (key != viewKey) return
        _state.update { it.copy(messages = page.items, total = page.total, selection = it.selection.prune(page.items.map { m -> m.id })) }
    }

    private suspend fun refreshUnreadAll() {
        val client = jmap ?: return
        val accounts = _state.value.accounts
        if (accounts.isEmpty()) return
        val key = viewKey
        val counts = client.unreadByAccount(accounts)
        if (key != viewKey) return
        _state.update { it.copy(unreadByAccount = it.unreadByAccount + counts) }
    }

    /** Aktualisiert die Zahlen der Kontoauswahl, ohne Fehler zu melden (beim Aufklappen). */
    fun refreshUnreadCounts() {
        viewModelScope.launch {
            try {
                refreshUnreadAll()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionRevokedException) {
                onRevoked()
            } catch (e: Exception) {
                // Zahlen bleiben auf dem alten Stand.
            }
        }
    }

    private suspend fun refreshBoxCounts() {
        val client = jmap ?: return
        val key = viewKey
        val boxes = sortMailboxes(client.mailboxes())
        if (key != viewKey) return
        _state.update { s ->
            s.copy(
                boxes = boxes,
                currentBox = boxes.firstOrNull { it.id == s.currentBox?.id } ?: s.currentBox,
                unreadByAccount = s.activeAccountId?.let { patchedUnread(s.unreadByAccount, it, boxes) } ?: s.unreadByAccount,
            )
        }
    }

    // --- Konto und Ordner wählen -----------------------------------------------------------------------------

    /** Wechselt zwischen eigenem Postfach und geteilten Postfächern (weitere Konten der JMAP-Sitzung). */
    fun selectAccount(id: String) {
        val client = jmap ?: return
        if (id == _state.value.activeAccountId && _state.value.screen == Screen.Messages) return
        client.activeAccount = id
        viewKey++
        lastDeleted = null
        _events.tryEmit(UiEvent.DismissUndo)
        _state.update {
            it.copy(
                screen = Screen.Messages, activeAccountId = id, boxes = emptyList(), currentBox = null,
                messages = emptyList(), total = 0, detail = null, selection = MailSelection(),
            )
        }
        refresh()
    }

    /** Ordner wählen (seitliches Menü). Beendet die Mehrfachauswahl. */
    fun selectBox(box: Mailbox) {
        viewKey++
        _state.update { it.copy(screen = Screen.Messages, currentBox = box, messages = emptyList(), total = 0, selection = MailSelection()) }
        op {
            loadMessages()
            refreshBoxCounts()
        }
    }

    fun refreshMessages() = op {
        loadMessages()
        refreshBoxCounts()
    }

    fun loadMore() = op {
        val client = jmap ?: return@op
        val box = _state.value.currentBox ?: return@op
        val key = viewKey
        val have = _state.value.messages.size
        if (have >= _state.value.total) return@op
        val page = client.emails(box.id, position = have)
        if (key != viewKey) return@op
        _state.update { it.copy(messages = it.messages + page.items.filter { n -> it.messages.none { o -> o.id == n.id } }, total = page.total) }
    }

    // --- Lesen -----------------------------------------------------------------------------------------------

    fun openMessage(summary: EmailSummary) {
        _state.update { it.copy(screen = Screen.Reading(summary.id), detail = null, reading = ReadingUi()) }
        op {
            val client = jmap ?: return@op
            val d = client.email(summary.id)
            _state.update { it.copy(detail = d) }
            loadInlineImages(client, d)
            if (!d.seen) {
                client.setSeen(d.id, true)
                _state.update { s ->
                    s.copy(
                        detail = s.detail?.copy(seen = true),
                        messages = s.messages.map { if (it.id == d.id) it.copy(seen = true) else it },
                        unreadMails = s.unreadMails.filterNot { it.mail.id == d.id && it.accountId == s.activeAccountId },
                    )
                }
                refreshBoxCounts()
            }
        }
    }

    fun toggleSeen() = op {
        val client = jmap ?: return@op
        val d = _state.value.detail ?: return@op
        val seen = !d.seen
        client.setSeen(d.id, seen)
        _state.update { s ->
            s.copy(
                detail = s.detail?.copy(seen = seen),
                messages = s.messages.map { if (it.id == d.id) it.copy(seen = seen) else it },
            )
        }
        refreshBoxCounts()
    }

    // --- Leseansicht: Umschalter und Links -------------------------------------------------------------------

    private fun reading(change: (ReadingUi) -> ReadingUi) = _state.update { it.copy(reading = change(it.reading)) }

    fun toggleHtml() = reading { it.copy(showText = !it.showText) }

    /** Tipp auf „Bilder laden“: gilt nur für die offene Mail, die nächste Mail startet wieder ohne. */
    fun loadRemoteImages() = reading { it.copy(remoteImages = true) }

    /**
     * Holt die eingebetteten Bilder der Mail vom eigenen Mailserver und gibt sie als `data:`-Adressen an die Ansicht.
     * Läuft neben dem Öffnen her. Ein Fehler lässt nur das Bild leer, die Mail bleibt lesbar.
     */
    private fun loadInlineImages(client: JmapClient, d: EmailDetail) {
        val wanted = d.inlineImages.filter { isInlineImageType(it.type) && it.size <= INLINE_IMAGE_MAX_BYTES }.take(INLINE_IMAGES_MAX_COUNT)
        if (d.html == null || wanted.isEmpty()) return
        viewModelScope.launch {
            var total = 0L
            for (image in wanted) {
                if (_state.value.detail?.id != d.id) return@launch
                val bytes = try {
                    client.downloadBytes(image.blobId, image.type, INLINE_IMAGE_MAX_BYTES)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    continue
                }
                total += bytes.size
                if (total > INLINE_IMAGES_TOTAL_BYTES) return@launch
                val uri = "data:${image.type.trim().lowercase()};base64," + java.util.Base64.getEncoder().encodeToString(bytes)
                _state.update { s -> if (s.detail?.id == d.id) s.copy(reading = s.reading.copy(inlineData = s.reading.inlineData + (image.cid to uri))) else s }
            }
        }
    }
    fun toggleRecipients() = reading { it.copy(recipientsOpen = !it.recipientsOpen) }
    fun toggleQuote(index: Int) = reading {
        it.copy(expandedQuotes = if (index in it.expandedQuotes) it.expandedQuotes - index else it.expandedQuotes + index)
    }

    /** Tippen auf einen Link öffnet nichts. Erst zeigt die Oberfläche das vollständige Ziel. Nur http, https, mailto. */
    fun requestLink(url: String) {
        if (_state.value.screen !is Screen.Reading) return
        if (!isAllowedLink(url)) return fail("Dieser Link wird nicht geöffnet (nur http, https und mailto).")
        reading { it.copy(pendingLink = url) }
    }

    fun dismissLink() = reading { it.copy(pendingLink = null) }

    /** Bestätigt: Web-Adressen gehen an den Browser, `mailto:` öffnet das eigene Schreiben-Fenster. */
    fun openPendingLink() {
        val url = _state.value.reading.pendingLink ?: return
        dismissLink()
        if (!isAllowedLink(url)) return
        if (url.startsWith("mailto:", ignoreCase = true)) {
            val to = mailtoAddresses(url).map { Address(null, it) }
            if (to.isEmpty()) return fail("Die Adresse ist ungültig.")
            compose(OutgoingMail(to = to, subject = "", body = ""))
        } else {
            _events.tryEmit(UiEvent.OpenUrl(url))
        }
    }

    /** [announce]: eigene Meldung zeigen. Ab Android 13 bestätigt das System das Kopieren selbst. */
    fun linkCopied(announce: Boolean) {
        dismissLink()
        if (announce) _state.update { it.copy(info = "Adresse kopiert") }
    }

    fun deleteCurrent() = op {
        val client = jmap ?: return@op
        val d = _state.value.detail ?: return@op
        val trash = _state.value.boxes.firstOrNull { it.role == "trash" }?.id
        client.delete(d.id, d.mailboxIds, trash)
        _state.update { s ->
            s.copy(
                screen = Screen.Messages,
                detail = null,
                messages = s.messages.filter { it.id != d.id },
                total = (s.total - 1).coerceAtLeast(0),
                info = "Nachricht gelöscht",
            )
        }
        refreshBoxCounts()
    }

    // --- Liste: Löschen, Mehrfachauswahl ---------------------------------------------------------------------

    /** Wischen oder Auswahl: Zeilen sofort ausblenden, dann löschen. Bei Fehler kommen sie zurück. */
    fun deleteMails(items: List<EmailSummary>) {
        val client = jmap ?: return
        if (items.isEmpty()) return
        val before = _state.value.messages
        val account = _state.value.activeAccountId
        val trashId = _state.value.boxes.firstOrNull { it.role == "trash" }?.id
        val permanent = trashId == null || items.all { trashId in it.mailboxIds }
        val ids = items.map { it.id }.toSet()
        _state.update {
            it.copy(
                messages = it.messages.filter { m -> m.id !in ids },
                total = (it.total - items.size).coerceAtLeast(0),
                selection = it.selection.prune(it.messages.map { m -> m.id }.filter { id -> id !in ids }),
            )
        }
        viewModelScope.launch {
            try {
                client.trashOrDestroy(items, trashId)
                if (!permanent) lastDeleted = DeletedBatch(account, items)
                _events.tryEmit(UiEvent.Deleted(if (permanent) "Endgültig gelöscht" else "Gelöscht", undoable = !permanent))
                refreshBoxCounts()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionRevokedException) {
                onRevoked()
            } catch (e: Exception) {
                // Zeilen zurück, falls die Ansicht noch dieselbe ist.
                if (_state.value.activeAccountId == account) {
                    _state.update { it.copy(messages = reinsertRows(before, it.messages, items), total = it.total + items.size) }
                }
                fail(message(e))
            }
        }
    }

    /** „Leeren“ im Papierkorb oder Spam: erst die Rückfrage zeigen. */
    fun askEmptyBox() {
        val box = _state.value.currentBox ?: return
        if (canEmpty(box)) _state.update { it.copy(confirmEmptyBoxId = box.id) }
    }

    fun cancelEmptyBox() = _state.update { it.copy(confirmEmptyBoxId = null) }

    /** Nach der Bestätigung: Ordner am Server endgültig leeren. Kein „Rückgängig“. */
    fun emptyBox() {
        val box = _state.value.currentBox ?: return
        if (!canEmpty(box) || _state.value.confirmEmptyBoxId != box.id) return
        _state.update { it.copy(confirmEmptyBoxId = null) }
        lastDeleted = null
        _events.tryEmit(UiEvent.DismissUndo)
        op {
            val client = jmap ?: return@op
            try {
                val count = client.emptyMailbox(box.id)
                _state.update { it.copy(info = if (count == 1) "1 Nachricht endgültig gelöscht" else "$count Nachrichten endgültig gelöscht") }
            } finally {
                loadMessages()
                refreshBoxCounts()
            }
        }
    }

    fun deleteSelected() {
        val s = _state.value
        deleteMails(s.messages.filter { it in s.selection })
    }

    /** „Rückgängig“ nach dem Löschen. Gilt nur im selben Konto. */
    fun undoDelete() {
        val batch = lastDeleted ?: return
        lastDeleted = null
        if (batch.accountId != _state.value.activeAccountId) return
        op {
            val client = jmap ?: return@op
            client.restore(batch.items)
            loadMessages()
            _state.update { it.copy(scrollToId = batch.items.firstOrNull()?.id) }
            refreshBoxCounts()
        }
    }

    private operator fun MailSelection.contains(m: EmailSummary) = m.id in ids

    fun clearScrollTarget() = _state.update { it.copy(scrollToId = null) }
    fun startSelection(id: String) = _state.update { it.copy(selection = it.selection.start(id)) }
    fun toggleSelection(id: String) = _state.update { it.copy(selection = it.selection.toggle(id)) }
    fun clearSelection() = _state.update { it.copy(selection = MailSelection()) }
    fun selectAllMessages() = _state.update { it.copy(selection = it.selection.selectAll(it.messages.map { m -> m.id })) }

    /** Markiert die ausgewählten Mails in einer Anfrage: sind alle gelesen, als ungelesen, sonst als gelesen. */
    fun markSelection() {
        val s = _state.value
        val chosen = s.messages.filter { it in s.selection }
        if (chosen.isEmpty()) return
        val seen = markAsSeenTarget(chosen)
        val ids = chosen.map { it.id }
        op {
            val client = jmap ?: return@op
            client.setSeen(ids, seen)
            val set = ids.toSet()
            _state.update { st ->
                st.copy(messages = st.messages.map { if (it.id in set) it.copy(seen = seen) else it }, selection = MailSelection())
            }
            refreshBoxCounts()
        }
    }

    // --- Glocke: Neue Nachrichten über alle Konten -------------------------------------------------------------

    fun openUnread() {
        _state.update { it.copy(screen = Screen.Unread, selection = MailSelection(), unreadLoading = true) }
        loadUnreadList()
    }

    fun loadUnreadList() {
        viewModelScope.launch {
            _state.update { it.copy(unreadLoading = true) }
            try {
                val client = jmap ?: return@launch
                val accounts = _state.value.accounts.ifEmpty { client.session().accounts }
                val scan = client.scanUnread(accounts, UNREAD_LIST_PER_ACCOUNT)
                _state.update { it.copy(unreadMails = scan.mails) }
                refreshUnreadAll()
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionRevokedException) {
                onRevoked()
            } catch (e: Exception) {
                fail(message(e))
            } finally {
                _state.update { it.copy(unreadLoading = false) }
            }
        }
    }

    /** Öffnet eine Mail aus „Neue Nachrichten“ im richtigen Konto. */
    fun openUnreadMail(u: UnreadMail) {
        val client = jmap ?: return
        if (u.accountId != _state.value.activeAccountId) {
            client.activeAccount = u.accountId
            viewKey++
            lastDeleted = null
            _events.tryEmit(UiEvent.DismissUndo)
            _state.update {
                it.copy(
                    activeAccountId = u.accountId, boxes = emptyList(), currentBox = null, messages = emptyList(),
                    total = 0, selection = MailSelection(),
                )
            }
            // Ordner und Liste im Hintergrund laden. Beim Zurück liegt dann der Posteingang dieses Kontos bereit.
            op {
                loadBoxes()
                loadMessages()
            }
        }
        openMessage(u.mail)
    }

    // --- Schreiben -------------------------------------------------------------------------------------------

    fun compose(draft: OutgoingMail? = null) =
        _state.update { it.copy(screen = Screen.Composing(draftWithSignature(draft, it.signature)), error = null) }

    /** Holt die Signatur des aktiven Kontos. Still: Ein Fehler (z. B. Konto ohne Identität) heißt nur „keine Signatur“. */
    private fun loadSignature() {
        val client = jmap ?: return
        val account = _state.value.activeAccountId
        viewModelScope.launch {
            val text = try {
                client.identity().textSignature
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ""
            }
            _state.update { if (it.activeAccountId == account) it.copy(signature = text, signatureKey = it.signatureKey + 1) else it }
        }
    }

    /** Speichert die Signatur am Server. Sie gilt dann in allen OpenMail-Apps dieses Postfachs. */
    fun saveSignature(text: String) = op {
        val client = jmap ?: return@op
        val clean = text.trim().take(SIGNATURE_MAX_CHARS)
        client.setSignature(clean)
        _state.update { it.copy(signature = clean, signatureKey = it.signatureKey + 1, info = if (clean.isEmpty()) "Signatur entfernt" else "Signatur gespeichert") }
    }

    fun reply(all: Boolean) {
        val d = _state.value.detail ?: return
        compose(buildReply(d, _state.value.username, all))
    }

    fun send(toText: String, ccText: String, subject: String, body: String, base: OutgoingMail?) {
        val (to, badTo) = parseAddresses(toText)
        val (cc, badCc) = parseAddresses(ccText)
        when {
            to.isEmpty() -> return fail("Empfänger fehlt")
            badTo.isNotEmpty() || badCc.isNotEmpty() -> return fail("Ungültige Adresse: ${(badTo + badCc).first()}")
        }
        op {
            val client = jmap ?: return@op
            client.send(OutgoingMail(to, cc, subject, body, base?.inReplyTo, base?.references.orEmpty()))
            _state.update { it.copy(screen = Screen.Messages, info = "Nachricht gesendet") }
            refreshBoxCounts()
        }
    }

    // --- Anhänge ---------------------------------------------------------------------------------------------

    fun openAttachment(a: Attachment) = op {
        val client = jmap ?: return@op
        val dir = File(getApplication<Application>().cacheDir, "anhaenge").apply { mkdirs() }
        val target = File(dir, safeFileName(a.name))
        client.download(a, target)
        val uri = withContext(Dispatchers.IO) {
            FileProvider.getUriForFile(getApplication(), "${getApplication<Application>().packageName}.fileprovider", target)
        }
        _events.tryEmit(UiEvent.OpenAttachment(uri, a.type))
    }

    // --- Einstellungen ---------------------------------------------------------------------------------------

    fun openSettings() {
        _state.update { it.copy(screen = Screen.Settings, quota = null, quotaLoaded = false) }
        refreshSettings()
        loadQuota()
    }

    /** Liest Schalter und Berechtigung neu (beim Öffnen und wenn die App aus den Android-Einstellungen zurückkommt). */
    fun refreshSettings() {
        val app = getApplication<Application>()
        _state.update {
            it.copy(
                settings = it.settings.copy(
                    notificationsOn = settings.notificationsEnabled && Notifications.canNotify(app),
                    intervalMinutes = settings.syncIntervalMinutes,
                    permissionDenied = it.settings.permissionDenied && !Notifications.canNotify(app),
                    batteryUnrestricted = Notifications.batteryUnrestricted(app),
                    theme = settings.theme,
                    autoUpdateCheck = settings.autoUpdateCheck,
                    autoUpdateInstall = settings.autoUpdateInstall,
                    installSupport = autoInstallSupport(
                        android.os.Build.VERSION.SDK_INT,
                        runCatching { app.packageManager.canRequestPackageInstalls() }.getOrDefault(false),
                    ),
                ),
            )
        }
    }

    /** Berechtigung ist da (oder nicht nötig): Schalter an, Kanal anlegen, Merker leeren, Prüfung planen. */
    fun enableNotifications() {
        val app = getApplication<Application>()
        settings.notificationsEnabled = true
        Notifications.ensureChannel(app)
        container.detector.clear()
        MailSync.schedule(app, settings.syncIntervalMinutes)
        _state.update { it.copy(settings = it.settings.copy(notificationsOn = true, permissionDenied = false)) }
    }

    fun disableNotifications() {
        settings.notificationsEnabled = false
        MailSync.cancel(getApplication())
        _state.update { it.copy(settings = it.settings.copy(notificationsOn = false, permissionDenied = false)) }
    }

    /** Berechtigung abgelehnt: Schalter bleibt aus, die Oberfläche zeigt den Hinweis. */
    fun notificationsDenied() {
        _state.update { it.copy(settings = it.settings.copy(notificationsOn = false, permissionDenied = true)) }
    }

    fun setInterval(minutes: Int) {
        settings.syncIntervalMinutes = minutes
        if (settings.notificationsEnabled) MailSync.schedule(getApplication(), settings.syncIntervalMinutes)
        _state.update { it.copy(settings = it.settings.copy(intervalMinutes = settings.syncIntervalMinutes)) }
    }

    fun checkNow() {
        MailSync.runNow(getApplication())
        _state.update { it.copy(info = "Prüfung gestartet") }
    }

    /**
     * Speicher des Hauptkontos. Eigener Client mit eigener Kontowahl (ohne `activeAccount`),
     * damit das aktive Konto der Liste nie umgestellt wird.
     */
    private fun loadQuota() {
        val base = mailBase ?: return
        val source = tokenSource ?: return
        viewModelScope.launch {
            try {
                val q = JmapClient(container.http, base, source, policy).quota()
                _state.update { it.copy(quota = q, quotaLoaded = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: SessionRevokedException) {
                onRevoked()
            } catch (e: Exception) {
                _state.update { it.copy(quota = null, quotaLoaded = true) }
            }
        }
    }

    // --- Updates ---------------------------------------------------------------------------------------------

    /** Farbschema wählen. Gilt sofort und bleibt gespeichert. */
    fun setTheme(theme: String) {
        settings.theme = theme
        _state.update { it.copy(settings = it.settings.copy(theme = settings.theme)) }
    }

    /** Schalter „Automatisch nach Updates suchen“. Aus: keine Suche im Hintergrund und keine beim Start. */
    fun setAutoUpdateCheck(on: Boolean) {
        settings.autoUpdateCheck = on
        if (on) UpdateSync.schedule(getApplication()) else UpdateSync.cancel(getApplication())
        refreshSettings()
        if (on && _state.value.update is UpdateState.Idle) checkUpdate()
    }

    /** Schalter „Updates automatisch laden und installieren“. Wirkt nur zusammen mit der automatischen Suche. */
    fun setAutoUpdateInstall(on: Boolean) {
        settings.autoUpdateInstall = on
        refreshSettings()
    }

    /** Suche beim App-Start: still, höchstens einmal je Stunde. Fehler bleiben unsichtbar, ein Fund zeigt den Hinweis. */
    private fun autoCheckUpdate() {
        if (!settings.autoUpdateCheck || !updateCheckDue(settings.lastUpdateCheckAt, System.currentTimeMillis())) return
        viewModelScope.launch {
            try {
                val r = container.updater.check(BuildConfig.VERSION_NAME)
                settings.lastUpdateCheckAt = System.currentTimeMillis()
                if (r is UpdateResult.Available && _state.value.update is UpdateState.Idle) {
                    _state.update { it.copy(update = UpdateState.Available(r.info)) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Still: Die automatische Suche meldet keine Fehler.
            }
        }
    }

    /** Tipp auf die Meldung „Update verfügbar“: zur Update-Karte (Einstellungen, ohne Anmeldung die Anmeldeseite) und neu suchen. */
    fun openUpdates() {
        if (jmap != null) openSettings()
        if (_state.value.update !is UpdateState.Available) checkUpdate()
    }

    fun checkUpdate() {
        if (_state.value.update is UpdateState.Checking || _state.value.update is UpdateState.Downloading) return
        _state.update { it.copy(update = UpdateState.Checking) }
        viewModelScope.launch {
            val result = try {
                when (val r = container.updater.check(BuildConfig.VERSION_NAME)) {
                    is UpdateResult.UpToDate -> UpdateState.UpToDate(r.current)
                    is UpdateResult.Available -> UpdateState.Available(r.info)
                }.also { settings.lastUpdateCheckAt = System.currentTimeMillis() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UpdateState.Failed(message(e))
            }
            _state.update { it.copy(update = result) }
        }
    }

    fun installUpdate() {
        val info = (_state.value.update as? UpdateState.Available)?.info ?: return
        _state.update { it.copy(update = UpdateState.Downloading(info)) }
        viewModelScope.launch {
            try {
                val dir = UpdateSync.updateDir(getApplication()).apply { deleteRecursively(); mkdirs() }
                val target = File(dir, safeFileName(info.apkName))
                container.updater.download(info, target)
                val uri = withContext(Dispatchers.IO) {
                    FileProvider.getUriForFile(getApplication(), "${getApplication<Application>().packageName}.fileprovider", target)
                }
                _state.update { it.copy(update = UpdateState.Available(info)) }
                _events.tryEmit(UiEvent.InstallApk(uri))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(update = UpdateState.Failed(message(e))) }
            }
        }
    }

    private fun clearAttachmentCache() {
        File(getApplication<Application>().cacheDir, "anhaenge").deleteRecursively()
    }

    // --- Navigation ------------------------------------------------------------------------------------------

    /** Gibt true zurück, wenn die App den Zurück-Befehl selbst behandelt hat. */
    fun back(): Boolean {
        val s = _state.value
        if (s.screen is Screen.Reading && s.reading.pendingLink != null) {
            dismissLink()
            return true
        }
        return when (s.screen) {
            Screen.Login -> false
            Screen.Messages -> if (s.selection.active) { clearSelection(); true } else false
            is Screen.Reading, is Screen.Composing -> {
                _state.update { it.copy(screen = Screen.Messages, detail = null) }
                true
            }
            Screen.Settings, Screen.Unread -> {
                _state.update { it.copy(screen = Screen.Messages, settings = it.settings.copy(permissionDenied = false)) }
                true
            }
        }
    }

    fun showMessages() = _state.update { it.copy(screen = Screen.Messages) }

    /** App wurde (zum Beispiel über eine Benachrichtigung) erneut geöffnet: Liste auffrischen. */
    fun onReopened() {
        if (jmap == null) return
        when (_state.value.screen) {
            Screen.Settings, Screen.Unread -> _state.update { it.copy(screen = Screen.Messages) }
            else -> Unit
        }
        if (_state.value.screen == Screen.Messages) refresh()
    }

    fun clearMessage() = _state.update { it.copy(error = null, info = null) }

    // --- Intern ----------------------------------------------------------------------------------------------

    private fun fail(text: String) = _state.update { it.copy(error = text) }

    private fun op(block: suspend () -> Unit): Job = viewModelScope.launch {
        pending++
        _state.update { it.copy(busy = true) }
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SessionRevokedException) {
            onRevoked()
        } catch (e: Exception) {
            fail(message(e))
        } finally {
            pending--
            if (pending == 0) _state.update { it.copy(busy = false) }
        }
    }

    private fun message(e: Exception): String = when (e) {
        is InvalidServerException, is NetworkException, is ServerException, is LoginFailedException -> e.message.orEmpty()
        else -> "Unerwarteter Fehler (${e.javaClass.simpleName})"
    }
}
