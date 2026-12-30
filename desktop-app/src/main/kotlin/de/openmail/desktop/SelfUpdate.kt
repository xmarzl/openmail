package de.openmail.desktop

import java.io.File

/*
 * Installation eines geladenen und geprüften Update-Pakets ohne Rückfrage.
 * Das geht nur aus einer installierten App (dort nennt die Laufzeit den Pfad des Startprogramms in
 * `jpackage.app-path`). Beim Start aus der Entwicklung gibt es keinen Pfad, dann öffnet das System das Paket.
 *
 * Stand 30.12.2026: Die Befehle sind auf echtem macOS und Windows noch nicht gelaufen (docs/sicherheit.md).
 */

/** Was nach dem Start der Installation geschieht. */
enum class InstallStart {
    /** Ein Helfer installiert und startet die App neu. Die App muss sich jetzt beenden. */
    RESTARTING,
    /** Das System hat das Paket geöffnet. Der Nutzer installiert selbst. */
    OPENED,
    FAILED,
}

/** `…/OpenMail.app/Contents/MacOS/OpenMail` ergibt `…/OpenMail.app`. Null, wenn der Pfad nicht so aussieht. */
fun macAppBundle(launcher: String?): File? {
    val macOs = launcher?.let { File(it).parentFile } ?: return null
    val contents = macOs.parentFile ?: return null
    val bundle = contents.parentFile ?: return null
    return bundle.takeIf { macOs.name == "MacOS" && contents.name == "Contents" && bundle.name.endsWith(".app") }
}

/**
 * Helfer für macOS. Wartet, bis die App beendet ist, bindet das Paket ein, ersetzt das Programm und startet es.
 * Alle Angaben kommen als Argumente ($1 Prozess, $2 Paket, $3 Programm), nichts wird in den Text eingesetzt.
 * Scheitert das Ersetzen (zum Beispiel fehlende Schreibrechte), öffnet der Helfer das Paket zum Installieren von Hand.
 */
val MAC_UPDATE_SCRIPT = """
    #!/bin/sh
    PID="${'$'}1"; DMG="${'$'}2"; APP="${'$'}3"
    while kill -0 "${'$'}PID" 2>/dev/null; do sleep 0.5; done
    MNT=${'$'}(mktemp -d /tmp/openmail-update.XXXXXX) || exit 1
    if ! hdiutil attach -nobrowse -readonly -mountpoint "${'$'}MNT" "${'$'}DMG" >/dev/null; then open "${'$'}DMG"; exit 1; fi
    SRC=${'$'}(ls -d "${'$'}MNT"/*.app 2>/dev/null | head -n 1)
    OK=1
    if [ -d "${'$'}SRC" ] && ditto "${'$'}SRC" "${'$'}APP.neu"; then
        rm -rf "${'$'}APP.alt"
        if mv "${'$'}APP" "${'$'}APP.alt" && mv "${'$'}APP.neu" "${'$'}APP"; then rm -rf "${'$'}APP.alt"; OK=0; else mv "${'$'}APP.alt" "${'$'}APP" 2>/dev/null; fi
    fi
    rm -rf "${'$'}APP.neu"
    hdiutil detach "${'$'}MNT" >/dev/null; rmdir "${'$'}MNT" 2>/dev/null
    if [ "${'$'}OK" -ne 0 ]; then open "${'$'}DMG"; fi
    open "${'$'}APP"
""".trimIndent() + "\n"

/** Befehl für macOS: Helfer mit Prozessnummer, Paket und Programm. */
fun macUpdateCommand(script: File, pid: Long, dmg: File, bundle: File): List<String> =
    listOf("/bin/sh", script.path, pid.toString(), dmg.path, bundle.path)

/**
 * Befehl für Windows: Der Windows-Installer zeigt nur einen Fortschrittsbalken (`/passive`) und stellt keine Fragen.
 * Die App ist für den Benutzer installiert, darum sind keine Administratorrechte nötig. Danach startet die App neu.
 * Pfade stehen in Anführungszeichen. Ein Pfad mit Anführungszeichen wird abgelehnt (in Windows-Pfaden nicht erlaubt).
 */
fun windowsUpdateCommand(msi: File, launcher: File): List<String>? {
    if ('"' in msi.path || '"' in launcher.path || '%' in msi.path || '%' in launcher.path) return null
    return listOf("cmd.exe", "/c", "start \"\" /wait msiexec /i \"${msi.path}\" /passive /norestart & start \"\" \"${launcher.path}\"")
}

/**
 * Startet die Installation. [launcher] ist der Pfad des Startprogramms der installierten App oder null.
 * [open] übergibt das Paket dem System (Rückfall). [spawn] startet einen losgelösten Prozess.
 */
fun startInstall(
    file: File, os: Os, launcher: String?, pid: Long, scriptDir: File,
    open: (File) -> Boolean,
    spawn: (List<String>) -> Boolean = { cmd -> runCatching { ProcessBuilder(cmd).inheritIO().start() }.isSuccess },
): InstallStart {
    val command: List<String>? = when {
        launcher == null || !file.isFile -> null
        os == Os.MAC && file.name.endsWith(".dmg") -> macAppBundle(launcher)?.let { bundle ->
            runCatching {
                val script = File(scriptDir, "update.sh").apply { parentFile?.mkdirs(); writeText(MAC_UPDATE_SCRIPT) }
                macUpdateCommand(script, pid, file, bundle)
            }.getOrNull()
        }
        os == Os.WINDOWS && file.name.endsWith(".msi") -> windowsUpdateCommand(file, File(launcher))
        else -> null
    }
    if (command != null && spawn(command)) return InstallStart.RESTARTING
    return if (open(file)) InstallStart.OPENED else InstallStart.FAILED
}
