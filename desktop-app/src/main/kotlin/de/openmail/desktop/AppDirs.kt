package de.openmail.desktop

import java.io.File

enum class Os { MAC, WINDOWS, LINUX }

/** Ordner der App je System. Hier liegen nie Tokens: die stehen im Schlüsselbund. */
class AppDirs(
    val os: Os = currentOs(),
    private val home: File = File(System.getProperty("user.home")),
    private val env: (String) -> String? = System::getenv,
) {
    /** Einstellungen (keine Geheimnisse). */
    val dataDir: File
        get() = when (os) {
            Os.MAC -> File(home, "Library/Application Support/OpenMail")
            Os.WINDOWS -> File(env("APPDATA")?.takeIf { it.isNotBlank() } ?: File(home, "AppData/Roaming").path, "OpenMail")
            Os.LINUX -> File(env("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() } ?: File(home, ".config").path, "openmail-desktop")
        }

    /** Zwischenablage für geladene Update-Pakete. Wird beim Abmelden geleert. */
    val cacheDir: File
        get() = when (os) {
            Os.MAC -> File(home, "Library/Caches/OpenMail")
            Os.WINDOWS -> File(env("LOCALAPPDATA")?.takeIf { it.isNotBlank() } ?: File(home, "AppData/Local").path, "OpenMail/Cache")
            Os.LINUX -> File(env("XDG_CACHE_HOME")?.takeIf { it.isNotBlank() } ?: File(home, ".cache").path, "openmail-desktop")
        }

    /** Ziel für gespeicherte Anhänge. */
    val downloadsDir: File get() = File(home, "Downloads")

    companion object {
        fun currentOs(name: String = System.getProperty("os.name").orEmpty()): Os {
            val n = name.lowercase()
            return when {
                n.contains("mac") || n.contains("darwin") -> Os.MAC
                n.contains("win") -> Os.WINDOWS
                else -> Os.LINUX
            }
        }
    }
}

/** Name, unter dem sich dieses Gerät am Server registriert (sichtbar in der Geräteliste des Servers). */
fun clientName(os: Os): String = when (os) {
    Os.MAC -> "OpenMail macOS"
    Os.WINDOWS -> "OpenMail Windows"
    Os.LINUX -> "OpenMail Linux"
}

/** Dateiendung des Installationspakets in einem GitHub-Release. */
fun updateSuffix(os: Os): String = when (os) {
    Os.MAC -> ".dmg"
    Os.WINDOWS -> ".msi"
    Os.LINUX -> ".deb"
}
