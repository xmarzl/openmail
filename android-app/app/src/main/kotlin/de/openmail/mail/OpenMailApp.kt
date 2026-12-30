package de.openmail.mail

import android.app.Activity
import android.app.Application
import android.os.Bundle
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

    /** Die Oberfläche ist sichtbar. Dann installiert die Hintergrundsuche kein Update (das Installieren beendet die App). */
    @Volatile var inForeground: Boolean = false
        private set
    private var started = 0

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) { started++; inForeground = true }
            override fun onActivityStopped(activity: Activity) { started = (started - 1).coerceAtLeast(0); inForeground = started > 0 }
            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = Unit
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
        // Tägliche Update-Suche, wenn der Schalter an ist (Vorgabe). Unabhängig von der Anmeldung, ohne Token.
        if (settings.autoUpdateCheck) UpdateSync.schedule(this) else UpdateSync.cancel(this)
    }
}
