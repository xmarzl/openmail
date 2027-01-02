package de.openmail.desktop

import de.openmail.mail.Address
import de.openmail.mail.Attachment
import de.openmail.mail.DeviceCode
import de.openmail.mail.EmailDetail
import de.openmail.mail.EmailSummary
import de.openmail.mail.InvalidServerException
import de.openmail.mail.JmapAccount
import de.openmail.mail.JmapClient
import de.openmail.mail.LoginConfig
import de.openmail.mail.LoginFailedException
import de.openmail.mail.Mailbox
import de.openmail.mail.MailSelection
import de.openmail.mail.NetworkException
import de.openmail.mail.OAuthClient
import de.openmail.mail.OutgoingMail
import de.openmail.mail.QuotaInfo
import de.openmail.mail.SecretStore
import de.openmail.mail.ServerException
import de.openmail.mail.ServerPolicy
import de.openmail.mail.SessionRevokedException
import de.openmail.mail.SessionTokenSource
import de.openmail.mail.StoredSession
import de.openmail.mail.UnreadMail
import de.openmail.mail.UpdateChecker
import de.openmail.mail.UpdateInfo
import de.openmail.mail.UpdateResult
import de.openmail.mail.INLINE_IMAGES_MAX_COUNT
import de.openmail.mail.INLINE_IMAGES_TOTAL_BYTES
import de.openmail.mail.INLINE_IMAGE_MAX_BYTES
import de.openmail.mail.THEME_SYSTEM
import de.openmail.mail.SIGNATURE_MAX_CHARS
import de.openmail.mail.buildReply
import de.openmail.mail.draftWithSignature
import de.openmail.mail.canEmpty
import de.openmail.mail.isInlineImageType
import de.openmail.mail.hostOf
import de.openmail.mail.initialLoginFields
import de.openmail.mail.isAllowedLink
import de.openmail.mail.loginFieldsFromSession
import de.openmail.mail.mailtoAddresses
import de.openmail.mail.markAsSeenTarget
import de.openmail.mail.parseAddresses
import de.openmail.mail.reinsertRows
import de.openmail.mail.safeFileName
import de.openmail.mail.sortMailboxes
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

/*
 * Zustand und Abläufe der Desktop-App. Vorbild ist MailViewModel der Android-App: gleiche Abläufe, gleiche Texte.
 * Unterschiede: Die Ansicht hat drei Spalten (Ordner, Liste, Inhalt), darum gibt es statt „Bildschirm“ eine Liste
 * ([ListMode]) und einen Inhalt rechts ([Pane]). Neue Mails prüft eine Schleife, solange die App läuft.
 */

/** Was die mittlere Spalte zeigt. */
enum class ListMode { Folder, Unread }

/** Was die rechte Spalte zeigt. */
sealed interface Pane {
    data object None : Pane
    data class Reading(val id: String) : Pane
    /** [key] zählt hoch, damit ein neuer Entwurf die Eingabefelder leert. */
    data class Composing(val draft: OutgoingMail?, val key: Int) : Pane
    data object Settings : Pane
}

data class SettingsUi(
    val notificationsOn: Boolean = false,
    val intervalMinutes: Int = DesktopSettings.DEFAULT_INTERVAL,
    val autoUpdateCheck: Boolean = true,
    val autoUpdateInstall: Boolean = false,
    /** Farbschema: „system“, „light“ oder „dark“. */
    val theme: String = THEME_SYSTEM,
)

/** Geladenes Bild einer Mail (nur im Arbeitsspeicher). */
class ImageData(val bytes: ByteArray)

data class LoginState(
    val server: String = "",
    val issuer: String = "",
    val clientId: String = "",
    val busy: Boolean = false,
    val code: DeviceCode? = null,
)

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Checking : UpdateState
    data class UpToDate(val current: String) : UpdateState
    data class Available(val info: UpdateInfo) : UpdateState
    data class Downloading(val info: UpdateInfo) : UpdateState
    /** Paket ist geladen und geprüft. [file] wartet auf die Installation. */
    data class Ready(val info: UpdateInfo, val file: File) : UpdateState
    data class Failed(val message: String) : UpdateState
}

