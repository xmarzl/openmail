package de.openmail.mail

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl

/** Liefert das Bearer-Token. Erneuert es bei Bedarf. */
interface TokenSource {
    /**
     * [stale] = Token, das der Server gerade mit 401 abgelehnt hat (oder null beim ersten Versuch).
     * Wirft [SessionRevokedException], wenn der Server auch das Refresh-Token ablehnt.
     */
    suspend fun token(stale: String?): String
}

/**
 * Hält Access- und Refresh-Token. Erneuert unter einem Mutex: ein ersetztes Refresh-Token zweimal zu senden
 * löscht am Server die ganze Anmeldung. Bei Sperre werden die Tokens lokal gelöscht und [revoked] meldet es.
 *
 * Der Mutex gilt für den ganzen Prozess: Die Oberfläche und der Hintergrund-Worker (MailSyncWorker) haben je eine eigene
 * Instanz, lesen aber denselben Speicher. Mit einem Mutex je Instanz könnten beide dasselbe Refresh-Token gleichzeitig senden.
 */
class SessionTokenSource(
    private val store: SecretStore,
    private val oauth: OAuthClient,
    /** Anmeldeserver (Issuer). Nie der Mailserver. */
    private val issuer: HttpUrl,
) : TokenSource {
    private var endpoints: OAuthEndpoints? = null
    private val _revoked = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val revoked: SharedFlow<Unit> = _revoked

    override suspend fun token(stale: String?): String = refreshLock.withLock {
        val current = store.load() ?: throw SessionRevokedException()
        val access = current.accessToken
        if (access != null && access != stale) return access
        val refresh = current.refreshToken ?: run { revoke(); throw SessionRevokedException() }
        try {
            val ep = endpoints ?: oauth.discover(issuer).also { endpoints = it }
            val fresh = oauth.refresh(ep, current.clientId, refresh)
            // Neues Refresh-Token (Rotation) sofort sichern. Fehlt es in der Antwort, bleibt das alte gültig.
            store.save(current.copy(accessToken = fresh.access, refreshToken = fresh.refresh ?: refresh))
            fresh.access
        } catch (e: SessionRevokedException) {
            revoke()
            throw e
        }
    }

    private fun revoke() {
        store.clear()
        _revoked.tryEmit(Unit)
    }

    private companion object {
        val refreshLock = Mutex()
    }
}
