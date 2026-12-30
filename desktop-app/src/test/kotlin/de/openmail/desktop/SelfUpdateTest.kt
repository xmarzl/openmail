package de.openmail.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SelfUpdateTest {
    @get:Rule val tmp = TemporaryFolder()
    private val mac = "/Applications/OpenMail.app/Contents/MacOS/OpenMail"

    @Test fun `Programmordner auf macOS aus dem Pfad des Startprogramms`() {
        assertEquals(File("/Applications/OpenMail.app"), macAppBundle(mac))
        assertNull(macAppBundle(null))
        assertNull(macAppBundle("/usr/bin/java"))
        assertNull(macAppBundle("/opt/openmail/bin/OpenMail"))
    }

    @Test fun `macOS startet den Helfer mit Prozess Paket und Programm als Argumente`() {
        val dmg = tmp.newFile("openmail-0.2.0.dmg")
        var cmd: List<String>? = null
        val r = startInstall(dmg, Os.MAC, mac, 4711, tmp.root, open = { error("darf nicht geöffnet werden") }, spawn = { cmd = it; true })
        assertEquals(InstallStart.RESTARTING, r)
        assertEquals(listOf("/bin/sh", File(tmp.root, "update.sh").path, "4711", dmg.path, File("/Applications/OpenMail.app").path), cmd)
        val script = File(tmp.root, "update.sh").readText()
        // Im Helfer steht kein Pfad: nichts aus einem Dateinamen kann als Befehl gelesen werden.
        assertFalse(script.contains(dmg.path))
        assertTrue(script.contains("hdiutil attach -nobrowse -readonly"))
        assertTrue(script.startsWith("#!/bin/sh\n"))
    }

    @Test fun `Windows installiert ohne Fragen und startet neu`() {
        val msi = tmp.newFile("openmail-0.2.0.msi")
        var cmd: List<String>? = null
        val exe = "C:\\Users\\alice\\AppData\\Local\\OpenMail\\OpenMail.exe"
        val r = startInstall(msi, Os.WINDOWS, exe, 1, tmp.root, open = { error("darf nicht geöffnet werden") }, spawn = { cmd = it; true })
        assertEquals(InstallStart.RESTARTING, r)
        assertEquals(listOf("cmd.exe", "/c"), cmd!!.take(2))
        assertTrue(cmd!![2].contains("msiexec /i \"${msi.path}\" /passive /norestart"))
        assertTrue(cmd!![2].endsWith("start \"\" \"${File(exe).path}\""))
    }

    @Test fun `Pfad mit Anführungszeichen oder Prozentzeichen wird nicht in einen Befehl gesetzt`() {
        assertNull(windowsUpdateCommand(File("C:/x/a\" & calc & \".msi"), File("C:/x/OpenMail.exe")))
        assertNull(windowsUpdateCommand(File("C:/x/%COMSPEC%.msi"), File("C:/x/OpenMail.exe")))
    }

    @Test fun `ohne installierte App oder mit fremdem Paket öffnet das System die Datei`() {
        val dmg = tmp.newFile("openmail-0.2.0.dmg")
        var opened: File? = null
        val noSpawn: (List<String>) -> Boolean = { error("darf nichts starten") }
        assertEquals(InstallStart.OPENED, startInstall(dmg, Os.MAC, null, 1, tmp.root, open = { opened = it; true }, spawn = noSpawn))
        assertEquals(dmg, opened)
        assertEquals(InstallStart.OPENED, startInstall(dmg, Os.WINDOWS, "C:/x/OpenMail.exe", 1, tmp.root, open = { true }, spawn = noSpawn))
        assertEquals(InstallStart.OPENED, startInstall(dmg, Os.LINUX, "/opt/openmail/bin/OpenMail", 1, tmp.root, open = { true }, spawn = noSpawn))
        assertEquals(InstallStart.FAILED, startInstall(dmg, Os.LINUX, null, 1, tmp.root, open = { false }, spawn = noSpawn))
    }

    @Test fun `scheitert der Helfer öffnet das System das Paket`() {
        val dmg = tmp.newFile("openmail-0.2.0.dmg")
        assertEquals(InstallStart.OPENED, startInstall(dmg, Os.MAC, mac, 1, tmp.root, open = { true }, spawn = { false }))
    }
}
