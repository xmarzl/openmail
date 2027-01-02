package de.openmail.desktop

import de.openmail.mail.SIGNATURE_MAX_CHARS
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import de.openmail.mail.THEME_CHOICES
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.material3.Surface
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import de.openmail.mail.BodySegment
import de.openmail.mail.BodyView
import de.openmail.mail.chooseBodyView
import de.openmail.mail.hasBothBodies
import de.openmail.mail.TextBlock
import de.openmail.mail.formatDate
import de.openmail.mail.isHeadingBlock
import de.openmail.mail.linkHost
import de.openmail.mail.mailtoAddresses
import de.openmail.mail.parseMailText
import de.openmail.mail.segmentBody
import de.openmail.mail.formatQuota
import de.openmail.mail.formatSize

// --- Update ------------------------------------------------------------------------------------------------

@Composable
fun UpdateCard(state: UpdateState, c: MailController, modifier: Modifier = Modifier, showVersion: Boolean = true) {
    Column(modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showVersion) Text("Version ${BuildInfo.VERSION_NAME}", style = MaterialTheme.typography.bodySmall)
        when (state) {
            UpdateState.Idle -> TextButton(onClick = c::checkUpdate) { Text("Nach Updates suchen") }
            UpdateState.Checking -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text("Suche nach Updates ...")
            }
            is UpdateState.UpToDate -> {
                Text("Diese Version ist aktuell.")
                TextButton(onClick = c::checkUpdate) { Text("Erneut suchen") }
            }
            is UpdateState.Available -> {
                Text("Neue Version ${state.info.version} verfügbar (${formatSize(state.info.size)}).", fontWeight = FontWeight.Bold)
                if (state.info.notes.isNotBlank()) Text(state.info.notes, style = MaterialTheme.typography.bodySmall, maxLines = 6, overflow = TextOverflow.Ellipsis)
                Button(onClick = c::installUpdate) { Text("Herunterladen und installieren") }
            }
            is UpdateState.Ready -> {
                Text("Version ${state.info.version} ist geladen und geprüft.", fontWeight = FontWeight.Bold)
                Button(onClick = c::installUpdate) { Text("Jetzt installieren und neu starten") }
            }
            is UpdateState.Downloading -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text("Lade ${state.info.version} herunter ...")
            }
            is UpdateState.Failed -> {
                Text(state.message, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = c::checkUpdate) { Text("Erneut versuchen") }
            }
        }
    }
}

// --- Login -------------------------------------------------------------------------------------------------

