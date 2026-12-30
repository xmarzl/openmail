package de.openmail.desktop

import com.github.javakeyring.Keyring
import de.openmail.mail.SecretStore
import de.openmail.mail.StoredSession
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** Ein Eintrag im Schlüsselbund des Systems. Fehler beim Lesen heißen „nicht vorhanden“. */
interface KeyringBackend {
    fun get(key: String): String?
    fun set(key: String, value: String)
    fun delete(key: String)
}

/**
 * Schlüsselbund des Systems: macOS Keychain, Windows Credential Manager (über die Bibliothek java-keyring).
 * Die Verschlüsselung macht das System. Wir bauen keine eigene Kryptografie.
 */
class SystemKeyring private constructor(private val keyring: Keyring) : KeyringBackend {
    override fun get(key: String): String? = runCatching { keyring.getPassword(SERVICE, key) }.getOrNull()
    override fun set(key: String, value: String) = keyring.setPassword(SERVICE, key, value)
    override fun delete(key: String) { runCatching { keyring.deletePassword(SERVICE, key) } }

    companion object {
        const val SERVICE = "OpenMail"

        /** Null, wenn das System keinen Schlüsselbund anbietet (zum Beispiel Linux ohne Secret Service). */
        fun open(): SystemKeyring? = runCatching { SystemKeyring(Keyring.create()) }.getOrNull()
    }
}

/**
 * Sitzung (Serveradressen, Client-ID, Tokens) im Schlüsselbund. Kein Postfach-Passwort.
 *
 * Windows erlaubt je Eintrag nur etwa 1280 Zeichen. Darum wird der Inhalt in Stücke von [chunkSize] Zeichen geteilt:
 * `session` nennt die Zahl der Stücke, `session.0`, `session.1` ... tragen den Inhalt.
 *
 * Die Sitzung wird im Speicher gehalten, damit nicht jede Anfrage den Schlüsselbund fragt. Das ist nur richtig,
 * weil die App nur einmal läuft (siehe Sperre in Main.kt).
 */
class KeyringSecretStore(private val backend: KeyringBackend, private val chunkSize: Int = 1000) : SecretStore {
    private var cache: StoredSession? = null
    private var cacheValid = false

    @Synchronized
    override fun load(): StoredSession? {
        if (cacheValid) return cache
        val loaded = runCatching { read() }.getOrNull()
        cache = loaded
        cacheValid = true
        return loaded
    }

    @Synchronized
    override fun save(session: StoredSession) {
        val text = buildJsonObject {
            put("server", session.serverUrl)
            put("issuer", session.issuerUrl)
            put("client", session.clientId)
            session.accessToken?.let { put("access", it) }
            session.refreshToken?.let { put("refresh", it) }
        }.toString()
        val parts = text.chunked(chunkSize)
        val before = count()
        parts.forEachIndexed { i, part -> backend.set("$KEY.$i", part) }
        backend.set(KEY, "$VERSION:${parts.size}")
        for (i in parts.size until before) backend.delete("$KEY.$i")
        cache = session
        cacheValid = true
    }

    @Synchronized
    override fun clear() {
        val before = count()
        backend.delete(KEY)
        for (i in 0 until maxOf(before, 1)) backend.delete("$KEY.$i")
        cache = null
        cacheValid = true
    }

    private fun count(): Int {
        val head = backend.get(KEY) ?: return 0
        if (!head.startsWith("$VERSION:")) return 0
        return head.substringAfter(':').toIntOrNull()?.takeIf { it in 1..MAX_PARTS } ?: 0
    }

    private fun read(): StoredSession? {
        val n = count()
        if (n == 0) return null
        val parts = (0 until n).map { backend.get("$KEY.$it") ?: return null }
        val text = parts.joinToString("")
        val j: JsonObject = Json.parseToJsonElement(text).jsonObject
        fun s(name: String) = (j[name] as? JsonPrimitive)?.contentOrNull
        return StoredSession(
            serverUrl = s("server") ?: return null,
            issuerUrl = s("issuer") ?: return null,
            clientId = s("client") ?: return null,
            accessToken = s("access"),
            refreshToken = s("refresh"),
        )
    }

    private companion object {
        const val KEY = "session"
        const val VERSION = "v1"
        const val MAX_PARTS = 64
    }
}

/**
 * Notlösung ohne Schlüsselbund: nur im Arbeitsspeicher. Die Anmeldung gilt dann bis zum Beenden der App.
 * Tokens werden nie unverschlüsselt in eine Datei geschrieben.
 */
class MemorySecretStore : SecretStore {
    private var session: StoredSession? = null
    @Synchronized override fun load() = session
    @Synchronized override fun save(session: StoredSession) { this.session = session }
    @Synchronized override fun clear() { session = null }
}
