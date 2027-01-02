package de.openmail.desktop

import de.openmail.mail.useDarkTheme
import de.openmail.mail.canEmpty
import de.openmail.mail.emptyQuestion
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.VerticalDivider
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import de.openmail.mail.AccountRow
import de.openmail.mail.EmailSummary
import de.openmail.mail.accountRows
import de.openmail.mail.avatarColorIndex
import de.openmail.mail.badgeText
import de.openmail.mail.display
import de.openmail.mail.formatListDate
import de.openmail.mail.initialOf
import de.openmail.mail.markAsSeenTarget
import de.openmail.mail.roleName
import de.openmail.mail.totalUnread
import kotlinx.coroutines.launch
import java.io.File

/*
 * Oberfläche der Desktop-App. Gleiche Bausteine, Farben und Texte wie die Android-App (Material 3),
 * aber für ein breites Fenster in drei Spalten: links die Ordner (auf dem Handy das seitliche Menü),
 * in der Mitte die Nachrichtenliste (auf dem Handy die Startansicht), rechts Lesen, Schreiben, Einstellungen.
 */

/** Was nur das System kann. In Tests ein Platzhalter. */
interface PlatformActions {
    /** Öffnet die Adresse im Standard-Browser. False: kein Browser gefunden. */
    fun openUrl(url: String): Boolean
    /**
     * Startet die Installation des geprüften Update-Pakets. Wenn möglich ohne Rückfrage, die App beendet sich dann
     * selbst und startet neu. Sonst öffnet das System das Paket. False: beides ging nicht.
     */
    fun installUpdate(file: File): Boolean
    fun openFolder(dir: File): Boolean
    /** Systemmeldung. [text] enthält nie Mailinhalt. */
    fun notify(text: String)
    /** Zahl am Programmsymbol (macOS Dock). 0 entfernt sie. */
    fun setBadge(count: Int)
}

@Composable
fun OpenMailTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    // Wie die Android-App: Standardfarben von Material 3, hell oder dunkel nach dem System.
    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme(), content = content)
}

/** Die App im gewählten Farbschema (Einstellungen): wie das System, hell oder dunkel. */
@Composable
fun ThemedApp(c: MailController, platform: PlatformActions) {
    val state by c.state.collectAsState()
    OpenMailTheme(dark = useDarkTheme(state.settings.theme, isSystemInDarkTheme())) { AppRoot(c, platform) }
}

private val SIDEBAR_WIDTH = 248.dp
private val LIST_WIDTH = 400.dp

@Composable
fun AppRoot(c: MailController, platform: PlatformActions) {
    val state by c.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        c.events.collect { event ->
            when (event) {
                is UiEvent.OpenUrl -> if (!platform.openUrl(event.url)) c.showError("Kein Browser gefunden. Bitte die Anmeldeseite von Hand öffnen.")
                is UiEvent.InstallUpdate -> if (!platform.installUpdate(event.file)) c.showError("Das Update-Paket konnte nicht geöffnet werden.")
                is UiEvent.AttachmentSaved -> scope.launch {
                    snackbar.currentSnackbarData?.dismiss()
                    val result = snackbar.showSnackbar(
                        "Gespeichert in Downloads: ${event.file.name}", actionLabel = "Ordner öffnen", duration = SnackbarDuration.Long,
                    )
                    if (result == SnackbarResult.ActionPerformed) event.file.parentFile?.let(platform::openFolder)
                }
                is UiEvent.Deleted -> scope.launch {
                    // Eine neue Meldung ersetzt die alte, sonst warten Meldungen hintereinander.
                    snackbar.currentSnackbarData?.dismiss()
                    val result = snackbar.showSnackbar(
                        event.text, actionLabel = if (event.undoable) "Rückgängig" else null, duration = SnackbarDuration.Long,
                    )
                    if (result == SnackbarResult.ActionPerformed) c.undoDelete()
                }
                UiEvent.DismissUndo -> snackbar.currentSnackbarData?.dismiss()
                is UiEvent.NewMail -> platform.notify(newMailText(event.count))
            }
        }
    }
    LaunchedEffect(state.error, state.info) {
        val text = state.error ?: state.info
        if (text != null) {
            // Erst zurücksetzen: die Meldung bleibt sichtbar, blockiert aber keine folgende.
            c.clearMessage()
            scope.launch { snackbar.showSnackbar(text) }
        }
    }
    val unread = if (state.loggedIn) totalUnread(state.unreadByAccount) else 0
    LaunchedEffect(unread) { platform.setBadge(unread) }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }) { padding ->
        if (!state.loggedIn) {
            LoginPane(state, c, Modifier.padding(padding))
        } else {
            Row(Modifier.padding(padding).fillMaxSize()) {
                Sidebar(state, c)
                VerticalDivider()
                Box(Modifier.width(LIST_WIDTH).fillMaxHeight()) {
                    when (state.listMode) {
                        ListMode.Folder -> MailList(state, c)
                        ListMode.Unread -> UnreadList(state, c)
                    }
                    if (state.listMode == ListMode.Folder && !state.selection.active) {
                        FloatingActionButton(onClick = { c.compose() }, modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp)) {
                            Icon(Icons.Default.Add, "Neue Nachricht")
                        }
                    }
                }
                VerticalDivider()
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when (val pane = state.pane) {
                        Pane.None -> EmptyPane()
                        is Pane.Reading -> ReadingPane(state, c)
                        is Pane.Composing -> ComposePane(pane, state, c)
                        Pane.Settings -> SettingsPane(state, c)
                    }
                }
            }
        }
    }
}

