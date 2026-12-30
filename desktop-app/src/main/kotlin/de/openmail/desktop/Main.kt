package de.openmail.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Notification
import androidx.compose.ui.window.Tray
import androidx.compose.ui.window.TrayState
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberTrayState
import androidx.compose.ui.window.rememberWindowState
import de.openmail.mail.OAuthClient
import de.openmail.mail.ServerPolicy
import de.openmail.mail.UpdateChecker
import de.openmail.mail.isAllowedLink
import de.openmail.mail.newHttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jetbrains.skia.Image
import java.awt.Desktop
import java.awt.Dimension
import java.awt.Taskbar
import java.io.File
import java.io.RandomAccessFile
import java.net.URI
import java.nio.channels.FileLock
import javax.swing.JOptionPane

/**
 * Sperrdatei: die App läuft je Benutzer nur einmal. Zwei Instanzen würden dasselbe Refresh-Token gleichzeitig senden,
 * der Server löscht dann die ganze Anmeldung (Token-Rotation). Die Sperre gibt das System beim Beenden frei.
 */
private fun acquireSingleInstance(dir: File): FileLock? = runCatching {
    dir.mkdirs()
    RandomAccessFile(File(dir, "instance.lock"), "rw").channel.tryLock()
}.getOrNull()

private class DesktopPlatform(private val tray: TrayState, private val dirs: AppDirs, private val exit: () -> Unit) : PlatformActions {
    private val desktop: Desktop? = if (Desktop.isDesktopSupported()) Desktop.getDesktop() else null

    override fun openUrl(url: String): Boolean {
        // Nur Web-Adressen. Anmeldeseiten sind vorher durch ServerPolicy geprüft (HTTPS), Links aus Mails hat der Nutzer bestätigt.
        if (!isAllowedLink(url) || url.startsWith("mailto:", ignoreCase = true)) return false
        return runCatching { desktop!!.browse(URI(url)) }.isSuccess
    }

    override fun installUpdate(file: File): Boolean {
        val start = startInstall(
            file, dirs.os, System.getProperty("jpackage.app-path"), ProcessHandle.current().pid(), File(dirs.cacheDir, "updates"),
            open = { f -> runCatching { desktop!!.open(f) }.isSuccess },
        )
        // Der Helfer wartet auf das Ende der App (macOS) bzw. der Installer ersetzt die Dateien (Windows).
        if (start == InstallStart.RESTARTING) exit()
        return start != InstallStart.FAILED
    }

    override fun openFolder(dir: File): Boolean = dir.isDirectory && runCatching { desktop!!.open(dir) }.isSuccess

    override fun notify(text: String) {
        if (isTraySupported) tray.sendNotification(Notification("OpenMail", text))
    }

    override fun setBadge(count: Int) {
        runCatching {
            val bar = Taskbar.getTaskbar()
            if (bar.isSupported(Taskbar.Feature.ICON_BADGE_NUMBER)) bar.setIconBadge(if (count > 0) count.toString() else null)
            else if (bar.isSupported(Taskbar.Feature.ICON_BADGE_TEXT)) bar.setIconBadge(if (count > 0) count.toString() else null)
        }
    }
}

fun main() {
    val dirs = AppDirs()
    val lock = acquireSingleInstance(dirs.dataDir)
    if (lock == null) {
        JOptionPane.showMessageDialog(null, "OpenMail läuft bereits.", "OpenMail", JOptionPane.INFORMATION_MESSAGE)
        return
    }

    val policy = ServerPolicy(allowCleartext = BuildInfo.ALLOW_CLEARTEXT)
    val http = newHttpClient()
    val keyring = SystemKeyring.open()
    val controller = MailController(
        store = keyring?.let { KeyringSecretStore(it) } ?: MemorySecretStore(),
        settings = DesktopSettings(File(dirs.dataDir, "einstellungen.properties")),
        policy = policy,
        http = http,
        oauth = OAuthClient(http, policy),
        updater = UpdateChecker(http, policy, BuildInfo.UPDATE_API_BASE.toHttpUrl(), BuildInfo.UPDATE_REPO, updateSuffix(dirs.os)),
        dirs = dirs,
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main),
        persistent = keyring != null,
    )
    val iconBytes = object {}.javaClass.getResourceAsStream("/icon.png")?.use { it.readBytes() }

    application {
        val icon = remember { iconBytes?.let { BitmapPainter(Image.makeFromEncoded(it).toComposeImageBitmap()) } }
        val trayState = rememberTrayState()
        val platform = remember { DesktopPlatform(trayState, dirs, ::exitApplication) }
        val state by controller.state.collectAsState()
        val windowState = rememberWindowState(size = DpSize(1240.dp, 800.dp))

        // Symbol in der Menüleiste oder Taskleiste: nötig für Systemmeldungen. Nur bei eingeschalteten Benachrichtigungen.
        if (isTraySupported && icon != null && state.loggedIn && state.settings.notificationsOn) {
            Tray(icon = icon, state = trayState, tooltip = "OpenMail")
        }

        Window(
            onCloseRequest = ::exitApplication,
            state = windowState,
            title = "OpenMail",
            icon = icon,
            onPreviewKeyEvent = { e ->
                // Befehl+N / Strg+N: neue Nachricht. Befehl+R / Strg+R: aktualisieren.
                val command = if (dirs.os == Os.MAC) e.isMetaPressed else e.isCtrlPressed
                if (e.type != KeyEventType.KeyDown || !command || !controller.state.value.loggedIn) {
                    false
                } else when (e.key) {
                    Key.N -> { if (controller.state.value.pane !is Pane.Composing) controller.compose(); true }
                    Key.R -> { controller.refresh(); true }
                    else -> false
                }
            },
        ) {
            LaunchedEffect(Unit) {
                window.minimumSize = Dimension(980, 600)
                controller.start()
            }
            OpenMailTheme { AppRoot(controller, platform) }
        }
    }
}
