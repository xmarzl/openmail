package de.openmail.mail

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType

// --- Update ------------------------------------------------------------------------------------------------

@Composable
fun UpdateCard(state: UpdateState, vm: MailViewModel, modifier: Modifier = Modifier, showVersion: Boolean = true) {
    Column(modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showVersion) Text("Version ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodySmall)
        when (state) {
            UpdateState.Idle -> TextButton(onClick = vm::checkUpdate) { Text("Nach Updates suchen") }
            UpdateState.Checking -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.height(20.dp))
                Text("Suche nach Updates ...")
            }
            is UpdateState.UpToDate -> {
                Text("Diese Version ist aktuell.")
                TextButton(onClick = vm::checkUpdate) { Text("Erneut suchen") }
            }
            is UpdateState.Available -> {
                Text("Neue Version ${state.info.version} verfügbar (${formatSize(state.info.size)}).", fontWeight = FontWeight.Bold)
                if (state.info.notes.isNotBlank()) Text(state.info.notes, style = MaterialTheme.typography.bodySmall, maxLines = 6, overflow = TextOverflow.Ellipsis)
                Button(onClick = vm::installUpdate) { Text("Herunterladen und installieren") }
            }
            is UpdateState.Downloading -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.height(20.dp))
                Text("Lade ${state.info.version} herunter ...")
            }
            is UpdateState.Failed -> {
                Text(state.message, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = vm::checkUpdate) { Text("Erneut versuchen") }
            }
        }
    }
}

// --- Login -------------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LoginScreen(state: UiState, vm: MailViewModel, modifier: Modifier) {
    val login = state.login
    Column(modifier.fillMaxSize().padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text("OpenMail", style = MaterialTheme.typography.headlineLarge)
        Text("Anmeldung über Ihren Mail-Server. Es wird kein Postfach-Passwort auf dem Gerät gespeichert.")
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
                label = { Text("Anmeldeserver (leer = Mailserver)") },
                placeholder = { Text("auth.example.com") },
                singleLine = true,
                enabled = !login.busy,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = login.clientId,
                onValueChange = vm::setClientId,
                label = { Text("Client-ID (leer = automatisch)") },
                singleLine = true,
                enabled = !login.busy,
                modifier = Modifier.fillMaxWidth(),
            )
            Button(onClick = vm::startLogin, enabled = !login.busy && login.server.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                Text("Anmelden")
            }
            if (login.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            Text("Bestätigen Sie die Anmeldung im Browser mit diesem Code:")
            Text(code.userCode, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
            Button(onClick = vm::openVerification, modifier = Modifier.fillMaxWidth()) { Text("Anmeldeseite öffnen") }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                CircularProgressIndicator(Modifier.height(24.dp))
                Text("Warte auf Bestätigung ...")
            }
            OutlinedButton(onClick = vm::cancelLogin, modifier = Modifier.fillMaxWidth()) { Text("Abbrechen") }
        }
        HorizontalDivider()
        UpdateCard(state.update, vm)
    }
}

// --- Nachricht lesen ---------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingScreen(state: UiState, vm: MailViewModel, modifier: Modifier) {
    val d = state.detail
    Column(modifier.fillMaxSize()) {
        TopAppBar(
            windowInsets = WindowInsets(0),
            title = { Text("Nachricht", maxLines = 1) },
            navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
            actions = { if (d != null) IconButton(onClick = vm::deleteCurrent) { Icon(Icons.Default.Delete, "Löschen") } },
        )
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (d == null) return@Column
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(d.subject.ifEmpty { "(kein Betreff)" }, style = MaterialTheme.typography.titleLarge)
            Text("Von: " + d.from.joinToString(", ") { it.full() }, style = MaterialTheme.typography.bodySmall)
            if (d.to.isNotEmpty()) Text("An: " + d.to.joinToString(", ") { it.full() }, style = MaterialTheme.typography.bodySmall)
            if (d.cc.isNotEmpty()) Text("Cc: " + d.cc.joinToString(", ") { it.full() }, style = MaterialTheme.typography.bodySmall)
            Text(formatDate(d.receivedAt), style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.reply(false) }) { Text("Antworten") }
                if (d.to.size + d.cc.size > 1) OutlinedButton(onClick = { vm.reply(true) }) { Text("Allen antworten") }
                OutlinedButton(onClick = vm::toggleSeen) { Text(if (d.seen) "Ungelesen" else "Gelesen") }
            }
            HorizontalDivider()
            when {
                d.text != null -> SelectionContainer { Text(d.text) }
                d.html != null -> SafeHtml(d.html)
                else -> Text("(kein Text)")
            }
            if (d.attachments.isNotEmpty()) {
                HorizontalDivider()
                Text("Anhänge", style = MaterialTheme.typography.titleSmall)
                d.attachments.forEach { a ->
                    AssistChip(onClick = { vm.openAttachment(a) }, label = { Text("${a.name} (${formatSize(a.size)})") })
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

/**
 * HTML-Mail ohne JavaScript und ohne Netzzugriff. Remote-Bilder werden nicht geladen (Tracking-Pixel),
 * Links werden nicht im WebView geöffnet. Zusätzlich sperrt eine CSP alles außer Inline-Stilen.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SafeHtml(html: String) {
    val page = "<html><head><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
        "<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; style-src 'unsafe-inline'; img-src data:\">" +
        "</head><body>$html</body></html>"
    AndroidView(
        modifier = Modifier.fillMaxWidth().height(480.dp),
        factory = { ctx ->
            WebView(ctx).apply {
                settings.javaScriptEnabled = false
                settings.blockNetworkLoads = true
                settings.blockNetworkImage = true
                settings.allowFileAccess = false
                settings.allowContentAccess = false
                settings.domStorageEnabled = false
                settings.setGeolocationEnabled(false)
                settings.javaScriptCanOpenWindowsAutomatically = false
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                }
                loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
            }
        },
    )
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
            title = { Text("Neue Nachricht") },
            navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
            actions = { TextButton(onClick = { vm.send(to, cc, subject, body, draft) }, enabled = !state.busy) { Text("Senden") } },
        )
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(to, { to = it }, label = { Text("An") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            OutlinedTextField(cc, { cc = it }, label = { Text("Cc") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email))
            OutlinedTextField(subject, { subject = it }, label = { Text("Betreff") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(body, { body = it }, label = { Text("Nachricht") }, modifier = Modifier.fillMaxWidth().height(320.dp))
        }
    }
}
