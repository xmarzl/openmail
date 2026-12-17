package de.openmail.mail

import android.app.Application
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient

/** Hält die langlebigen Objekte. Der Keystore-Speicher wird erst beim ersten Zugriff angelegt. */
class OpenMailApp : Application() {
    val http: OkHttpClient by lazy { newHttpClient() }
    val policy = ServerPolicy(allowCleartext = BuildConfig.ALLOW_CLEARTEXT)
    val oauth: OAuthClient by lazy { OAuthClient(http, policy) }
    val updater: UpdateChecker by lazy { UpdateChecker(http, policy, BuildConfig.UPDATE_API_BASE.toHttpUrl(), BuildConfig.UPDATE_REPO) }
    val store: SecretStore by lazy { KeystoreSecretStore(this) }
    val settings: AppSettings by lazy { AppSettings(this) }
    val detector: NewMailDetector by lazy { NewMailDetector(this) }
}
