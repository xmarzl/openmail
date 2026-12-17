package de.openmail.mail

import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

data class OAuthEndpoints(
    /** Fehlt bei Anbietern ohne dynamische Registrierung (zum Beispiel Authelia). */
    val registration: HttpUrl?,
    val device: HttpUrl,
    val token: HttpUrl,
    /** `scopes_supported` der Discovery, falls angegeben. */
    val scopes: List<String>?,
)

/** Alles, was für den Start der Geräte-Anmeldung nötig ist. */
data class OAuthSetup(val endpoints: OAuthEndpoints, val clientId: String, val scope: String)

data class DeviceCode(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val verificationUriComplete: String?,
    val intervalSeconds: Long,
    val expiresInSeconds: Long,
) {
    // Der Geräte-Code ist geheim und darf nie in Logs oder Meldungen landen.
    override fun toString() = "DeviceCode(userCode=$userCode)"
}

data class Tokens(val access: String, val refresh: String?) {
    override fun toString() = "Tokens(***)"
}

/** Die Anmeldung am Gerät wurde am Server abgelehnt oder ist abgelaufen. */
class LoginFailedException(message: String) : Exception(message)

/**
 * OAuth 2.0 für ein Gerät gegen Stalwart: Discovery (RFC 8414), dynamische Client-Registrierung (RFC 7591),
 * Device Flow (RFC 8628), Refresh mit Rotation. Der Client ist öffentlich (kein Client-Geheimnis).
 */
