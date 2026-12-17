package de.openmail.mail

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Regeln für Server-Adressen. Standard: nur HTTPS.
 * Klartext-HTTP nur, wenn [allowCleartext] gesetzt ist (nur Debug-Build) und der Host der Emulator-Host
 * oder Loopback ist. Zugangsdaten in der Adresse sind nie erlaubt.
 */
class ServerPolicy(private val allowCleartext: Boolean) {

    /** Nutzereingabe zur Basisadresse. Ohne Schema gilt HTTPS (im Debug-Build bei lokalen Hosts HTTP). */
    fun normalize(input: String): HttpUrl {
        val text = input.trim().trimEnd('/')
        if (text.isEmpty()) throw InvalidServerException("Serveradresse fehlt")
        val withScheme = if (text.contains("://")) {
            text
        } else {
            val host = text.substringBefore('/').substringBefore(':')
            if (allowCleartext && isLocalHost(host)) "http://$text" else "https://$text"
        }
        val url = withScheme.toHttpUrlOrNull() ?: throw InvalidServerException("Serveradresse unlesbar")
        return check(url)
    }

    /** Prüft Schema und Zugangsdaten. */
    fun check(url: HttpUrl): HttpUrl {
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) {
            throw InvalidServerException("Zugangsdaten in der Adresse sind nicht erlaubt")
        }
        when (url.scheme) {
            "https" -> Unit
            "http" -> if (!(allowCleartext && isLocalHost(url.host))) {
                throw InvalidServerException("Nur HTTPS ist erlaubt")
            }
            else -> throw InvalidServerException("Nur HTTPS ist erlaubt")
        }
        return url
    }

    /**
     * Adresse aus einer Serverantwort (Discovery, JMAP-Sitzung). Muss die Regeln erfüllen.
     * Nur im Debug-Build gegen einen lokalen Server: lokale Hosts in der Antwort (zum Beispiel 127.0.0.1,
     * weil der Server seine öffentliche Adresse so kennt) werden auf Host und Port der Basisadresse gelegt.
     */
    fun adopt(raw: String, base: HttpUrl): HttpUrl {
        val url = raw.toHttpUrlOrNull() ?: throw InvalidServerException("Adresse in der Serverantwort unlesbar")
        check(url)
        val local = allowCleartext && isLocalHost(base.host) && isLocalHost(url.host)
        if (local && (url.host != base.host || url.port != base.port || url.scheme != base.scheme)) {
            return url.newBuilder().scheme(base.scheme).host(base.host).port(base.port).build()
        }
        return url
    }

    /** Debug-Build gegen einen lokalen Server (Dev-Instanz). Dort weichen gemeldete Adressen absichtlich ab. */
    fun isLocalDev(url: HttpUrl): Boolean = allowCleartext && isLocalHost(url.host)

    companion object {
        fun isLocalHost(host: String): Boolean =
            host == "10.0.2.2" || host == "127.0.0.1" || host == "localhost" || host == "[::1]" || host == "::1"
    }
}
