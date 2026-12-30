package de.openmail.desktop

import java.io.File
import java.util.concurrent.TimeUnit

/** Freier Dateiname im Ordner: `bericht.pdf`, `bericht (1).pdf`, `bericht (2).pdf` ... Überschreibt nie. */
fun uniqueTarget(dir: File, name: String): File {
    val first = File(dir, name)
    if (!first.exists()) return first
    val dot = name.lastIndexOf('.')
    val stem = if (dot > 0) name.substring(0, dot) else name
    val ext = if (dot > 0) name.substring(dot) else ""
    for (i in 1..999) {
        val candidate = File(dir, "$stem ($i)$ext")
        if (!candidate.exists()) return candidate
    }
    return File(dir, "$stem (${System.currentTimeMillis()})$ext")
}

/**
 * Kennzeichnet eine Datei als „aus dem Internet geladen“, wie es Browser tun. Das System warnt dann vor dem Öffnen
 * von Programmen (Windows: Zone.Identifier, macOS: Quarantäne). Scheitert still, wenn das System es nicht kennt.
 */
fun markAsDownloaded(file: File, os: Os) {
    runCatching {
        when (os) {
            Os.WINDOWS -> File(file.path + ":Zone.Identifier").writeText("[ZoneTransfer]\r\nZoneId=3\r\n")
            Os.MAC -> {
                val stamp = java.lang.Long.toHexString(System.currentTimeMillis() / 1000)
                ProcessBuilder("/usr/bin/xattr", "-w", "com.apple.quarantine", "0083;$stamp;OpenMail;", file.path)
                    .redirectErrorStream(true).start().waitFor(5, TimeUnit.SECONDS)
            }
            Os.LINUX -> Unit
        }
    }
}