class OAuthClient(
    private val http: OkHttpClient,
    private val policy: ServerPolicy,
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    private val json = Json { ignoreUnknownKeys = true }

    /**
     * Discovery beim Anmeldeserver (Issuer), nie beim Mailserver. Erst RFC 8414, sonst OpenID Connect.
     * Im Release muss der gemeldete `issuer` zur eingegebenen Adresse passen (Schutz vor vertauschten Anbietern).
     */
    suspend fun discover(issuer: HttpUrl): OAuthEndpoints {
        var lastCode = 0
        for (path in DISCOVERY_PATHS) {
            val url = issuer.newBuilder().encodedPath(path).build()
            http.send(Request.Builder().url(url).get().build()).use { r ->
                if (r.code != 200) { lastCode = r.code; return@use }
                val j = parse(r)
                if (!issuerMatches(j.str("issuer"), issuer.toString()) && !policy.isLocalDev(issuer)) {
                    throw ServerException("Der Anmeldeserver meldet eine andere Adresse als eingegeben")
                }
                fun field(name: String): HttpUrl {
                    val raw = j.str(name) ?: throw ServerException("OAuth-Discovery: $name fehlt")
                    return policy.adopt(raw, issuer)
                }
                val scopes = (j["scopes_supported"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                return OAuthEndpoints(
                    registration = j.str("registration_endpoint")?.let { policy.adopt(it, issuer) },
                    device = field("device_authorization_endpoint"),
                    token = field("token_endpoint"),
                    scopes = scopes,
                )
            }
        }
        throw ServerException("OAuth-Discovery fehlgeschlagen (HTTP $lastCode)")
    }

    /**
     * Bereitet die Anmeldung vor. Mit [fixedClientId] (zum Beispiel `openmail-android` bei Authelia) gibt es keine
     * Registrierung. Ohne feste Client-ID wird dynamisch registriert (Stalwart). Fehlt beides, ist die Anmeldung unmöglich.
     */
    suspend fun prepare(issuer: HttpUrl, fixedClientId: String?, clientName: String): OAuthSetup {
        val ep = discover(issuer)
        val clientId = fixedClientId?.trim()?.takeIf { it.isNotEmpty() }
            ?: ep.registration?.let { register(ep, clientName) }
            ?: throw ServerException("Der Anmeldeserver bietet keine Registrierung. Bitte eine Client-ID eintragen.")
        return OAuthSetup(ep, clientId, chooseScope(ep.scopes))
    }

    /** Registriert die App als öffentlichen Client. Gibt die Client-ID zurück. */
    suspend fun register(ep: OAuthEndpoints, clientName: String): String {
        val target = ep.registration ?: throw ServerException("Keine Registrierung möglich")
        val body = buildJsonObject {
            put("client_name", clientName)
            put("redirect_uris", buildJsonArray { add(JsonPrimitive("http://127.0.0.1/callback")) })
            put("token_endpoint_auth_method", "none")
            put("grant_types", buildJsonArray {
                add(JsonPrimitive("authorization_code"))
                add(JsonPrimitive("refresh_token"))
                add(JsonPrimitive(DEVICE_GRANT))
            })
            put("response_types", buildJsonArray { add(JsonPrimitive("code")) })
            put("scope", MAIL_SCOPE)
        }
        val req = Request.Builder().url(target)
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        http.send(req).use { r ->
            if (r.code != 200 && r.code != 201) throw ServerException("Registrierung abgelehnt (HTTP ${r.code})")
            return parse(r).str("client_id") ?: throw ServerException("Registrierung: client_id fehlt")
        }
    }

    suspend fun startDevice(ep: OAuthEndpoints, clientId: String, scope: String): DeviceCode {
        val form = FormBody.Builder().add("client_id", clientId).add("scope", scope).build()
        http.send(Request.Builder().url(ep.device).post(form).build()).use { r ->
            val j = parseOrEmpty(r)
            if (r.code != 200) throw ServerException("Geräte-Anmeldung abgelehnt (HTTP ${r.code} ${j.str("error").orEmpty()})")
            fun need(n: String) = j.str(n) ?: throw ServerException("Geräte-Anmeldung: $n fehlt")
            return DeviceCode(
                deviceCode = need("device_code"),
                userCode = need("user_code"),
                verificationUri = need("verification_uri"),
                verificationUriComplete = j.str("verification_uri_complete"),
                intervalSeconds = (j["interval"]?.jsonPrimitive?.longOrNull ?: 5L).coerceAtLeast(1),
                expiresInSeconds = j["expires_in"]?.jsonPrimitive?.longOrNull ?: 600L,
            )
        }
    }

    /** Fragt im vorgegebenen Abstand ab, bis der Nutzer bestätigt, ablehnt oder der Code abläuft. */
    suspend fun awaitDevice(ep: OAuthEndpoints, clientId: String, code: DeviceCode): Tokens {
        var interval = code.intervalSeconds
        var waited = 0L
        while (waited < code.expiresInSeconds) {
            pause(interval * 1000)
            waited += interval
            val form = FormBody.Builder()
                .add("grant_type", DEVICE_GRANT)
                .add("device_code", code.deviceCode)
                .add("client_id", clientId)
                .build()
            http.send(Request.Builder().url(ep.token).post(form).build()).use { r ->
                if (r.code == 200) return tokens(parse(r))
                if (r.code == 429) { interval += 5; return@use } // Server bremst: wie slow_down behandeln
                when (val err = parseOrEmpty(r).str("error").orEmpty()) {
                    "authorization_pending" -> Unit
                    "slow_down" -> interval += 5
                    "access_denied" -> throw LoginFailedException("Anmeldung abgelehnt")
                    "expired_token" -> throw LoginFailedException("Anmeldecode abgelaufen. Bitte erneut anmelden")
                    else -> throw ServerException("Token-Abfrage fehlgeschlagen (HTTP ${r.code} $err)")
                }
            }
        }
        throw LoginFailedException("Anmeldecode abgelaufen. Bitte erneut anmelden")
    }

    /** Neues Access-Token. HTTP 400 oder 401 heißt: Anmeldung ungültig (widerrufen, gesperrt, abgelaufen). */
    suspend fun refresh(ep: OAuthEndpoints, clientId: String, refreshToken: String): Tokens {
        val form = FormBody.Builder()
            .add("grant_type", "refresh_token")
            .add("refresh_token", refreshToken)
            .add("client_id", clientId)
            .build()
        http.send(Request.Builder().url(ep.token).post(form).build()).use { r ->
            return when (r.code) {
                200 -> tokens(parse(r))
                400, 401 -> throw SessionRevokedException()
                else -> throw ServerException("Token-Erneuerung fehlgeschlagen (HTTP ${r.code})")
            }
        }
    }

    private fun tokens(j: JsonObject) = Tokens(
        access = j.str("access_token") ?: throw ServerException("access_token fehlt"),
        refresh = j.str("refresh_token"),
    )

    private suspend fun parse(r: Response): JsonObject = try {
        json.parseToJsonElement(r.text()).jsonObject
    } catch (e: Exception) {
        throw ServerException("Serverantwort ist kein JSON (HTTP ${r.code})")
    }

    private suspend fun parseOrEmpty(r: Response): JsonObject = try {
        json.parseToJsonElement(r.text()).jsonObject
    } catch (e: Exception) {
        JsonObject(emptyMap())
    }

    companion object {
        const val MAIL_SCOPE = "urn:ietf:params:oauth:scope:mail"
        val OIDC_SCOPES = listOf("openid", "profile", "email", "offline_access")
        private val DISCOVERY_PATHS = listOf("/.well-known/oauth-authorization-server", "/.well-known/openid-configuration")

        /**
         * Nur wenn der Anbieter den Mail-Scope nennt (Stalwart), wird er angefragt.
         * Sonst gelten die OpenID-Scopes, soweit der Anbieter sie kennt (Authelia). `offline_access` liefert das Refresh-Token.
         */
        /** Der gemeldete `issuer` muss zur eingegebenen Adresse passen. Fehlt er, wird nichts geprüft. */
        fun issuerMatches(reported: String?, expected: String): Boolean =
            reported == null || reported.trimEnd('/') == expected.trimEnd('/')

        fun chooseScope(supported: List<String>?): String {
            if (supported != null && MAIL_SCOPE in supported) return MAIL_SCOPE
            val usable = if (supported == null) OIDC_SCOPES else OIDC_SCOPES.filter { it in supported }.ifEmpty { OIDC_SCOPES }
            return usable.joinToString(" ")
        }
        const val DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"
    }
}

internal fun JsonObject.str(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
internal fun JsonObject.int(name: String): Int? = (this[name] as? JsonPrimitive)?.intOrNull
