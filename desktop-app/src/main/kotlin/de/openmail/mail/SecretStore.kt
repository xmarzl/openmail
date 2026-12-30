package de.openmail.mail

/*
 * Gleiche Schnittstelle wie in der Android-App (dort in SecretStore.kt zusammen mit dem Android-Keystore).
 * Der gemeinsame Kern (TokenSource) hängt nur an dieser Schnittstelle. Die Ablage selbst ist je System eigen:
 * hier der Schlüsselbund des Systems, siehe de.openmail.desktop.KeyringSecretStore.
 */

/** Was nach dem Login gespeichert wird. Kein Postfach-Passwort. */
data class StoredSession(
    /** Mailserver (JMAP). */
    val serverUrl: String,
    /** Anmeldeserver (OIDC-Issuer). Gleich dem Mailserver, wenn Stalwart selbst anmeldet. */
    val issuerUrl: String,
    val clientId: String,
    val accessToken: String?,
    val refreshToken: String?,
) {
    // Tokens dürfen nie in Logs oder Meldungen landen.
    override fun toString() = "StoredSession(***)"
}

interface SecretStore {
    fun load(): StoredSession?
    fun save(session: StoredSession)
    fun clear()
}
