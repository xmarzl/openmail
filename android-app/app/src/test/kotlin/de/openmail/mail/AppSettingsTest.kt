package de.openmail.mail

import org.junit.Assert.assertEquals
import org.junit.Test

class AppSettingsTest {
    @Test fun `erlaubte Abstände bleiben`() {
        listOf(15, 30, 60).forEach { assertEquals(it, AppSettings.normalizeInterval(it)) }
    }

    @Test fun `andere Werte gehen auf den nächsten erlaubten`() {
        assertEquals(15, AppSettings.normalizeInterval(1))
        assertEquals(15, AppSettings.normalizeInterval(0))
        assertEquals(15, AppSettings.normalizeInterval(-5))
        assertEquals(15, AppSettings.normalizeInterval(22))
        assertEquals(30, AppSettings.normalizeInterval(23))
        assertEquals(30, AppSettings.normalizeInterval(40))
        assertEquals(60, AppSettings.normalizeInterval(46))
        assertEquals(60, AppSettings.normalizeInterval(1000))
    }

    @Test fun `Standard ist 15 Minuten`() {
        assertEquals(15, AppSettings.DEFAULT_INTERVAL)
    }
}
