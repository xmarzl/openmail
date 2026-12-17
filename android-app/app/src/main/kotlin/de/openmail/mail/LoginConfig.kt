package de.openmail.mail

import okhttp3.HttpUrl

/**
 * Eingaben der Anmeldeseite, geprüft.
 * - [mailUrl]: Mailserver, spricht nur JMAP.
 * - [issuerUrl]: Anmeldeserver (OIDC). Leer heißt: Der Mailserver meldet selbst an (Stalwart).
 * - [clientId]: feste Client-ID. Leer heißt: dynamisch registrieren (Stalwart).
 */
data class LoginConfig(val mailUrl: HttpUrl, val issuerUrl: HttpUrl, val clientId: String?) {
    companion object {
        fun resolve(mail: String, issuer: String, clientId: String, policy: ServerPolicy): LoginConfig {
            val mailUrl = policy.normalize(mail)
            val issuerUrl = if (issuer.isBlank()) mailUrl else policy.normalize(issuer)
            return LoginConfig(mailUrl, issuerUrl, clientId.trim().ifEmpty { null })
        }
    }
}
