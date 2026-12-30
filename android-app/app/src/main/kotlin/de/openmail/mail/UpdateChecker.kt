package de.openmail.mail

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest

data class UpdateInfo(
    val version: String,
    val tag: String,
    val apkName: String,
    val apkUrl: HttpUrl,
    val size: Long,
    /** SHA-256 der APK als Hex (aus `digest` des Assets oder aus einer `.sha256`-Datei). Fehlt sie, wird nicht installiert. */
    val sha256Url: HttpUrl?,
    val sha256: String?,
    val notes: String,
)

sealed interface UpdateResult {
    data class UpToDate(val current: String) : UpdateResult
    data class Available(val info: UpdateInfo) : UpdateResult
}

/**
 * Update über GitHub Releases (öffentliche API, ohne Token).
 * Diese Klasse sucht und lädt nur, wenn sie aufgerufen wird. Wann das geschieht (auf Nachfrage, beim Start,
 * täglich im Hintergrund), entscheiden die Apps nach den Schaltern in ihren Einstellungen.
 *
 * Schutz:
 * - Nur HTTPS (Klartext nur im Debug-Build zu lokalen Hosts, siehe [ServerPolicy]).
 * - Download-Adressen nur von `github.com`, `*.githubusercontent.com` oder dem Host der API-Adresse.
 * - SHA-256 der Datei muss mit der Angabe im Release übereinstimmen, sonst wird die Datei gelöscht.
 * - Die eigentliche Absicherung macht Android: Ein Update wird nur installiert, wenn der Signierschlüssel
 *   zur installierten App passt.
 */