// --- Kleine Bausteine (wie Android) ---------------------------------------------------------------------------

private val AvatarPalette = listOf(
    Color(0xFF5C6BC0), Color(0xFF26A69A), Color(0xFFEF6C00), Color(0xFF8E24AA),
    Color(0xFF3949AB), Color(0xFF00897B), Color(0xFFC2185B), Color(0xFF6D4C41),
)

/** Runder Kreis mit Anfangsbuchstabe (Farbe aus dem Namen). Ausgewählt: Häkchen. */
@Composable
fun SenderAvatar(name: String, selected: Boolean = false, modifier: Modifier = Modifier) {
    val color = if (selected) MaterialTheme.colorScheme.primary else AvatarPalette[avatarColorIndex(name) % AvatarPalette.size]
    Box(modifier.size(40.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
        if (selected) {
            Icon(Icons.Default.Check, null, tint = MaterialTheme.colorScheme.onPrimary)
        } else {
            Text(initialOf(name), color = Color.White, style = MaterialTheme.typography.titleMedium)
        }
    }
}

/** Glocke mit Plakette (Summe der Ungelesenen über alle Konten). */
@Composable
fun BellButton(count: Int, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        BadgedBox(badge = { if (count > 0) Badge { Text(badgeText(count)) } }) {
            Icon(Icons.Default.Notifications, "Neue Nachrichten")
        }
    }
}

// --- Linke Spalte: Ordner (auf dem Handy das seitliche Menü) ---------------------------------------------------

