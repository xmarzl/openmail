package de.openmail.mail

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// --- Update ------------------------------------------------------------------------------------------------

@Composable
private fun Working(text: String) {
    Row(Modifier.heightIn(min = 48.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(text)
    }
}

/** Manuelle Update-Suche mit Ergebnis. Die automatische Suche füllt dieselbe Karte, wenn sie etwas findet. */
@Composable
fun UpdateCard(state: UpdateState, vm: MailViewModel, modifier: Modifier = Modifier, showVersion: Boolean = true) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (showVersion) Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        when (state) {
            UpdateState.Idle -> OutlinedButton(onClick = vm::checkUpdate, modifier = Modifier.heightIn(min = 48.dp)) { Text("Jetzt nach Updates suchen") }
            UpdateState.Checking -> Working("Suche nach Updates ...")
            is UpdateState.UpToDate -> {
                Text("Diese Version ist aktuell.")
                OutlinedButton(onClick = vm::checkUpdate, modifier = Modifier.heightIn(min = 48.dp)) { Text("Erneut suchen") }
            }
            is UpdateState.Available -> {
                Text("Neue Version ${state.info.version} verfügbar (${formatSize(state.info.size)}).", fontWeight = FontWeight.Bold)
                if (state.info.notes.isNotBlank()) {
                    Text(state.info.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 6, overflow = TextOverflow.Ellipsis)
                }
                Button(onClick = vm::installUpdate, modifier = Modifier.heightIn(min = 48.dp)) { Text("Herunterladen und installieren") }
            }
            is UpdateState.Downloading -> Working("Lade ${state.info.version} herunter ...")
            is UpdateState.Failed -> {
                Text(state.message, color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = vm::checkUpdate, modifier = Modifier.heightIn(min = 48.dp)) { Text("Erneut versuchen") }
            }
        }
    }
}

// --- Login -------------------------------------------------------------------------------------------------

@Composable
fun LoginScreen(state: UiState, vm: MailViewModel, modifier: Modifier) {
    val login = state.login
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text("OpenMail", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
        Text("Anmeldung über Ihren Mail-Server. Es wird kein Postfach-Passwort auf dem Gerät gespeichert.", color = muted)
        Spacer(Modifier.size(4.dp))
        val code = login.code
        if (code == null) {
            OutlinedTextField(
                value = login.server,
                onValueChange = vm::setServer,
                label = { Text("Mailserver") },
                placeholder = { Text("mail.example.com") },
                singleLine = true,
                enabled = !login.busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = login.issuer,
                onValueChange = vm::setIssuer,
                label = { Text("Anmeldeserver") },
                placeholder = { Text("auth.example.com") },
                supportingText = { Text("Leer lassen, wenn der Mailserver selbst anmeldet.") },
                singleLine = true,
                enabled = !login.busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = login.clientId,
                onValueChange = vm::setClientId,
                label = { Text("Client-ID") },
                supportingText = { Text("Leer lassen für automatische Registrierung.") },
                singleLine = true,
                enabled = !login.busy,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = vm::startLogin, enabled = !login.busy && login.server.isNotBlank(), modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                Text("Anmelden")
            }
            if (login.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            Text("Bestätigen Sie die Anmeldung im Browser mit diesem Code:")
            Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.large, modifier = Modifier.fillMaxWidth()) {
                Text(
                    code.userCode,
                    Modifier.padding(vertical = 20.dp, horizontal = 12.dp),
                    style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold, fontFamily = FontFamily.Monospace,
                    letterSpacing = 2.sp, textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
            }
            Button(onClick = vm::openVerification, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) { Text("Anmeldeseite öffnen") }
            Working("Warte auf Bestätigung ...")
            OutlinedButton(onClick = vm::cancelLogin, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Abbrechen") }
        }
        HorizontalDivider(Modifier.padding(top = 8.dp))
        UpdateCard(state.update, vm)
    }
}

// --- Schreiben ---------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposeScreen(draft: OutgoingMail?, state: UiState, vm: MailViewModel, modifier: Modifier) {
    var to by rememberSaveable { mutableStateOf(draft?.to?.joinToString(", ") { it.full() }.orEmpty()) }
    var cc by rememberSaveable { mutableStateOf(draft?.cc?.joinToString(", ") { it.full() }.orEmpty()) }
    var subject by rememberSaveable { mutableStateOf(draft?.subject.orEmpty()) }
    var body by rememberSaveable { mutableStateOf(draft?.body.orEmpty()) }
    Column(modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0),
            title = { Text(if (draft?.inReplyTo != null) "Antwort" else "Neue Nachricht") },
            navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
            actions = {
                Button(onClick = { vm.send(to, cc, subject, body, draft) }, enabled = !state.busy, modifier = Modifier.padding(end = 12.dp)) {
                    Icon(SendIcon, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Senden")
                }
            },
        )
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(to, { to = it }, label = { Text("An") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            OutlinedTextField(cc, { cc = it }, label = { Text("Cc") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            OutlinedTextField(subject, { subject = it }, label = { Text("Betreff") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
            OutlinedTextField(
                body, { body = it }, label = { Text("Nachricht") },
                modifier = Modifier.fillMaxWidth().heightIn(min = 280.dp),
                textStyle = MaterialTheme.typography.bodyLarge.copy(lineHeight = 24.sp),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
        }
    }
}