class UpdateChecker(
    private val http: OkHttpClient,
    private val policy: ServerPolicy,
    private val apiBase: HttpUrl,
    private val repo: String,
    /** Dateiendung des Installationspakets im Release. Android: `.apk`. Die Desktop-App nutzt `.dmg` oder `.msi`. */
    private val assetSuffix: String = ".apk",
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun check(currentVersion: String): UpdateResult {
        if (!REPO.matches(repo)) throw InvalidServerException("Update-Quelle unzulässig")
        val url = policy.check(apiBase).newBuilder().encodedPath("/repos/$repo/releases/latest").build()
        val req = Request.Builder().url(url).header("Accept", "application/vnd.github+json").get().build()
        http.send(req).use { r ->
            when (r.code) {
                200 -> Unit
                404 -> throw ServerException("Noch kein Release veröffentlicht. Im GitHub-Bereich Releases von $repo fehlt eine veröffentlichte Version (oder das Repo ist nicht öffentlich).")
                403, 429 -> throw ServerException("GitHub bremst Anfragen. Bitte später erneut suchen.")
                else -> throw ServerException("Update-Abfrage fehlgeschlagen (HTTP ${r.code})")
            }
            val j = try {
                json.parseToJsonElement(r.text()).jsonObject
            } catch (e: Exception) {
                throw ServerException("Antwort von GitHub unlesbar (${e.javaClass.simpleName})")
            }
            if ((j["draft"] as? JsonPrimitive)?.content == "true" || (j["prerelease"] as? JsonPrimitive)?.content == "true") {
                return UpdateResult.UpToDate(currentVersion)
            }
            val tag = j.str("tag_name") ?: throw ServerException("Release ohne Versionsnummer")
            val version = tag.removePrefix("v").removePrefix("V")
            if (!isNewer(version, currentVersion)) return UpdateResult.UpToDate(currentVersion)
            val assets = (j["assets"] as? JsonArray ?: JsonArray(emptyList())).map { it.jsonObject }
            val apk = assets.firstOrNull { it.str("name")?.endsWith(assetSuffix) == true }
                ?: throw ServerException(
                    if (assetSuffix == ".apk") "Das Release $tag enthält keine APK-Datei"
                    else "Das Release $tag enthält kein Paket für dieses System ($assetSuffix)",
                )
            val name = apk.str("name").orEmpty()
            val apkUrl = downloadUrl(apk.str("browser_download_url"))
            val digest = apk.str("digest")?.removePrefix("sha256:")?.lowercase()?.takeIf { HEX64.matches(it) }
            val sumAsset = assets.firstOrNull { it.str("name") == "$name.sha256" }
            return UpdateResult.Available(
                UpdateInfo(
                    version = version,
                    tag = tag,
                    apkName = name,
                    apkUrl = apkUrl,
                    size = (apk["size"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
                    sha256Url = if (digest == null && sumAsset != null) downloadUrl(sumAsset.str("browser_download_url")) else null,
                    sha256 = digest,
                    notes = j.str("body").orEmpty().take(2000),
                ),
            )
        }
    }

    /** Lädt die APK nach [target] und prüft die SHA-256. Bei Fehler wird die Datei gelöscht. */
    suspend fun download(info: UpdateInfo, target: File) {
        if (info.size > MAX_APK_BYTES) throw ServerException("Update-Datei zu groß")
        val expected = info.sha256 ?: info.sha256Url?.let { fetchChecksum(it) }
            ?: throw ServerException("Das Release enthält keine Prüfsumme. Es wird nicht installiert.")
        http.send(Request.Builder().url(info.apkUrl).get().build()).use { r ->
            if (r.code != 200) throw ServerException("Download fehlgeschlagen (HTTP ${r.code})")
            val body = r.body ?: throw ServerException("Download ohne Inhalt")
            withContext(Dispatchers.IO) {
                val digest = MessageDigest.getInstance("SHA-256")
                var total = 0L
                try {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { out ->
                        body.byteStream().use { input ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                val n = input.read(buf)
                                if (n < 0) break
                                total += n
                                if (total > MAX_APK_BYTES) throw ServerException("Update-Datei zu groß")
                                digest.update(buf, 0, n)
                                out.write(buf, 0, n)
                            }
                        }
                    }
                    val actual = digest.digest().joinToString("") { "%02x".format(it) }
                    if (!actual.equals(expected, ignoreCase = true)) {
                        throw ServerException("Prüfsumme stimmt nicht. Die Datei wurde verworfen.")
                    }
                } catch (e: Exception) {
                    target.delete()
                    throw e
                }
            }
        }
    }

    private suspend fun fetchChecksum(url: HttpUrl): String {
        http.send(Request.Builder().url(url).get().build()).use { r ->
            if (r.code != 200) throw ServerException("Prüfsumme nicht abrufbar (HTTP ${r.code})")
            val text = r.text().take(4096)
            val hash = text.trim().split(Regex("\\s+")).firstOrNull()?.lowercase().orEmpty()
            if (!HEX64.matches(hash)) throw ServerException("Prüfsummen-Datei unlesbar")
            return hash
        }
    }

    internal fun downloadUrl(raw: String?): HttpUrl {
        val url = raw?.toHttpUrlOrNull() ?: throw ServerException("Release enthält eine ungültige Download-Adresse")
        policy.check(url)
        val host = url.host
        val ok = host == "github.com" || host.endsWith(".githubusercontent.com") || host == apiBase.host
        if (!ok) throw ServerException("Download-Adresse von unbekanntem Host abgelehnt")
        return url
    }

    companion object {
        const val MAX_APK_BYTES = 100L * 1024 * 1024
        private val HEX64 = Regex("^[0-9a-fA-F]{64}$")
        private val REPO = Regex("^[A-Za-z0-9_-][A-Za-z0-9_.-]*/[A-Za-z0-9_-][A-Za-z0-9_.-]*$")

        /** Vergleicht Versionsnummern wie `0.2.0` oder `1.10`. Zusätze nach `-` oder `+` zählen nicht. */
        fun isNewer(candidate: String, current: String): Boolean {
            fun parts(v: String) = v.substringBefore('-').substringBefore('+').split('.').map { it.toIntOrNull() ?: 0 }
            val a = parts(candidate)
            val b = parts(current)
            for (i in 0 until maxOf(a.size, b.size)) {
                val x = a.getOrElse(i) { 0 }
                val y = b.getOrElse(i) { 0 }
                if (x != y) return x > y
            }
            return false
        }
    }
}