data class UiState(
    val loggedIn: Boolean = false,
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
    val listMode: ListMode = ListMode.Folder,
    val pane: Pane = Pane.None,
    val quota: QuotaInfo? = null,
    val quotaLoaded: Boolean = false,
    val settings: SettingsUi = SettingsUi(),
    val mailHost: String = "",
    val issuerHost: String = "",
    val detail: EmailDetail? = null,
    /** Angeklickter Link, der auf Bestätigung wartet. Die Oberfläche zeigt das volle Ziel, bevor etwas geöffnet wird. */
    val pendingLink: String? = null,
    /** Text-Ansicht statt der formatierten Ansicht, wenn die Mail beide Teile hat. Gilt nur für die offene Mail. */
    val showText: Boolean = false,
    /** Der Nutzer hat für die offene Mail „Bilder laden“ geklickt. */
    val remoteImages: Boolean = false,
    /** Geladene Bilder der offenen Mail. Schlüssel wie [RichBlock.image]: `cid:<id>` oder die HTTPS-Adresse. */
    val images: Map<String, ImageData> = emptyMap(),
    /** Ordner, für den gerade die Rückfrage „endgültig löschen?“ offen ist. */
    val confirmEmptyBoxId: String? = null,
    /** Signatur des aktiven Kontos vom Server. Leer: keine. [signatureKey] zählt hoch, wenn sie neu vom Server kommt. */
    val signature: String = "",
    val signatureKey: Int = 0,
    val busy: Boolean = false,
    val error: String? = null,
    val info: String? = null,
    val update: UpdateState = UpdateState.Idle,
    /** False: kein Schlüsselbund gefunden, die Anmeldung gilt nur bis zum Beenden. */
    val persistent: Boolean = true,
)

sealed interface UiEvent {
    data class OpenUrl(val url: String) : UiEvent
    /** Geladenes und geprüftes Update-Paket: die Oberfläche startet die Installation (und beendet dafür die App). */
    data class InstallUpdate(val file: File) : UiEvent
    /** Anhang liegt im Download-Ordner. Die Oberfläche bietet „Ordner öffnen“ an, öffnet die Datei aber nie selbst. */
    data class AttachmentSaved(val file: File) : UiEvent
    data class Deleted(val text: String, val undoable: Boolean) : UiEvent
    data object DismissUndo : UiEvent
    /** Systemmeldung über neue Mails. Nur die Anzahl, nie Absender, Betreff oder Inhalt. */
    data class NewMail(val count: Int) : UiEvent
}

/** So viele ungelesene Mails je Konto zeigt „Neue Nachrichten“ (die Plakette der Glocke zählt alle). */
private const val UNREAD_LIST_PER_ACCOUNT = 50
private const val PAGE_SIZE = 50
private const val KNOWN_IDS_PER_ACCOUNT = 500
/** Automatische Update-Suche: höchstens einmal am Tag. Nach einem Netzfehler neuer Versuch nach einer Stunde. */
const val UPDATE_CHECK_EVERY_MS = 24L * 60 * 60 * 1000
const val UPDATE_RETRY_MS = 60L * 60 * 1000

/** Text der Systemmeldung. Bewusst ohne Absender und Betreff: am Rechner kann jemand mitlesen. */
fun newMailText(count: Int): String = if (count == 1) "Neue Nachricht" else "$count neue Nachrichten"

private class DeletedBatch(val accountId: String?, val items: List<EmailSummary>)

