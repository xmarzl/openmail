package de.openmail.mail

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** Abschnitt der Einstellungen: Titel und Inhalt auf einer leicht abgesetzten Fläche. */
@Composable
private fun SettingsCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, tonalElevation = 1.dp, border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun SwitchRow(title: String, hint: String?, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f))
            if (hint != null) Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null, enabled = enabled)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(state: UiState, vm: MailViewModel, onToggleNotifications: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val s = state.settings
    val context = LocalContext.current
    Column(modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0),
            title = { Text("Einstellungen") },
            navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
        )
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            SettingsCard("Benachrichtigungen") {
                SwitchRow(
                    "Benachrichtigungen bei neuen Nachrichten",
                    "Die App prüft im Hintergrund. Kein Google-Push.",
                    checked = s.notificationsOn, onChange = onToggleNotifications,
                )
                if (s.permissionDenied) {
                    Text(
                        "Benachrichtigungen sind für OpenMail nicht erlaubt. Erlauben unter Android-Einstellungen, Apps, OpenMail, Benachrichtigungen.",
                        color = MaterialTheme.colorScheme.error,
                    )
                    TextButton(onClick = { openNotificationSettings(context) }) { Text("Android-Einstellungen öffnen") }
                }
                Notifications.backgroundHint(s.notificationsOn, s.batteryUnrestricted)?.let { hint ->
                    if (s.batteryUnrestricted) {
                        Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        Text(hint, color = MaterialTheme.colorScheme.error)
                        OutlinedButton(onClick = { askBatteryExemption(context) }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                            Text("Akku-Sparen für OpenMail ausschalten")
                        }
                    }
                }
                Text("Prüfintervall", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                    AppSettings.ALLOWED_INTERVALS.forEach { minutes ->
                        FilterChip(
                            selected = s.intervalMinutes == minutes,
                            onClick = { vm.setInterval(minutes) },
                            label = { Text("$minutes Min.") },
                            enabled = s.notificationsOn,
                        )
                    }
                }
                OutlinedButton(onClick = vm::checkNow, enabled = s.notificationsOn, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("Jetzt auf neue Nachrichten prüfen")
                }
            }

            SettingsCard("Signatur") {
                var text by remember(state.signatureKey) { mutableStateOf(state.signature) }
                OutlinedTextField(
                    value = text, onValueChange = { text = it.take(SIGNATURE_MAX_CHARS) }, label = { Text("Signatur") },
                    minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth(),
                )
                Text("Steht unter jeder neuen Nachricht und Antwort. Gespeichert am Mailserver: Alle OpenMail-Apps dieses Postfachs benutzen dieselbe. Andere Programme wie Roundcube haben ihre eigene.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                OutlinedButton(onClick = { vm.saveSignature(text) }, enabled = !state.busy && text.trim() != state.signature, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text("Signatur speichern")
                }
            }

            SettingsCard("Darstellung") {
                Text("Farbschema", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                    AppSettings.THEMES.forEach { (value, label) ->
                        FilterChip(selected = s.theme == value, onClick = { vm.setTheme(value) }, label = { Text(label) })
                    }
                }
            }

            SettingsCard("Speicher") {
                // Speicher des Hauptkontos.
                val q = formatQuota(state.quota)
                if (!state.quotaLoaded) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                } else if (q.fraction != null) {
                    Text(q.text)
                    LinearProgressIndicator(
                        progress = { q.fraction },
                        color = if (q.critical) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Text("${q.percent} %", style = MaterialTheme.typography.bodySmall, color = if (q.critical) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    Text(if (state.quota == null) q.text else "Speicherplatz: ${q.text}")
                }
            }

            SettingsCard("Updates") {
                SwitchRow(
                    "Automatisch nach Updates suchen",
                    "Einmal täglich im Hintergrund und beim Start der App. Aus: nur auf Nachfrage.",
                    checked = s.autoUpdateCheck, onChange = vm::setAutoUpdateCheck,
                )
                SwitchRow(
                    "Updates automatisch laden und installieren",
                    if (s.autoUpdateInstall && s.autoUpdateCheck) autoInstallHint(s.installSupport) else "Aus: Die App meldet ein Update nur. Installiert wird erst auf Nachfrage.",
                    checked = s.autoUpdateInstall && s.autoUpdateCheck, enabled = s.autoUpdateCheck, onChange = vm::setAutoUpdateInstall,
                )
                if (s.autoUpdateInstall && s.autoUpdateCheck && s.installSupport == AutoInstallSupport.NEEDS_PERMISSION) {
                    TextButton(onClick = { openInstallPermission(context) }) { Text("Erlaubnis in Android öffnen") }
                }
                HorizontalDivider()
                UpdateCard(state.update, vm, showVersion = false)
            }

            SettingsCard("Info") {
                Text("Version ${BuildConfig.VERSION_NAME}")
                if (state.mailHost.isNotEmpty()) Text("Mailserver: ${state.mailHost}")
                if (state.issuerHost.isNotEmpty()) Text("Anmeldeserver: ${state.issuerHost}")
            }
        }
    }
}

private fun openInstallPermission(context: Context) {
    val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

/**
 * Fragt Android, die App vom Akku-Sparen auszunehmen (Systemdialog). Kennt das Gerät den Dialog nicht, öffnet sich die
 * Liste in den Android-Einstellungen. Das Ergebnis liest `refreshSettings` beim Zurückkommen.
 */
@android.annotation.SuppressLint("BatteryLife")
private fun askBatteryExemption(context: Context) {
    val ask = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    if (runCatching { context.startActivity(ask) }.isSuccess) return
    runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
}

private fun openNotificationSettings(context: Context) {
    val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { context.startActivity(intent) }
}

// --- Neue Nachrichten (Glocke) ----------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UnreadScreen(state: UiState, vm: MailViewModel, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0),
            title = { Text("Neue Nachrichten") },
            navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
        )
        if (state.unreadLoading) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.fillMaxSize()) {
            if (state.unreadMails.isEmpty() && !state.unreadLoading) {
                item { EmptyHint("Keine ungelesenen Nachrichten") }
            }
            items(state.unreadMails, key = { it.accountId + "/" + it.mail.id }) { u ->
                val name = u.mail.from.display().ifEmpty { "Unbekannt" }
                Row(
                    Modifier.fillMaxWidth().clickable { vm.openUnreadMail(u) }.padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    SenderAvatar(name)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(name, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            Text(formatListDate(u.mail.receivedAt), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text(u.mail.subject.ifEmpty { "(kein Betreff)" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(u.accountName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                HorizontalDivider()
            }
        }
    }
}