@Composable
private fun Sidebar(state: UiState, c: MailController) {
    val colors = NavigationDrawerItemDefaults.colors()
    PermanentDrawerSheet(Modifier.width(SIDEBAR_WIDTH)) {
        Column(Modifier.fillMaxHeight().padding(horizontal = 12.dp, vertical = 12.dp)) {
            Text("OpenMail", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                state.boxes.forEach { box ->
                    NavigationDrawerItem(
                        label = { Text(roleName(box), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        selected = state.listMode == ListMode.Folder && box.id == state.currentBox?.id,
                        badge = { if (box.unread > 0) Text(box.unread.toString(), style = MaterialTheme.typography.labelLarge) },
                        onClick = { c.selectBox(box) },
                        colors = colors,
                    )
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                NavigationDrawerItem(
                    label = { Text("Einstellungen") },
                    icon = { Icon(Icons.Default.Settings, null) },
                    selected = state.pane == Pane.Settings,
                    onClick = c::openSettings,
                    colors = colors,
                )
            }
            NavigationDrawerItem(
                label = { Text("Abmelden") },
                icon = { Icon(Icons.AutoMirrored.Filled.ExitToApp, null) },
                selected = false,
                onClick = c::logout,
                colors = colors,
            )
        }
    }
}

// --- Mittlere Spalte: obere Leiste, Kontoauswahl, Liste --------------------------------------------------------

/** Adresse des aktiven Kontos, rechts daneben der Pfeil (dreht sich beim Aufklappen). */
@Composable
private fun AccountTitle(label: String, expandable: Boolean, expanded: Boolean, onToggle: () -> Unit) {
    val angle by animateFloatAsState(if (expanded) 180f else 0f, label = "pfeil")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(enabled = expandable, onClick = onToggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f, fill = false))
        if (expandable) Icon(Icons.Default.ArrowDropDown, "Konto wählen", Modifier.rotate(angle))
    }
}

private val ACCOUNT_ROW_HEIGHT = 56.dp
private const val MAX_ACCOUNT_ROWS = 6

/** Aufgeklapptes Feld mit allen Konten der Sitzung. Höchstens 6 Zeilen sichtbar, danach Scrollen. */
@Composable
private fun AccountPanel(rows: List<AccountRow>, onSelect: (String) -> Unit) {
    Surface(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        shape = MaterialTheme.shapes.medium,
        tonalElevation = 3.dp,
        shadowElevation = 6.dp,
    ) {
        LazyColumn(Modifier.heightIn(max = ACCOUNT_ROW_HEIGHT * MAX_ACCOUNT_ROWS)) {
            items(rows, key = { it.account.id }) { row ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = ACCOUNT_ROW_HEIGHT)
                        .background(if (row.active) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                        .clickable { onSelect(row.account.id) }
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        row.account.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                        fontWeight = if (row.active) FontWeight.Bold else FontWeight.Normal,
                    )
                    row.unread?.let {
                        Text(
                            it.toString(),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (it > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            fontWeight = if (it > 0) FontWeight.Bold else FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MailList(state: UiState, c: MailController) {
    var accountsOpen by remember { mutableStateOf(false) }
    val selection = state.selection
    val activeName = state.accounts.firstOrNull { it.id == state.activeAccountId }?.name ?: state.username
    val rows = remember(state.accounts, state.unreadByAccount, state.activeAccountId) {
        accountRows(state.accounts, state.unreadByAccount, state.activeAccountId)
    }
    val expandable = state.accounts.size > 1

    Column(Modifier.fillMaxSize()) {
        if (selection.active) {
            val chosen = state.messages.filter { it.id in selection.ids }
            val toSeen = markAsSeenTarget(chosen)
            TopAppBar(
                title = { Text("${selection.count} ausgewählt") },
                navigationIcon = { IconButton(onClick = c::clearSelection) { Icon(Icons.Default.Close, "Auswahl beenden") } },
                actions = {
                    IconButton(onClick = c::selectAllMessages) { Icon(Icons.Default.CheckCircle, "Alle auswählen") }
                    IconButton(onClick = c::markSelection) {
                        Icon(if (toSeen) Icons.Default.MailOutline else Icons.Default.Email, if (toSeen) "Als gelesen markieren" else "Als ungelesen markieren")
                    }
                    IconButton(onClick = c::deleteSelected) { Icon(Icons.Default.Delete, "Löschen") }
                },
            )
        } else {
            TopAppBar(
                title = { AccountTitle(activeName, expandable, accountsOpen) { accountsOpen = !accountsOpen; if (accountsOpen) c.refreshUnreadCounts() } },
                actions = {
                    BellButton(totalUnread(state.unreadByAccount), onClick = c::openUnread)
                    IconButton(onClick = { c.refresh() }) { Icon(Icons.Default.Refresh, "Aktualisieren") }
                },
            )
        }
        Progress(state.busy)
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize()) {
                state.currentBox?.let { box ->
                    Row(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 16.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(roleName(box), style = MaterialTheme.typography.labelLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            Text("${box.unread} ungelesen", style = MaterialTheme.typography.labelLarge)
                            if (canEmpty(box) && state.messages.isNotEmpty() && !selection.active) {
                                Text(
                                    "Leeren", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.clickable(enabled = !state.busy, onClick = c::askEmptyBox),
                                )
                            }
                        }
                    }
                    if (state.confirmEmptyBoxId == box.id) {
                        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
                            Text(emptyQuestion(box, maxOf(state.total, state.messages.size)), color = MaterialTheme.colorScheme.onErrorContainer)
                            Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = c::cancelEmptyBox) { Text("Abbrechen") }
                                TextButton(onClick = c::emptyBox) { Text("Endgültig löschen", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                }
                MessageRows(state, c, Modifier.weight(1f))
            }
            if (accountsOpen && !selection.active) {
                Box(Modifier.fillMaxSize()) {
                    // Klick neben das Feld klappt es zu.
                    Box(Modifier.fillMaxSize().clickable(indication = null, interactionSource = remember { MutableInteractionSource() }) { accountsOpen = false })
                    AccountPanel(rows) { id -> accountsOpen = false; c.selectAccount(id) }
                }
            }
        }
    }
}

/** Fortschrittsbalken mit fester Höhe, damit die Liste beim Laden nicht springt. */
@Composable
fun Progress(busy: Boolean) {
    Box(Modifier.fillMaxWidth().heightIn(min = 4.dp)) {
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
private fun MessageRows(state: UiState, c: MailController, modifier: Modifier) {
    val selecting = state.selection.active
    val openId = (state.pane as? Pane.Reading)?.id
    val listState = rememberLazyListState()
    LaunchedEffect(state.scrollToId, state.messages) {
        val id = state.scrollToId ?: return@LaunchedEffect
        val index = state.messages.indexOfFirst { it.id == id }
        if (index >= 0) {
            listState.animateScrollToItem(index)
            c.clearScrollTarget()
        }
    }
    Box(modifier.fillMaxSize()) {
        LazyColumn(Modifier.fillMaxSize(), state = listState) {
            if (state.messages.isEmpty() && !state.busy) {
                item { Text("Keine Nachrichten", Modifier.padding(16.dp)) }
            }
            items(state.messages, key = { it.id }) { m ->
                Column(Modifier.animateItem()) {
                    MessageRow(
                        m, selected = m.id in state.selection, open = m.id == openId, selecting = selecting,
                        onClick = { if (selecting) c.toggleSelection(m.id) else c.openMessage(m) },
                        onSelect = { c.toggleSelection(m.id) },
                        onDelete = { c.deleteMails(listOf(m)) },
                    )
                    HorizontalDivider()
                }
            }
            if (state.messages.size < state.total) {
                item { TextButton(onClick = { c.loadMore() }, modifier = Modifier.fillMaxWidth()) { Text("Mehr laden (${state.messages.size} von ${state.total})") } }
            }
        }
        VerticalScrollbar(rememberScrollbarAdapter(listState), Modifier.align(Alignment.CenterEnd).fillMaxHeight())
    }
}

/**
 * Eine Zeile der Liste. Statt Wischen und langem Drücken (Handy): Klick auf den Kreis wählt aus,
 * beim Überfahren mit der Maus erscheint rechts der Papierkorb.
 */
@Composable
private fun MessageRow(
    m: EmailSummary, selected: Boolean, open: Boolean, selecting: Boolean,
    onClick: () -> Unit, onSelect: () -> Unit, onDelete: () -> Unit,
) {
    val weight = if (m.seen) FontWeight.Normal else FontWeight.Bold
    val name = m.from.display().ifEmpty { "Unbekannt" }
    val hover = remember { MutableInteractionSource() }
    val hovered by hover.collectIsHoveredAsState()
    val background = when {
        selected -> MaterialTheme.colorScheme.primaryContainer
        open -> MaterialTheme.colorScheme.secondaryContainer
        else -> MaterialTheme.colorScheme.surface
    }
    Row(
        Modifier.fillMaxWidth().background(background).hoverable(hover).clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SenderAvatar(name, selected, Modifier.clickable(onClickLabel = "Auswählen", onClick = onSelect))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 24.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(name, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (hovered && !selecting) {
                    IconButton(onClick = onDelete, modifier = Modifier.size(24.dp)) {
                        Icon(Icons.Default.Delete, "Löschen", Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    Text(formatListDate(m.receivedAt), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Text((if (m.hasAttachment) "[Anhang] " else "") + m.subject.ifEmpty { "(kein Betreff)" }, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(m.preview, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

// --- Mittlere Spalte: Neue Nachrichten (Glocke) -----------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun UnreadList(state: UiState, c: MailController) {
    val openId = (state.pane as? Pane.Reading)?.id
    Column(Modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text("Neue Nachrichten") },
            navigationIcon = { IconButton(onClick = c::showFolder) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
            actions = { IconButton(onClick = c::loadUnreadList) { Icon(Icons.Default.Refresh, "Aktualisieren") } },
        )
        Progress(state.unreadLoading)
        LazyColumn(Modifier.fillMaxSize()) {
            if (state.unreadMails.isEmpty() && !state.unreadLoading) {
                item { Text("Keine ungelesenen Nachrichten", Modifier.padding(16.dp)) }
            }
            items(state.unreadMails, key = { it.accountId + "/" + it.mail.id }) { u ->
                val name = u.mail.from.display().ifEmpty { "Unbekannt" }
                Row(
                    Modifier.fillMaxWidth()
                        .background(if (u.mail.id == openId) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface)
                        .clickable { c.openUnreadMail(u) }.padding(horizontal = 16.dp, vertical = 10.dp),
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
