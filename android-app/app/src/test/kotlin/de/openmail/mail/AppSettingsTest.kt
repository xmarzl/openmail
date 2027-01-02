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

    @Test fun `Update-Schalter haben die Vorgaben Suche an und Installieren aus`() {
        val s = AppSettings(FakePrefs())
        assertEquals(true, s.autoUpdateCheck)
        assertEquals(false, s.autoUpdateInstall)
        assertEquals(0L, s.lastUpdateCheckAt)
        assertEquals("", s.notifiedUpdateVersion)
    }

    @Test fun `Update-Schalter werden gespeichert und bleiben getrennt`() {
        val prefs = FakePrefs()
        AppSettings(prefs).apply {
            autoUpdateCheck = false
            autoUpdateInstall = true
            lastUpdateCheckAt = 1_700_000_000_000L
            notifiedUpdateVersion = "0.3.0"
        }
        val s = AppSettings(prefs)
        assertEquals(false, s.autoUpdateCheck)
        assertEquals(true, s.autoUpdateInstall)
        assertEquals(1_700_000_000_000L, s.lastUpdateCheckAt)
        assertEquals("0.3.0", s.notifiedUpdateVersion)
        // Die anderen Einstellungen bleiben unberührt.
        assertEquals(true, s.notificationsEnabled)
        assertEquals(15, s.syncIntervalMinutes)
        s.autoUpdateCheck = true
        assertEquals(true, AppSettings(prefs).autoUpdateInstall)
    }

    @Test fun `Farbschema folgt dem Gerät, bis der Nutzer hell oder dunkel wählt`() {
        val s = AppSettings(FakePrefs())
        assertEquals("system", s.theme)
        assertEquals(true, AppSettings.useDark(s.theme, systemDark = true))
        assertEquals(false, AppSettings.useDark(s.theme, systemDark = false))
        s.theme = "dark"
        assertEquals(true, AppSettings.useDark(s.theme, systemDark = false))
        s.theme = "light"
        assertEquals(false, AppSettings.useDark(s.theme, systemDark = true))
        s.theme = "bunt"
        assertEquals("system", s.theme)
    }
}
