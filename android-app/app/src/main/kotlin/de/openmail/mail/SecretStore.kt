package de.openmail.mail

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Was nach dem Login gespeichert wird. Kein Postfach-Passwort. */
data class StoredSession(
    /** Mailserver (JMAP). */
    val serverUrl: String,
    /** Anmeldeserver (OIDC-Issuer). Gleich dem Mailserver, wenn Stalwart selbst anmeldet. */
    val issuerUrl: String,
    val clientId: String,
    val accessToken: String?,
    val refreshToken: String?,
)

interface SecretStore {
    fun load(): StoredSession?
    fun save(session: StoredSession)
    fun clear()
}

/**
 * Tokens in EncryptedSharedPreferences. Der Schlüssel liegt im Android Keystore (AES-256-GCM, vom System verwaltet).
 * Wir bauen keine eigene Kryptografie.
 */
class KeystoreSecretStore(context: Context) : SecretStore {
    private val prefs = EncryptedSharedPreferences.create(
        context.applicationContext,
        FILE,
        MasterKey.Builder(context.applicationContext).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    @Synchronized
    override fun load(): StoredSession? {
        val server = prefs.getString(K_SERVER, null) ?: return null
        val client = prefs.getString(K_CLIENT, null) ?: return null
        // Ältere Sitzungen kannten nur einen Server: dort meldete Stalwart selbst an.
        val issuer = prefs.getString(K_ISSUER, null) ?: server
        return StoredSession(server, issuer, client, prefs.getString(K_ACCESS, null), prefs.getString(K_REFRESH, null))
    }

    @Synchronized
    override fun save(session: StoredSession) {
        prefs.edit()
            .putString(K_SERVER, session.serverUrl)
            .putString(K_ISSUER, session.issuerUrl)
            .putString(K_CLIENT, session.clientId)
            .putString(K_ACCESS, session.accessToken)
            .putString(K_REFRESH, session.refreshToken)
            .commit()
    }

    @Synchronized
    override fun clear() {
        prefs.edit().clear().commit()
    }

    private companion object {
        const val FILE = "openmail_session"
        const val K_SERVER = "server"
        const val K_ISSUER = "issuer"
        const val K_CLIENT = "client_id"
        const val K_ACCESS = "access"
        const val K_REFRESH = "refresh"
    }
}
