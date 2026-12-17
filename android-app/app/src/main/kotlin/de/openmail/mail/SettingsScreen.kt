package de.openmail.mail

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
private fun SectionTitle(text: String) = Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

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
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            // Benachrichtigungen
            Row(
                Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = s.notificationsOn, role = Role.Switch, onValueChange = onToggleNotifications),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text("Benachrichtigungen bei neuen Nachrichten", Modifier.weight(1f))
                Switch(checked = s.notificationsOn, onCheckedChange = null)
            }
            if (s.permissionDenied) {
                Text(
                    "Benachrichtigungen sind für OpenMail nicht erlaubt. Erlauben unter Android-Einstellungen, Apps, OpenMail, Benachrichtigungen.",
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = { openNotificationSettings(context) }) { Text("Android-Einstellungen öffnen") }
            }
            SectionTitle("Prüfintervall")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.heightIn(min = 48.dp)) {
                AppSettings.ALLOWED_INTERVALS.forEach { minutes ->
                    FilterChip(
                        selected = s.intervalMinutes == minutes,
                        onClick = { vm.setInterval(minutes) },
                        label = { Text("$minutes Minuten") },
                        enabled = s.notificationsOn,
                    )
                }
            }
            OutlinedButton(onClick = vm::checkNow, enabled = s.notificationsOn, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text("Jetzt auf neue Nachrichten prüfen")
            }
            HorizontalDivider()

            // Speicher (Hauptkonto)
            val q = formatQuota(state.quota)
            if (state.quotaLoaded) {
                if (q.fraction != null) {
                    SectionTitle("Speicher")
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
            } else {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            HorizontalDivider()

            // Updates
            SectionTitle("Updates")
            UpdateCard(state.update, vm, showVersion = false)
            HorizontalDivider()

            // Info
            SectionTitle("Info")
            Text("Version ${BuildConfig.VERSION_NAME}")
            if (state.mailHost.isNotEmpty()) Text("Mailserver: ${state.mailHost}")
            if (state.issuerHost.isNotEmpty()) Text("Anmeldeserver: ${state.issuerHost}")
        }
    }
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
                item { Text("Keine ungelesenen Nachrichten", Modifier.padding(16.dp)) }
            }
            items(state.unreadMails, key = { it.accountId + "/" + it.mail.id }) { u ->
                val name = u.mail.from.display().ifEmpty { "Unbekannt" }
                Row(
                    Modifier.fillMaxWidth().clickable { vm.openUnreadMail(u) }.padding(horizontal = 16.dp, vertical = 10.dp),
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
