package de.openmail.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NewMailDetectorTest {
    private class MemoryStore : NotifiedStore {
        val data = mutableMapOf<String, List<String>>()
        override fun load(accountId: String) = data[accountId]
        override fun save(accountId: String, ids: List<String>) { data[accountId] = ids }
        override fun clear() = data.clear()
    }

    private val store = MemoryStore()
    private val detector = NewMailDetector(store)

    private fun mail(id: String, seen: Boolean = false) =
        EmailSummary(id, "S", listOf(Address("Bob", "bob@example.test")), "2026-12-14T10:00:00Z", "", seen, false, setOf("in"))

    @Test fun `newOnes liefert nur ungelesene die noch nicht gemeldet wurden`() {
        val r = detector.newOnes("a", listOf(mail("1"), mail("2"), mail("3", seen = true)), setOf("1"))
        assertEquals(listOf("2"), r.map { it.id })
    }

    @Test fun `newOnes behält die Reihenfolge und entfernt Doppelte`() {
        val r = detector.newOnes("a", listOf(mail("3"), mail("1"), mail("3")), emptySet())
        assertEquals(listOf("3", "1"), r.map { it.id })
    }

    @Test fun `newOnes ohne Mails oder wenn alles gemeldet ist liefert leer`() {
        assertTrue(detector.newOnes("a", emptyList(), emptySet()).isEmpty())
        assertTrue(detector.newOnes("a", listOf(mail("1")), setOf("1")).isEmpty())
    }

    @Test fun `erster Lauf merkt nur den Zustand und meldet nichts`() {
        val r = detector.check("a", listOf(mail("1"), mail("2")))
        assertTrue(r.isEmpty())
        assertEquals(listOf("1", "2"), store.data["a"])
    }

    @Test fun `erster Lauf mit leerem Posteingang legt trotzdem den Zustand an`() {
        assertTrue(detector.check("a", emptyList()).isEmpty())
        assertEquals(emptyList<String>(), store.data["a"])
        // Die erste Mail danach ist neu.
        assertEquals(listOf("9"), detector.check("a", listOf(mail("9"))).map { it.id })
    }

    @Test fun `zweiter Lauf meldet nur neue Mails und erst markNotified merkt sie`() {
        detector.check("a", listOf(mail("1")))
        val fresh = detector.check("a", listOf(mail("2"), mail("1")))
        assertEquals(listOf("2"), fresh.map { it.id })
        // Ohne markNotified (Anzeige fehlgeschlagen) kommt sie beim nächsten Lauf wieder.
        assertEquals(listOf("2"), detector.check("a", listOf(mail("2"), mail("1"))).map { it.id })
        detector.markNotified("a", fresh.map { it.id })
        assertTrue(detector.check("a", listOf(mail("2"), mail("1"))).isEmpty())
    }

    @Test fun `Konten sind getrennt`() {
        detector.check("a", listOf(mail("1")))
        detector.check("b", emptyList())
        assertEquals(listOf("1"), detector.check("b", listOf(mail("1"))).map { it.id })
        assertTrue(detector.check("a", listOf(mail("1"))).isEmpty())
    }

    @Test fun `ein neues Konto beim ersten Mal meldet nichts auch wenn andere Konten schon laufen`() {
        detector.check("a", listOf(mail("1")))
        assertTrue(detector.check("neu", listOf(mail("7"), mail("8"))).isEmpty())
    }

    @Test fun `gemerkt werden nur die letzten 200 je Konto`() {
        detector.markNotified("a", (1..150).map { "m$it" })
        detector.markNotified("a", (151..260).map { "m$it" })
        val ids = store.data["a"]!!
        assertEquals(NewMailDetector.MAX_IDS, ids.size)
        assertEquals("m61", ids.first())
        assertEquals("m260", ids.last())
    }

    @Test fun `markNotified ist idempotent`() {
        detector.markNotified("a", listOf("1", "2"))
        detector.markNotified("a", listOf("2", "1"))
        assertEquals(listOf("1", "2"), store.data["a"])
    }

    @Test fun `clear vergisst alles und der nächste Lauf ist wieder ein erster`() {
        detector.check("a", listOf(mail("1")))
        detector.clear()
        assertNull(store.load("a"))
        assertTrue(detector.check("a", listOf(mail("1"), mail("2"))).isEmpty())
    }
}
