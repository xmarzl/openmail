package de.openmail.mail

import android.content.Context

/** Speicher der schon gemeldeten Mail-IDs je Konto. Nur IDs, nie Mailinhalt. */
interface NotifiedStore {
    /** Null = für dieses Konto wurde noch nie ein Zustand gemerkt (erster Lauf). */
    fun load(accountId: String): List<String>?
    fun save(accountId: String, ids: List<String>)
    fun clear()
}

/**
 * Entscheidet, welche ungelesenen Mails neu sind. Merkt je Konto die IDs, für die schon benachrichtigt wurde
 * (die letzten [MAX_IDS]). Der erste Lauf je Konto merkt nur den Zustand und meldet nichts, damit nach der
 * Anmeldung nicht alle alten ungelesenen Mails aufpoppen.
 */
class NewMailDetector(private val store: NotifiedStore) {
    constructor(context: Context) : this(PrefsNotifiedStore(context))

    /** Reine Auswahl: ungelesen und noch nicht gemeldet. Reihenfolge der Eingabe bleibt erhalten. */
    @Suppress("UNUSED_PARAMETER")
    fun newOnes(accountId: String, unread: List<EmailSummary>, alreadyNotified: Set<String>): List<EmailSummary> =
        unread.filter { !it.seen && it.id !in alreadyNotified }.distinctBy { it.id }

    /**
     * Neue Mails dieses Kontos. Erster Lauf (noch kein Zustand): merkt alle aktuell ungelesenen und liefert nichts.
     * Sonst: liefert die neuen, merkt sie aber erst mit [markNotified], wenn die Benachrichtigung angezeigt wurde.
     */
    fun check(accountId: String, unread: List<EmailSummary>): List<EmailSummary> {
        val known = store.load(accountId)
        if (known == null) {
            markNotified(accountId, unread.filter { !it.seen }.map { it.id })
            return emptyList()
        }
        return newOnes(accountId, unread, known.toSet())
    }

    /** Hängt die IDs an und kürzt auf die letzten [MAX_IDS]. Ein leerer Aufruf legt den Zustand des Kontos an. */
    fun markNotified(accountId: String, ids: Collection<String>) {
        val merged = (store.load(accountId).orEmpty() + ids).distinct().takeLast(MAX_IDS)
        store.save(accountId, merged)
    }

    /** Vergisst alles (Abmeldung). Beim nächsten Lauf gilt wieder „erster Lauf“. */
    fun clear() = store.clear()

    companion object {
        const val MAX_IDS = 200
    }
}

/** SharedPreferences: ein Eintrag je Konto, IDs mit Komma getrennt (JMAP-IDs enthalten kein Komma). */
class PrefsNotifiedStore(context: Context) : NotifiedStore {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    override fun load(accountId: String): List<String>? =
        prefs.getString(KEY + accountId, null)?.split(',')?.filter { it.isNotEmpty() }

    override fun save(accountId: String, ids: List<String>) {
        prefs.edit().putString(KEY + accountId, ids.filter { ',' !in it }.joinToString(",")).commit()
    }

    override fun clear() {
        prefs.edit().clear().commit()
    }

    private companion object {
        const val FILE = "openmail_notified"
        const val KEY = "ids_"
    }
}
