package de.openmail.mail

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Dispatcher
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

fun newHttpClient(): OkHttpClient = OkHttpClient.Builder()
    // Der Mailserver erlaubt 4 gleichzeitige Anfragen (maxConcurrentRequests). Mehr gibt es nie.
    .dispatcher(Dispatcher().apply { maxRequests = 8; maxRequestsPerHost = 4 })
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(60, TimeUnit.SECONDS)
    .callTimeout(120, TimeUnit.SECONDS)
    // Nie von HTTPS auf HTTP weiterleiten lassen.
    .followSslRedirects(false)
    .build()

/** Führt die Anfrage ohne Thread-Blockade aus. Abbruch der Coroutine bricht den Aufruf ab. */
internal suspend fun OkHttpClient.send(request: Request): Response = suspendCancellableCoroutine { cont ->
    val call = newCall(request)
    cont.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            // Nur die Fehlerklasse. Nie URL oder Inhalt, damit nichts Sensibles im Log landet.
            if (cont.isActive) cont.resumeWithException(NetworkException("Server nicht erreichbar (${e.javaClass.simpleName})"))
        }

        override fun onResponse(call: Call, response: Response) {
            if (cont.isActive) cont.resume(response) else response.close()
        }
    })
}

/** Liest den Antworttext auf dem IO-Thread. Auf dem Main-Thread wirft Android sonst eine NetworkOnMainThreadException. */
internal suspend fun Response.text(): String = withContext(Dispatchers.IO) { body?.string().orEmpty() }