@Composable
fun LoginPane(state: UiState, c: MailController, modifier: Modifier = Modifier) {
    val login = state.login
    // Die beiden Zusatzfelder braucht nur, wer einen eigenen Anmeldeserver hat. Sind sie belegt, stehen sie offen.
    var advanced by remember { mutableStateOf(login.issuer.isNotBlank() || login.clientId.isNotBlank()) }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 460.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 48.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text("OpenMail", style = MaterialTheme.typography.headlineLarge)
            Text("Anmeldung über Ihren Mail-Server. Es wird kein Postfach-Passwort auf dem Gerät gespeichert.")
            if (!state.persistent) {
                Text(
                    "Kein Schlüsselbund des Systems gefunden. Die Anmeldung gilt nur, bis die App beendet wird.",
                    color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall,
                )
            }
            val code = login.code
            if (code == null) {
                val go = KeyboardActions(onDone = { c.startLogin() })
                val done = KeyboardOptions(imeAction = ImeAction.Done)
                OutlinedTextField(
                    value = login.server,
                    onValueChange = c::setServer,
                    label = { Text("Mailserver") },
                    placeholder = { Text("mail.example.com") },
                    singleLine = true,
                    enabled = !login.busy,
                    keyboardOptions = done, keyboardActions = go,
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(onClick = { advanced = !advanced }) {
                    Text("Erweitert")
                    Icon(Icons.Default.ArrowDropDown, null, Modifier.rotate(if (advanced) 180f else 0f))
                }
                if (advanced) {
                    OutlinedTextField(
                        value = login.issuer,
                        onValueChange = c::setIssuer,
                        label = { Text("Anmeldeserver (leer = Mailserver)") },
                        placeholder = { Text("auth.example.com") },
                        singleLine = true,
                        enabled = !login.busy,
                        keyboardOptions = done, keyboardActions = go,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = login.clientId,
                        onValueChange = c::setClientId,
                        label = { Text("Client-ID (leer = automatisch)") },
                        singleLine = true,
                        enabled = !login.busy,
                        keyboardOptions = done, keyboardActions = go,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Button(onClick = c::startLogin, enabled = !login.busy && login.server.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
                    Text("Anmelden")
                }
                if (login.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            } else {
                Text("Bestätigen Sie die Anmeldung im Browser mit diesem Code:")
                SelectionContainer { Text(code.userCode, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold) }
                Button(onClick = c::openVerification, modifier = Modifier.fillMaxWidth()) { Text("Anmeldeseite öffnen") }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                    Text("Warte auf Bestätigung ...")
                }
                OutlinedButton(onClick = c::cancelLogin, modifier = Modifier.fillMaxWidth()) { Text("Abbrechen") }
            }
            HorizontalDivider()
            UpdateCard(state.update, c)
        }
    }
}

// --- Rechte Spalte -----------------------------------------------------------------------------------------

@Composable
fun EmptyPane() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text("Keine Nachricht ausgewählt", color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ReadingPane(state: UiState, c: MailController) {
    val d = state.detail
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Nachricht", maxLines = 1) },
            navigationIcon = { IconButton(onClick = c::closePane) { Icon(Icons.Default.Close, "Schließen") } },
            actions = { if (d != null) IconButton(onClick = { c.deleteCurrent() }) { Icon(Icons.Default.Delete, "Löschen") } },
        )
        Progress(state.busy)
        if (d == null) return@Column
        val scroll = rememberScrollState()
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(d.subject.ifEmpty { "(kein Betreff)" }, style = MaterialTheme.typography.titleLarge)
                        Text("Von: " + d.from.joinToString(", ") { it.full() }, style = MaterialTheme.typography.bodySmall)
                        if (d.to.isNotEmpty()) Text("An: " + d.to.joinToString(", ") { it.full() }, style = MaterialTheme.typography.bodySmall)
                        if (d.cc.isNotEmpty()) Text("Cc: " + d.cc.joinToString(", ") { it.full() }, style = MaterialTheme.typography.bodySmall)
                        Text(formatDate(d.receivedAt), style = MaterialTheme.typography.bodySmall)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { c.reply(false) }) { Text("Antworten") }
                    if (d.to.size + d.cc.size > 1) OutlinedButton(onClick = { c.reply(true) }) { Text("Allen antworten") }
                    OutlinedButton(onClick = { c.toggleSeen() }) { Text(if (d.seen) "Ungelesen" else "Gelesen") }
                }
                HorizontalDivider()
                // Vorgabe ist die formatierte Ansicht (HTML). Kein Browser in der App: die App zeichnet die Mail selbst,
                // nichts wird nachgeladen, nichts ausgeführt.
                val view = chooseBodyView(d.text, d.html, state.showText)
                when (view) {
                    BodyView.HTML -> HtmlBody(d.id, d.html.orEmpty(), c::askLink, state.images, state.remoteImages, c::loadRemoteImages)
                    BodyView.TEXT -> MailBody(d.id, d.text.orEmpty(), c::askLink)
                    BodyView.EMPTY -> Text("(kein Text)")
                }
                if (hasBothBodies(d.text, d.html)) {
                    TextButton(onClick = c::toggleBodyView) { Text(if (view == BodyView.HTML) "Text-Ansicht" else "Original-Ansicht (HTML)") }
                }
                if (d.attachments.isNotEmpty()) {
                    HorizontalDivider()
                    Text("Anhänge", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        d.attachments.forEach { a ->
                            AssistChip(onClick = { c.saveAttachment(a) }, label = { Text("${a.name} (${formatSize(a.size)})") })
                        }
                    }
                    Text("Ein Klick speichert den Anhang im Ordner Downloads.", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(24.dp))
            }
            VerticalScrollbar(rememberScrollbarAdapter(scroll), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
            state.pendingLink?.let { LinkCard(it, c, Modifier.align(Alignment.BottomCenter)) }
        }
    }
}

/**
 * Textkörper: Absätze neu umbrochen, Zitate eingerückt mit Linie, lange zitierte Vorgängermail eingeklappt.
 * Gleiche Aufbereitung wie in der Android-App (MailText.kt).
 */