class MailController(
    private val store: SecretStore,
    private val settings: DesktopSettings,
    private val policy: ServerPolicy,
    private val http: OkHttpClient,
    private val oauth: OAuthClient,
    private val updater: UpdateChecker,
    private val dirs: AppDirs,
    private val scope: CoroutineScope,
    persistent: Boolean = true,
    private val version: String = BuildInfo.VERSION_NAME,
    private val defaults: Triple<String, String, String> =
        Triple(BuildInfo.DEFAULT_MAIL_URL, BuildInfo.DEFAULT_ISSUER_URL, BuildInfo.DEFAULT_CLIENT_ID),
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _state = MutableStateFlow(UiState(login = storedLoginState(), persistent = persistent, settings = settingsUi()))
    val state: StateFlow<UiState> = _state.asStateFlow()
    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events

    private var jmap: JmapClient? = null
    private var tokenSource: SessionTokenSource? = null
    private var mailBase: HttpUrl? = null
    private var issuerBase: HttpUrl? = null
    private var loginJob: Job? = null
    /** Alles, was nur während einer Anmeldung läuft (Sperr-Signal, Prüfschleife). */
    private var sessionScope: CoroutineScope? = null
    private var watchJob: Job? = null
    private var updateJob: Job? = null
    private var lastDeleted: DeletedBatch? = null
    /** Schon gesehene ungelesene Mails je Konto (nur IDs, nur im Speicher). Fehlt ein Konto: erster Lauf. */
    private val knownUnread = mutableMapOf<String, LinkedHashSet<String>>()
    /** Zählt Konto- und Ordnerwechsel. Späte Antworten einer alten Ansicht werden verworfen. */
    private var viewKey = 0
    private var pending = 0
    private var composeKey = 0

    /** Anmeldefelder: zuletzt benutzte Werte, sonst die Vorgaben aus dem Build. */
    private fun storedLoginState(): LoginState {
        val (mail, issuer, clientId) = initialLoginFields(
            stored = Triple(settings.lastLoginMail, settings.lastLoginIssuer, settings.lastLoginClientId),
            defaults = defaults,
            hasStoredLogin = settings.hasStoredLogin,
        )
        return LoginState(server = mail, issuer = issuer, clientId = clientId)
    }

    private fun settingsUi() =
        SettingsUi(settings.notificationsEnabled, settings.syncIntervalMinutes, settings.autoUpdateCheck, settings.autoUpdateInstall, settings.theme)

    private fun loggedOutState(error: String? = null, info: String? = null) = UiState(
        login = storedLoginState(), persistent = _state.value.persistent, update = _state.value.update,
        settings = settingsUi(), error = error, info = info,
    )

    /** Gespeicherte Sitzung aufnehmen. Getrennt vom Konstruktor, damit die Oberfläche vorher die Ereignisse abonniert. */
    fun start() {
        restartUpdateWatcher()
        val stored = runCatching { store.load() }.getOrNull()
        if (stored != null && !settings.hasStoredLogin) {
            val (mail, issuer, clientId) = loginFieldsFromSession(stored.serverUrl, stored.issuerUrl, stored.clientId)
            settings.saveLogin(mail, issuer, clientId)
            _state.update { it.copy(login = storedLoginState()) }
        }
        if (stored?.refreshToken != null || stored?.accessToken != null) {
            startSession(stored!!)
            if (jmap != null) {
                _state.update { it.copy(loggedIn = true) }
                refresh()
            }
        }
    }

    // --- Login -----------------------------------------------------------------------------------------------

    fun setServer(text: String) = _state.update { it.copy(login = it.login.copy(server = text), error = null) }
    fun setIssuer(text: String) = _state.update { it.copy(login = it.login.copy(issuer = text), error = null) }
    fun setClientId(text: String) = _state.update { it.copy(login = it.login.copy(clientId = text), error = null) }

    fun startLogin() {
        if (_state.value.login.busy || _state.value.login.server.isBlank()) return
        val l = _state.value.login
        _state.update { it.copy(login = it.login.copy(busy = true), error = null, info = null) }
        loginJob = scope.launch {
            try {
                val config = LoginConfig.resolve(l.server, l.issuer, l.clientId, policy)
                // Discovery und Anmeldung nur beim Anmeldeserver. Der Mailserver sieht nur JMAP.
                val setup = oauth.prepare(config.issuerUrl, config.clientId, clientName(dirs.os))
                val code = oauth.startDevice(setup.endpoints, setup.clientId, setup.scope)
                issuerBase = config.issuerUrl
                _state.update { it.copy(login = it.login.copy(code = code)) }
                openVerification(code, config.issuerUrl)
                val tokens = oauth.awaitDevice(setup.endpoints, setup.clientId, code)
                val stored = StoredSession(config.mailUrl.toString(), config.issuerUrl.toString(), setup.clientId, tokens.access, tokens.refresh)
                withContext(Dispatchers.IO) { store.save(stored) }
                settings.saveLogin(l.server.trim(), l.issuer.trim(), l.clientId.trim())
                startSession(stored)
                _state.update { it.copy(loggedIn = true, login = LoginState(server = l.server, issuer = l.issuer, clientId = l.clientId), error = null) }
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
        runCatching { store.clear() }
        endSession()
        _state.value = loggedOutState(info = "Abgemeldet. Die Tokens sind auf diesem Gerät gelöscht.")
    }

    /** Gemeinsamer Abbau bei Abmeldung und Sperre. */
    private fun endSession() {
        sessionScope?.cancel()
        sessionScope = null
        watchJob = null
        jmap = null
        tokenSource = null
        mailBase = null
        issuerBase = null
        lastDeleted = null
        knownUnread.clear()
        viewKey++
        _events.tryEmit(UiEvent.DismissUndo)
    }

    private fun startSession(stored: StoredSession) {
        val mail = runCatching { policy.normalize(stored.serverUrl) }.getOrNull()
        val issuer = runCatching { policy.normalize(stored.issuerUrl) }.getOrNull()
        if (mail == null || issuer == null) {
            runCatching { store.clear() }
            return
        }
        issuerBase = issuer
        mailBase = mail
        val source = SessionTokenSource(store, oauth, issuer)
        tokenSource = source
        jmap = JmapClient(http, mail, source, policy)
        _state.update {
            it.copy(
                mailHost = hostOf(mail), issuerHost = hostOf(issuer),
                settings = settingsUi(),
            )
        }
        val session = CoroutineScope(scope.coroutineContext + SupervisorJob(scope.coroutineContext.job))
        sessionScope = session
        session.launch { source.revoked.collect { onRevoked() } }
        restartWatcher()
    }

    /** Server lehnt das Gerät ab. Lokal ist schon alles gelöscht. Zurück zum Login. */
    private fun onRevoked() {
        if (jmap == null) return
        runCatching { store.clear() }
        endSession()
        _state.value = loggedOutState(error = "Dieses Gerät ist am Server abgemeldet oder gesperrt. Bitte neu anmelden.")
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
        val page = client.emails(box.id, limit = PAGE_SIZE)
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
    fun refreshUnreadCounts() = quiet { refreshUnreadAll() }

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
        if (id == _state.value.activeAccountId && _state.value.listMode == ListMode.Folder) return
        client.activeAccount = id
        viewKey++
        lastDeleted = null
        _events.tryEmit(UiEvent.DismissUndo)
        _state.update {
            it.copy(
                listMode = ListMode.Folder, activeAccountId = id, boxes = emptyList(), currentBox = null,
                messages = emptyList(), total = 0, detail = null, selection = MailSelection(),
                pane = if (it.pane is Pane.Reading) Pane.None else it.pane,
            )
        }
        refresh()
    }

    /** Ordner wählen (linke Spalte). Beendet die Mehrfachauswahl. */
    fun selectBox(box: Mailbox) {
        viewKey++
        _state.update { it.copy(listMode = ListMode.Folder, currentBox = box, messages = emptyList(), total = 0, selection = MailSelection()) }
        op {
            loadMessages()
            refreshBoxCounts()
        }
    }

    fun loadMore() = op {
        val client = jmap ?: return@op
        val box = _state.value.currentBox ?: return@op
        val key = viewKey
        val have = _state.value.messages.size
        if (have >= _state.value.total) return@op
        val page = client.emails(box.id, position = have, limit = PAGE_SIZE)
        if (key != viewKey) return@op
        _state.update { it.copy(messages = it.messages + page.items.filter { n -> it.messages.none { o -> o.id == n.id } }, total = page.total) }
    }

    // --- Lesen -----------------------------------------------------------------------------------------------

    fun openMessage(summary: EmailSummary) {
        _state.update { it.copy(pane = Pane.Reading(summary.id), detail = null, pendingLink = null, showText = false, remoteImages = false, images = emptyMap()) }
        op {
            val client = jmap ?: return@op
            val d = client.email(summary.id)
            // Inzwischen eine andere Mail angeklickt: diese Antwort gehört nicht mehr in die Ansicht.
            if ((_state.value.pane as? Pane.Reading)?.id != summary.id) return@op
            _state.update { it.copy(detail = d) }
            loadInlineImages(client, d)
            if (!d.seen) {
                client.setSeen(d.id, true)
                _state.update { s ->
                    s.copy(
                        detail = s.detail?.let { if (it.id == d.id) it.copy(seen = true) else it },
                        messages = s.messages.map { if (it.id == d.id) it.copy(seen = true) else it },
                        unreadMails = s.unreadMails.filterNot { it.mail.id == d.id && it.accountId == s.activeAccountId },
                    )
                }
                refreshBoxCounts()
            }
        }
    }

    private fun stillOpen(mailId: String) = _state.value.detail?.id == mailId && (_state.value.pane as? Pane.Reading)?.id == mailId

    private fun putImage(mailId: String, key: String, bytes: ByteArray) =
        _state.update { s -> if (s.detail?.id == mailId) s.copy(images = s.images + (key to ImageData(bytes))) else s }

    /** Eingebettete Bilder der Mail vom eigenen Mailserver. Ein Fehler lässt nur das Bild leer. */
    private fun loadInlineImages(client: JmapClient, d: EmailDetail) {
        val wanted = d.inlineImages.filter { isInlineImageType(it.type) && it.size <= INLINE_IMAGE_MAX_BYTES }.take(INLINE_IMAGES_MAX_COUNT)
        if (d.html == null || wanted.isEmpty()) return
        scope.launch {
            var total = 0L
            for (image in wanted) {
                if (!stillOpen(d.id)) return@launch
                val bytes = try {
                    client.downloadBytes(image.blobId, image.type, INLINE_IMAGE_MAX_BYTES)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    continue
                }
                total += bytes.size
                if (total > INLINE_IMAGES_TOTAL_BYTES) return@launch
                putImage(d.id, "cid:${image.cid}", bytes)
            }
        }
    }

    /**
     * Klick auf „Bilder laden“: holt die Bilder der offenen Mail aus dem Internet. Nur HTTPS, ohne Anmeldung und ohne
     * Cookies, keine Weiterleitung auf HTTP, nur Bildtypen, mit Größengrenze. Gilt nur für diese Mail.
     */
    fun loadRemoteImages() {
        val d = _state.value.detail ?: return
        if (_state.value.remoteImages) return
        val urls = remoteImageUrls(htmlToBlocks(d.html ?: return)).take(INLINE_IMAGES_MAX_COUNT)
        _state.update { it.copy(remoteImages = true) }
        val client = http.newBuilder().followSslRedirects(false).build()
        scope.launch {
            var total = 0L
            for (url in urls) {
                if (!stillOpen(d.id)) return@launch
                val bytes = try {
                    fetchImage(client, url)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                } ?: continue
                total += bytes.size
                if (total > INLINE_IMAGES_TOTAL_BYTES) return@launch
                putImage(d.id, url, bytes)
            }
        }
    }

    private suspend fun fetchImage(client: OkHttpClient, url: String): ByteArray? = withContext(Dispatchers.IO) {
        val target = url.toHttpUrlOrNull()?.takeIf { it.isHttps } ?: return@withContext null
        client.newCall(Request.Builder().url(target).header("Accept", "image/*").get().build()).execute().use { r ->
            if (r.code != 200 || !r.request.url.isHttps) return@use null
            val body = r.body ?: return@use null
            if (!isInlineImageType(body.contentType()?.let { "${it.type}/${it.subtype}" }.orEmpty())) return@use null
            val out = java.io.ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buf = ByteArray(16 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    if (out.size() + n > INLINE_IMAGE_MAX_BYTES) return@use null
                    out.write(buf, 0, n)
                }
            }
            out.toByteArray()
        }
    }

    fun toggleSeen() = op {
        val client = jmap ?: return@op
        val d = _state.value.detail ?: return@op
        val seen = !d.seen
        client.setSeen(d.id, seen)
        _state.update { s ->
            s.copy(
                detail = s.detail?.let { if (it.id == d.id) it.copy(seen = seen) else it },
                messages = s.messages.map { if (it.id == d.id) it.copy(seen = seen) else it },
            )
        }
        refreshBoxCounts()
    }

    fun deleteCurrent() = op {
        val client = jmap ?: return@op
        val d = _state.value.detail ?: return@op
        val trash = _state.value.boxes.firstOrNull { it.role == "trash" }?.id
        client.delete(d.id, d.mailboxIds, trash)
        _state.update { s ->
            s.copy(
                pane = Pane.None,
                detail = null,
                messages = s.messages.filter { it.id != d.id },
                unreadMails = s.unreadMails.filterNot { it.mail.id == d.id && it.accountId == s.activeAccountId },
                total = (s.total - 1).coerceAtLeast(0),
                info = "Nachricht gelöscht",
            )
        }
        refreshBoxCounts()
    }

    fun closePane() = _state.update { it.copy(pane = Pane.None, detail = null, pendingLink = null) }

    // --- Links in Mails --------------------------------------------------------------------------------------

    /** Klick auf einen Link: öffnet nichts, merkt nur das Ziel. Nur http, https und mailto. */
    fun askLink(url: String) {
        if (isAllowedLink(url)) _state.update { it.copy(pendingLink = url) }
    }

    fun toggleBodyView() = _state.update { it.copy(showText = !it.showText) }

    fun dismissLink() = _state.update { it.copy(pendingLink = null) }

    /** Bestätigt: Web-Adressen gehen an den Browser, `mailto:` öffnet das eigene Schreiben-Fenster. */
    fun openLink() {
        val url = _state.value.pendingLink ?: return
        _state.update { it.copy(pendingLink = null) }
        if (!isAllowedLink(url)) return
        if (url.startsWith("mailto:", ignoreCase = true)) {
            val to = mailtoAddresses(url).map { Address(null, it) }
            if (to.isNotEmpty()) compose(OutgoingMail(to = to, subject = "", body = ""))
        } else {
            _events.tryEmit(UiEvent.OpenUrl(url))
        }
    }

    // --- Liste: Löschen, Mehrfachauswahl ---------------------------------------------------------------------

    /** Zeilen sofort ausblenden, dann löschen. Bei Fehler kommen sie zurück. */
    fun deleteMails(items: List<EmailSummary>) {
        val client = jmap ?: return
        if (items.isEmpty()) return
        val before = _state.value.messages
        val account = _state.value.activeAccountId
        val trashId = _state.value.boxes.firstOrNull { it.role == "trash" }?.id
        val permanent = trashId == null || items.all { trashId in it.mailboxIds }
        val ids = items.map { it.id }.toSet()
        _state.update {
            val openGone = (it.pane as? Pane.Reading)?.id in ids
            it.copy(
                messages = it.messages.filter { m -> m.id !in ids },
                total = (it.total - items.size).coerceAtLeast(0),
                selection = it.selection.prune(it.messages.map { m -> m.id }.filter { id -> id !in ids }),
                pane = if (openGone) Pane.None else it.pane,
                detail = if (openGone) null else it.detail,
            )
        }
        scope.launch {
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
        _state.update { it.copy(confirmEmptyBoxId = null, pane = if (it.pane is Pane.Reading) Pane.None else it.pane, detail = if (it.pane is Pane.Reading) null else it.detail) }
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
        deleteMails(s.messages.filter { it.id in s.selection })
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

    fun clearScrollTarget() = _state.update { it.copy(scrollToId = null) }
    fun toggleSelection(id: String) = _state.update { it.copy(selection = it.selection.toggle(id)) }
    fun clearSelection() = _state.update { it.copy(selection = MailSelection()) }
    fun selectAllMessages() = _state.update { it.copy(selection = it.selection.selectAll(it.messages.map { m -> m.id })) }

    /** Markiert die ausgewählten Mails in einer Anfrage: sind alle gelesen, als ungelesen, sonst als gelesen. */
    fun markSelection() {
        val s = _state.value
        val chosen = s.messages.filter { it.id in s.selection }
        if (chosen.isEmpty()) return
        val seen = markAsSeenTarget(chosen)
        val ids = chosen.map { it.id }
        op {
            val client = jmap ?: return@op
            client.setSeen(ids, seen)
            val set = ids.toSet()
            _state.update { st ->
                st.copy(
                    messages = st.messages.map { if (it.id in set) it.copy(seen = seen) else it },
                    detail = st.detail?.let { if (it.id in set) it.copy(seen = seen) else it },
                    selection = MailSelection(),
                )
            }
            refreshBoxCounts()
        }
    }

    // --- Glocke: Neue Nachrichten über alle Konten -------------------------------------------------------------

    fun openUnread() {
        _state.update { it.copy(listMode = ListMode.Unread, selection = MailSelection(), unreadLoading = true) }
        loadUnreadList()
    }

    fun showFolder() = _state.update { it.copy(listMode = ListMode.Folder) }

    fun loadUnreadList() {
        scope.launch {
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
            op {
                loadBoxes()
                loadMessages()
            }
        }
        openMessage(u.mail)
    }

    // --- Schreiben -------------------------------------------------------------------------------------------

    fun compose(draft: OutgoingMail? = null) =
        _state.update { it.copy(pane = Pane.Composing(draftWithSignature(draft, it.signature), ++composeKey), error = null) }

    /** Holt die Signatur des aktiven Kontos. Still: Ein Fehler (z. B. Konto ohne Identität) heißt nur „keine Signatur“. */
    private fun loadSignature() {
        val client = jmap ?: return
        val account = _state.value.activeAccountId
        scope.launch {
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
            to.isEmpty() && badTo.isEmpty() -> return fail("Empfänger fehlt")
            badTo.isNotEmpty() || badCc.isNotEmpty() -> return fail("Ungültige Adresse: ${(badTo + badCc).first()}")
        }
        val sending = _state.value.pane
        op {
            val client = jmap ?: return@op
            client.send(OutgoingMail(to, cc, subject, body, base?.inReplyTo, base?.references.orEmpty()))
            _state.update { it.copy(pane = if (it.pane == sending) Pane.None else it.pane, detail = if (it.pane == sending) null else it.detail, info = "Nachricht gesendet") }
            refreshBoxCounts()
        }
    }

    // --- Anhänge ---------------------------------------------------------------------------------------------

    /**
     * Speichert den Anhang im Download-Ordner. Die App öffnet ihn nie selbst: am Rechner könnte ein Anhang
     * ein Programm sein. Die Datei wird wie ein Browser-Download gekennzeichnet, das System warnt dann beim Öffnen.
     */
    fun saveAttachment(a: Attachment) = op {
        val client = jmap ?: return@op
        val target = withContext(Dispatchers.IO) {
            dirs.downloadsDir.mkdirs()
            uniqueTarget(dirs.downloadsDir, safeFileName(a.name))
        }
        client.download(a, target)
        withContext(Dispatchers.IO) { markAsDownloaded(target, dirs.os) }
        _events.tryEmit(UiEvent.AttachmentSaved(target))
    }

    // --- Einstellungen ---------------------------------------------------------------------------------------

    fun openSettings() {
        _state.update {
            it.copy(
                pane = Pane.Settings, detail = null, quota = null, quotaLoaded = false,
                settings = settingsUi(),
            )
        }
        loadQuota()
    }

    fun setNotifications(on: Boolean) {
        settings.notificationsEnabled = on
        // Nach dem Einschalten gilt wieder „erster Lauf“: alte ungelesene Mails werden nicht gemeldet.
        if (on) knownUnread.clear()
        _state.update { it.copy(settings = it.settings.copy(notificationsOn = on)) }
        restartWatcher()
    }

    /** Farbschema wählen. Gilt sofort und bleibt gespeichert. */
    fun setTheme(theme: String) {
        settings.theme = theme
        _state.update { it.copy(settings = it.settings.copy(theme = settings.theme)) }
    }

    fun setInterval(minutes: Int) {
        settings.syncIntervalMinutes = minutes
        _state.update { it.copy(settings = it.settings.copy(intervalMinutes = settings.syncIntervalMinutes)) }
        restartWatcher()
    }

    fun checkNow() = quiet {
        val fresh = pollOnce()
        if (fresh == 0) _state.update { it.copy(info = "Keine neuen Nachrichten") }
    }

    /** Prüft im eingestellten Abstand auf neue Mails, solange die App läuft und der Schalter an ist. */
    private fun restartWatcher() {
        watchJob?.cancel()
        val session = sessionScope ?: return
        if (!settings.notificationsEnabled) return
        watchJob = session.launch {
            runPoll() // Erster Lauf merkt nur den Zustand.
            while (isActive) {
                delay(settings.syncIntervalMinutes * 60_000L)
                runPoll()
            }
        }
    }

    private suspend fun runPoll() {
        try {
            pollOnce()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SessionRevokedException) {
            onRevoked()
        } catch (e: Exception) {
            // Netz weg oder Server kurz nicht da: beim nächsten Lauf wieder versuchen.
        }
    }

    /**
     * Ein Prüflauf über die Posteingänge aller Konten. Der erste Lauf je Konto merkt nur den Zustand.
     * Gibt die Zahl der neuen Mails zurück und meldet sie als [UiEvent.NewMail].
     */
    private suspend fun pollOnce(): Int {
        val client = jmap ?: return 0
        val accounts = _state.value.accounts.ifEmpty { client.session().accounts }
        val scan = client.scanUnread(accounts, 20)
        var fresh = 0
        for (account in scan.checked) {
            val ids = scan.mails.filter { it.accountId == account && !it.mail.seen }.map { it.mail.id }
            val known = knownUnread[account]
            if (known == null) {
                knownUnread[account] = LinkedHashSet(ids)
            } else {
                fresh += ids.count { it !in known }
                known += ids
                while (known.size > KNOWN_IDS_PER_ACCOUNT) known.remove(known.first())
            }
        }
        if (fresh > 0) {
            _events.tryEmit(UiEvent.NewMail(fresh))
            // Liste still auffrischen, wenn nichts ausgewählt ist und nur die erste Seite geladen wurde.
            val s = _state.value
            if (!s.selection.active && s.messages.size <= PAGE_SIZE) loadMessages()
            refreshBoxCounts()
            if (s.listMode == ListMode.Unread) _state.update { it.copy(unreadMails = scan.mails) }
        }
        refreshUnreadAll()
        return fresh
    }

    /**
     * Speicher des Hauptkontos. Eigener Client mit eigener Kontowahl (ohne `activeAccount`),
     * damit das aktive Konto der Liste nie umgestellt wird.
     */
    private fun loadQuota() {
        val base = mailBase ?: return
        val source = tokenSource ?: return
        scope.launch {
            try {
                val q = JmapClient(http, base, source, policy).quota()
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

    // --- Updates: automatisch und auf Nachfrage -------------------------------------------------------------

    fun setAutoUpdateCheck(on: Boolean) {
        settings.autoUpdateCheck = on
        _state.update { it.copy(settings = settingsUi()) }
        restartUpdateWatcher()
    }

    fun setAutoUpdateInstall(on: Boolean) {
        settings.autoUpdateInstall = on
        _state.update { it.copy(settings = settingsUi()) }
    }

    /** Sucht ohne Zutun, solange der Schalter an ist: beim Start, wenn die letzte Suche einen Tag her ist, dann täglich. */
    private fun restartUpdateWatcher() {
        updateJob?.cancel()
        if (!settings.autoUpdateCheck) return
        updateJob = scope.launch {
            while (isActive) {
                val wait = settings.lastUpdateCheck + UPDATE_CHECK_EVERY_MS - now()
                if (wait > 0) delay(wait)
                autoUpdate()
                delay(1_000)
            }
        }
    }

    /** Eine automatische Suche. Meldet nur einen Fund. Fehler bleiben still (keine Meldung ohne Anlass). */
    private suspend fun autoUpdate() {
        val busy = _state.value.update.let { it is UpdateState.Checking || it is UpdateState.Downloading || it is UpdateState.Ready }
        if (busy) {
            settings.lastUpdateCheck = now()
            return
        }
        val result = try {
            updater.check(version)
        } catch (e: CancellationException) {
            throw e
        } catch (e: NetworkException) {
            // Kein Netz: in einer Stunde wieder versuchen.
            settings.lastUpdateCheck = now() - UPDATE_CHECK_EVERY_MS + UPDATE_RETRY_MS
            return
        } catch (e: Exception) {
            settings.lastUpdateCheck = now()
            return
        }
        settings.lastUpdateCheck = now()
        if (result !is UpdateResult.Available) return
        _state.update { it.copy(update = UpdateState.Available(result.info), info = "Neue Version ${result.info.version} verfügbar.") }
        if (settings.autoUpdateInstall) download(result.info, auto = true)
    }

    /** Manuelle Suche (Knopf). Zeigt auch „aktuell“ und Fehler. */
    fun checkUpdate() {
        if (_state.value.update is UpdateState.Checking || _state.value.update is UpdateState.Downloading) return
        _state.update { it.copy(update = UpdateState.Checking) }
        scope.launch {
            val result = try {
                when (val r = updater.check(version)) {
                    is UpdateResult.UpToDate -> UpdateState.UpToDate(r.current)
                    is UpdateResult.Available -> UpdateState.Available(r.info)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UpdateState.Failed(message(e))
            }
            settings.lastUpdateCheck = now()
            _state.update { it.copy(update = result) }
        }
    }

    /** Knopf der Update-Karte: lädt das Paket, oder startet die Installation, wenn es schon geladen ist. */
    fun installUpdate() {
        when (val u = _state.value.update) {
            is UpdateState.Available -> scope.launch { download(u.info, auto = false) }
            is UpdateState.Ready -> _events.tryEmit(UiEvent.InstallUpdate(u.file))
            else -> Unit
        }
    }

    /**
     * Lädt das Paket und prüft die SHA-256. Danach startet die Installation. Bei der automatischen Installation
     * wartet sie, solange eine Nachricht geschrieben wird: die App wird dafür beendet, der Entwurf wäre weg.
     */
    private suspend fun download(info: UpdateInfo, auto: Boolean) {
        _state.update { it.copy(update = UpdateState.Downloading(info)) }
        try {
            val target = withContext(Dispatchers.IO) {
                val dir = File(dirs.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
                File(dir, safeFileName(info.apkName))
            }
            updater.download(info, target)
            _state.update { it.copy(update = UpdateState.Ready(info, target)) }
            if (!auto || _state.value.pane !is Pane.Composing) {
                _events.tryEmit(UiEvent.InstallUpdate(target))
            } else {
                _state.update { it.copy(info = "Version ${info.version} ist geladen. Installation in den Einstellungen starten.") }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _state.update { it.copy(update = UpdateState.Failed(message(e))) }
        }
    }

    fun clearMessage() = _state.update { it.copy(error = null, info = null) }
    fun showError(text: String) = fail(text)

    // --- Intern ----------------------------------------------------------------------------------------------

    private fun fail(text: String) = _state.update { it.copy(error = text) }

    private fun op(block: suspend () -> Unit): Job = scope.launch {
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

    /** Wie [op], aber ohne Fortschrittsbalken und ohne Fehlermeldung. */
    private fun quiet(block: suspend () -> Unit): Job = scope.launch {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SessionRevokedException) {
            onRevoked()
        } catch (e: Exception) {
            // Anzeige bleibt auf dem alten Stand.
        }
    }

    private fun message(e: Exception): String = when (e) {
        is InvalidServerException, is NetworkException, is ServerException, is LoginFailedException -> e.message.orEmpty()
        else -> "Unerwarteter Fehler (${e.javaClass.simpleName})"
    }
}