@Composable
private fun MailBody(mailId: String, source: String, onLink: (String) -> Unit) {
    val segments = remember(mailId, source) { segmentBody(parseMailText(source)) }
    SelectionContainer {
        Column(Modifier.widthIn(max = 760.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            segments.forEachIndexed { index, segment ->
                when (segment) {
                    is BodySegment.Own -> segment.blocks.forEach { BodyBlock(it, quoted = false, onLink) }
                    is BodySegment.Quote -> {
                        var open by remember(mailId, index) { mutableStateOf(!segment.collapsed) }
                        if (segment.collapsed) {
                            TextButton(onClick = { open = !open }) { Text(if (open) "Zitierten Text ausblenden" else "Zitierten Text anzeigen") }
                        }
                        if (open) {
                            val line = MaterialTheme.colorScheme.outlineVariant
                            Column(
                                Modifier.drawBehind { drawRect(line, size = Size(3.dp.toPx(), size.height)) }.padding(start = 16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) { segment.blocks.forEach { BodyBlock(it, quoted = true, onLink) } }
                        }
                    }
                }
            }
        }
    }
}

/** Formatierte Ansicht einer HTML-Mail (siehe HtmlBlocks.kt). Bilder, Farben und Schriften des Absenders entfallen. */
@Composable
private fun HtmlBody(mailId: String, html: String, onLink: (String) -> Unit, images: Map<String, ImageData>, remoteAllowed: Boolean, onLoadRemote: () -> Unit) {
    val blocks = remember(mailId, html) { htmlToBlocks(html) }
    if (blocks.isEmpty()) return Text("(kein Text)")
    if (!remoteAllowed && remember(blocks) { remoteImageUrls(blocks).isNotEmpty() }) {
        Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.widthIn(max = 760.dp)) {
            Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "Bilder aus dem Internet sind blockiert. Beim Laden erfährt der Absender, dass und wann die Mail geöffnet wurde.",
                    Modifier.weight(1f), color = MaterialTheme.colorScheme.onSecondaryContainer, style = MaterialTheme.typography.bodyMedium,
                )
                TextButton(onClick = onLoadRemote) { Text("Bilder laden") }
            }
        }
    }
    val line = MaterialTheme.colorScheme.outlineVariant
    val linkColor = MaterialTheme.colorScheme.primary
    SelectionContainer {
        Column(Modifier.widthIn(max = 760.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            blocks.forEach { b ->
                val quoteMod = if (b.quote > 0) {
                    Modifier.padding(start = (16 * (b.quote - 1)).dp).drawBehind { drawRect(line, size = Size(3.dp.toPx(), size.height)) }.padding(start = 16.dp)
                } else Modifier
                val color = if (b.quote > 0) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
                when (b.kind) {
                    BlockKind.RULE -> HorizontalDivider(quoteMod)
                    BlockKind.IMAGE -> {
                        val data = images[b.image]
                        val bitmap = remember(data) { data?.let { decodeImage(it.bytes) } }
                        val click = b.link?.let { target -> Modifier.clickable { onLink(target) } } ?: Modifier
                        if (bitmap != null) {
                            Image(
                                bitmap = bitmap, contentDescription = b.text.ifEmpty { "Bild" }, contentScale = ContentScale.Fit,
                                modifier = quoteMod.then(click).widthIn(max = bitmap.width.dp).aspectRatio(bitmap.width.toFloat() / bitmap.height.coerceAtLeast(1)),
                            )
                        } else {
                            Text(if (b.text.isEmpty()) "[Bild]" else "[Bild: ${b.text}]", quoteMod.then(click), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    BlockKind.LIST_ITEM -> Row(quoteMod.padding(start = (20 * (b.indent - 1)).dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(b.bullet ?: "•", color = color, style = MaterialTheme.typography.bodyLarge)
                        Text(richText(b, linkColor, onLink), color = color, style = MaterialTheme.typography.bodyLarge)
                    }
                    BlockKind.HEADING -> Text(
                        richText(b, linkColor, onLink), quoteMod, color = color,
                        style = when (b.level) { 1 -> MaterialTheme.typography.headlineSmall; 2 -> MaterialTheme.typography.titleLarge; else -> MaterialTheme.typography.titleMedium },
                    )
                    BlockKind.PREFORMATTED -> Text(richText(b, linkColor, onLink), quoteMod, color = color, style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
                    BlockKind.PARAGRAPH -> Text(richText(b, linkColor, onLink), quoteMod, color = color, style = MaterialTheme.typography.bodyLarge)
                }
            }
        }
    }
}

/** Macht aus den geladenen Bytes ein Bild. Kaputte oder übergroße Bilder ergeben null und zeigen dann nur den Ersatztext. */
private fun decodeImage(bytes: ByteArray): ImageBitmap? = runCatching {
    val image = org.jetbrains.skia.Image.makeFromEncoded(bytes)
    if (image.width <= 0 || image.height <= 0 || image.width.toLong() * image.height > 40_000_000L) null else image.toComposeImageBitmap()
}.getOrNull()

@Composable
private fun richText(block: RichBlock, linkColor: androidx.compose.ui.graphics.Color, onLink: (String) -> Unit): AnnotatedString =
    remember(block, linkColor) {
        buildAnnotatedString {
            append(block.text)
            block.spans.forEach { s ->
                if (s.start < 0 || s.end > block.text.length || s.start >= s.end) return@forEach
                val decorations = listOfNotNull(
                    TextDecoration.Underline.takeIf { Mark.UNDERLINE in s.marks || s.link != null },
                    TextDecoration.LineThrough.takeIf { Mark.STRIKE in s.marks },
                )
                val style = SpanStyle(
                    fontWeight = if (Mark.BOLD in s.marks) FontWeight.Bold else null,
                    fontStyle = if (Mark.ITALIC in s.marks) FontStyle.Italic else null,
                    fontFamily = if (Mark.CODE in s.marks) FontFamily.Monospace else null,
                    textDecoration = if (decorations.isEmpty()) null else TextDecoration.combine(decorations),
                    color = if (s.link != null) linkColor else androidx.compose.ui.graphics.Color.Unspecified,
                )
                addStyle(style, s.start, s.end)
                s.link?.let { url -> addLink(LinkAnnotation.Clickable(url) { onLink(url) }, s.start, s.end) }
            }
        }
    }

@Composable
private fun BodyBlock(block: TextBlock, quoted: Boolean, onLink: (String) -> Unit) {
    val linkColor = MaterialTheme.colorScheme.primary
    val text = remember(block, linkColor) {
        buildAnnotatedString {
            append(block.text)
            block.links.forEach { l ->
                if (l.start >= 0 && l.end <= block.text.length && l.start < l.end) {
                    addLink(
                        LinkAnnotation.Clickable(l.url, TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))) { onLink(l.url) },
                        l.start, l.end,
                    )
                }
            }
        }
    }
    Text(
        text,
        style = if (isHeadingBlock(block)) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyLarge,
        color = if (quoted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    )
}

/**
 * Bestätigung vor dem Öffnen eines Links: zeigt, wohin er wirklich führt. Der Linktext einer Mail kann ein
 * anderes Ziel vortäuschen. Erst „Öffnen“ ruft den Browser.
 */
@Composable
private fun LinkCard(url: String, c: MailController, modifier: Modifier = Modifier) {
    val clipboard = LocalClipboardManager.current
    val mail = url.startsWith("mailto:", ignoreCase = true)
    Surface(modifier.padding(16.dp).widthIn(max = 640.dp).fillMaxWidth(), shape = MaterialTheme.shapes.large, tonalElevation = 6.dp, shadowElevation = 8.dp) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (mail) "Nachricht schreiben an" else "Link öffnen?", style = MaterialTheme.typography.titleMedium)
            if (mail) {
                Text(mailtoAddresses(url).joinToString(", ").ifEmpty { url })
            } else {
                Text(linkHost(url).orEmpty(), fontWeight = FontWeight.Bold)
                SelectionContainer { Text(url, style = MaterialTheme.typography.bodySmall, maxLines = 4, overflow = TextOverflow.Ellipsis) }
                if (url.startsWith("http://", ignoreCase = true)) {
                    Text("Diese Adresse ist nicht verschlüsselt (http).", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = c::dismissLink) { Text("Abbrechen") }
                TextButton(onClick = { clipboard.setText(AnnotatedString(if (mail) mailtoAddresses(url).joinToString(", ") else url)); c.dismissLink() }) { Text("Kopieren") }
                Button(onClick = c::openLink) { Text(if (mail) "Schreiben" else "Öffnen") }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ComposePane(pane: Pane.Composing, state: UiState, c: MailController) {
    val draft = pane.draft
    var to by remember(pane.key) { mutableStateOf(draft?.to?.joinToString(", ") { it.full() }.orEmpty()) }
    var cc by remember(pane.key) { mutableStateOf(draft?.cc?.joinToString(", ") { it.full() }.orEmpty()) }
    var subject by remember(pane.key) { mutableStateOf(draft?.subject.orEmpty()) }
    var body by remember(pane.key) { mutableStateOf(draft?.body.orEmpty()) }
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Neue Nachricht") },
            navigationIcon = { IconButton(onClick = c::closePane) { Icon(Icons.Default.Close, "Verwerfen") } },
            actions = { Button(onClick = { c.send(to, cc, subject, body, draft) }, enabled = !state.busy, modifier = Modifier.padding(end = 12.dp)) { Text("Senden") } },
        )
        Progress(state.busy)
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(to, { to = it }, label = { Text("An") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(cc, { cc = it }, label = { Text("Cc") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(subject, { subject = it }, label = { Text("Betreff") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(body, { body = it }, label = { Text("Nachricht") }, modifier = Modifier.fillMaxWidth().weight(1f))
        }
    }
}

// --- Einstellungen -----------------------------------------------------------------------------------------

/** Zeile mit Text und Schalter. Die ganze Zeile ist anklickbar. */
@Composable
private fun SwitchRow(label: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = checked && enabled, enabled = enabled, role = Role.Switch, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(label, Modifier.weight(1f), color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant)
        Switch(checked = checked && enabled, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
private fun SectionTitle(text: String) = Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsPane(state: UiState, c: MailController) {
    val s = state.settings
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Einstellungen") },
            navigationIcon = { IconButton(onClick = c::closePane) { Icon(Icons.Default.Close, "Schließen") } },
        )
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxHeight().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // Benachrichtigungen
            SwitchRow("Benachrichtigungen bei neuen Nachrichten", s.notificationsOn, onChange = c::setNotifications)
            Text(
                "Geprüft wird, solange OpenMail geöffnet ist. Die Meldung nennt nur die Anzahl, nie Absender oder Betreff.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SectionTitle("Prüfintervall")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                DesktopSettings.ALLOWED_INTERVALS.forEach { minutes ->
                    FilterChip(
                        selected = s.intervalMinutes == minutes,
                        onClick = { c.setInterval(minutes) },
                        label = { Text(if (minutes == 1) "1 Minute" else "$minutes Minuten", maxLines = 1, softWrap = false) },
                        enabled = s.notificationsOn,
                    )
                }
            }
            OutlinedButton(onClick = { c.checkNow() }, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Jetzt auf neue Nachrichten prüfen")
            }
            HorizontalDivider()

            SectionTitle("Signatur")
            var signature by remember(state.signatureKey) { mutableStateOf(state.signature) }
            OutlinedTextField(
                value = signature, onValueChange = { signature = it.take(SIGNATURE_MAX_CHARS) }, label = { Text("Signatur") },
                minLines = 3, maxLines = 8, modifier = Modifier.fillMaxWidth(),
            )
            Text("Steht unter jeder neuen Nachricht und Antwort. Gespeichert am Mailserver: Alle OpenMail-Apps dieses Postfachs benutzen dieselbe. Andere Programme wie Roundcube haben ihre eigene.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedButton(onClick = { c.saveSignature(signature) }, enabled = !state.busy && signature.trim() != state.signature, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("Signatur speichern")
            }
            HorizontalDivider()

            SectionTitle("Farbschema")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                THEME_CHOICES.forEach { (value, label) ->
                    FilterChip(selected = s.theme == value, onClick = { c.setTheme(value) }, label = { Text(label, maxLines = 1, softWrap = false) })
                }
            }
            HorizontalDivider()

            // Speicher (Hauptkonto)
            val q = formatQuota(state.quota)
            val fraction = q.fraction
            if (state.quotaLoaded) {
                if (fraction != null) {
                    SectionTitle("Speicher")
                    Text(q.text)
                    LinearProgressIndicator(
                        progress = { fraction },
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
            SwitchRow("Automatisch nach Updates suchen", s.autoUpdateCheck, onChange = c::setAutoUpdateCheck)
            SwitchRow("Updates automatisch laden und installieren", s.autoUpdateInstall, enabled = s.autoUpdateCheck, onChange = c::setAutoUpdateInstall)
            Text(
                "Gesucht wird einmal am Tag. Beim automatischen Installieren beendet sich OpenMail kurz und startet neu.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            UpdateCard(state.update, c, showVersion = false)
            HorizontalDivider()

            // Info
            SectionTitle("Info")
            Text("Version ${BuildInfo.VERSION_NAME}")
            if (state.mailHost.isNotEmpty()) Text("Mailserver: ${state.mailHost}")
            if (state.issuerHost.isNotEmpty()) Text("Anmeldeserver: ${state.issuerHost}")
            Text(
                if (state.persistent) "Anmeldung: im Schlüsselbund des Systems gespeichert. Kein Postfach-Passwort auf diesem Gerät."
                else "Anmeldung: nur im Arbeitsspeicher (kein Schlüsselbund gefunden).",
            )
            Spacer(Modifier.height(24.dp))
        }
    }
}
