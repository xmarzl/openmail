package de.openmail.mail

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// --- Kleine Bausteine ---------------------------------------------------------------------------------------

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

/** Hinweis für leere Listen: mittig, gedämpft. */
@Composable
fun EmptyHint(text: String) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 64.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(Icons.Default.MailOutline, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.outline)
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Dezenter Hinweis auf ein gefundenes Update. Tippen führt zur Update-Karte in den Einstellungen. */
@Composable
private fun UpdateBanner(version: String, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.tertiaryContainer).clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Update $version verfügbar", Modifier.weight(1f), color = MaterialTheme.colorScheme.onTertiaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("Ansehen", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onTertiaryContainer)
    }
}

/** Hinweis, dass Android die Hintergrundprüfung bremst. Tippen führt zu den Einstellungen mit dem Knopf dagegen. */
@Composable
private fun BackgroundBanner(onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).clickable(onClick = onClick).heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Benachrichtigungen kommen verspätet", Modifier.weight(1f), color = MaterialTheme.colorScheme.onErrorContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text("Beheben", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onErrorContainer)
    }
}

// --- Obere Leiste und Kontoauswahl --------------------------------------------------------------------------

/** Adresse des aktiven Kontos über die ganze freie Breite, rechts daneben der Pfeil (dreht sich beim Aufklappen). */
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

private val ACCOUNT_ROW_HEIGHT = 56.dp
private const val MAX_ACCOUNT_ROWS = 6

// --- Startansicht -------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MailHome(state: UiState, vm: MailViewModel, onMenu: () -> Unit, modifier: Modifier = Modifier) {
    var accountsOpen by rememberSaveable { mutableStateOf(false) }
    val selection = state.selection
    val activeName = state.accounts.firstOrNull { it.id == state.activeAccountId }?.name ?: state.username
    val rows = remember(state.accounts, state.unreadByAccount, state.activeAccountId) {
        accountRows(state.accounts, state.unreadByAccount, state.activeAccountId)
    }
    val expandable = state.accounts.size > 1
    androidx.activity.compose.BackHandler(enabled = accountsOpen) { accountsOpen = false }

    Column(modifier.fillMaxSize()) {
        if (selection.active) {
            val chosen = state.messages.filter { it.id in selection.ids }
            val toSeen = markAsSeenTarget(chosen)
            TopAppBar(
            windowInsets = WindowInsets(0),
                title = { Text("${selection.count} ausgewählt") },
                navigationIcon = { IconButton(onClick = vm::clearSelection) { Icon(Icons.Default.Close, "Auswahl beenden") } },
                actions = {
                    IconButton(onClick = vm::selectAllMessages) { Icon(Icons.Default.CheckCircle, "Alle auswählen") }
                    IconButton(onClick = vm::markSelection) {
                        Icon(if (toSeen) Icons.Default.MailOutline else Icons.Default.Email, if (toSeen) "Als gelesen markieren" else "Als ungelesen markieren")
                    }
                    IconButton(onClick = vm::deleteSelected) { Icon(Icons.Default.Delete, "Löschen") }
                },
            )
        } else {
            TopAppBar(
            windowInsets = WindowInsets(0),
                title = { AccountTitle(activeName, expandable, accountsOpen) { accountsOpen = !accountsOpen; if (accountsOpen) vm.refreshUnreadCounts() } },
                navigationIcon = { IconButton(onClick = onMenu) { Icon(Icons.Default.Menu, "Menü") } },
                actions = {
                    BellButton(totalUnread(state.unreadByAccount), onClick = vm::openUnread)
                    IconButton(onClick = vm::refresh) { Icon(Icons.Default.Refresh, "Aktualisieren") }
                },
            )
        }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(Modifier.fillMaxSize()) {
                (state.update as? UpdateState.Available)?.let { UpdateBanner(it.info.version, vm::openSettings) }
                if (state.settings.notificationsOn && !state.settings.batteryUnrestricted) BackgroundBanner(vm::openSettings)
                state.currentBox?.let { box ->
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(roleName(box), style = MaterialTheme.typography.titleMedium)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (box.unread > 0) {
                                Text("${box.unread} ungelesen", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            }
                            if (canEmpty(box) && state.messages.isNotEmpty() && !selection.active) {
                                TextButton(onClick = vm::askEmptyBox, enabled = !state.busy) { Text("Leeren", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                    if (state.confirmEmptyBoxId == box.id) {
                        Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.errorContainer).padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
                            Text(emptyQuestion(box, maxOf(state.total, state.messages.size)), color = MaterialTheme.colorScheme.onErrorContainer)
                            Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TextButton(onClick = vm::cancelEmptyBox, modifier = Modifier.heightIn(min = 48.dp)) { Text("Abbrechen") }
                                TextButton(onClick = vm::emptyBox, modifier = Modifier.heightIn(min = 48.dp)) { Text("Endgültig löschen", color = MaterialTheme.colorScheme.error) }
                            }
                        }
                    }
                    HorizontalDivider()
                }
                MessageList(state, vm, onOpenDrawer = onMenu, modifier = Modifier.weight(1f))
            }
            if (accountsOpen && !selection.active) {
                Box(Modifier.fillMaxSize()) {
                    // Tippen neben das Feld klappt es zu.
                    Box(Modifier.fillMaxSize().clickable(indication = null, interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }) { accountsOpen = false })
                    AccountPanel(rows) { id -> accountsOpen = false; vm.selectAccount(id) }
                }
            }
        }
    }
}

// --- Nachrichtenliste ---------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageList(state: UiState, vm: MailViewModel, onOpenDrawer: () -> Unit, modifier: Modifier) {
    val selecting = state.selection.active
    val listState = rememberLazyListState()
    LaunchedEffect(state.scrollToId, state.messages) {
        val id = state.scrollToId ?: return@LaunchedEffect
        val index = state.messages.indexOfFirst { it.id == id }
        if (index >= 0) {
            listState.animateScrollToItem(index)
            vm.clearScrollTarget()
        }
    }
    LazyColumn(modifier.fillMaxSize().openDrawerOnSwipeRight(enabled = !selecting, onOpen = onOpenDrawer), state = listState) {
        if (state.messages.isEmpty() && !state.busy) {
            item { EmptyHint("Keine Nachrichten") }
        }
        items(state.messages, key = { it.id }) { m ->
            val current by rememberUpdatedState(m)
            val dismiss = rememberSwipeToDismissBoxState(
                confirmValueChange = { target ->
                    if (target == SwipeToDismissBoxValue.EndToStart) { vm.deleteMails(listOf(current)); true } else false
                },
            )
            SwipeToDismissBox(
                state = dismiss,
                modifier = Modifier.animateItem(),
                enableDismissFromStartToEnd = false,
                enableDismissFromEndToStart = !selecting,
                backgroundContent = {
                    if (dismiss.dismissDirection == SwipeToDismissBoxValue.EndToStart) {
                        Box(
                            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.error).padding(horizontal = 24.dp),
                            contentAlignment = Alignment.CenterEnd,
                        ) { Icon(Icons.Default.Delete, "Löschen", tint = MaterialTheme.colorScheme.onError) }
                    }
                },
            ) {
                MessageRow(
                    m, selected = m.id in state.selection,
                    onClick = { if (selecting) vm.toggleSelection(m.id) else vm.openMessage(m) },
                    onLongClick = { if (selecting) vm.toggleSelection(m.id) else vm.startSelection(m.id) },
                )
            }
            HorizontalDivider(Modifier.padding(start = 72.dp), color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
        }
        if (state.messages.size < state.total) {
            item { TextButton(onClick = vm::loadMore, modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)) { Text("Mehr laden (${state.messages.size} von ${state.total})") } }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MessageRow(m: EmailSummary, selected: Boolean, onClick: () -> Unit, onLongClick: () -> Unit) {
    val unread = !m.seen
    val weight = if (unread) FontWeight.Bold else FontWeight.Normal
    val name = m.from.display().ifEmpty { "Unbekannt" }
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val background = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface
    Row(
        Modifier.fillMaxWidth().background(background).combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        SenderAvatar(name, selected)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (unread) Box(Modifier.size(8.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary))
                Text(name, style = MaterialTheme.typography.titleSmall, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                if (m.hasAttachment) Icon(AttachIcon, "Mit Anhang", Modifier.size(16.dp), tint = muted)
                Text(formatListDate(m.receivedAt), style = MaterialTheme.typography.labelMedium, color = if (unread) MaterialTheme.colorScheme.primary else muted)
            }
            Text(m.subject.ifEmpty { "(kein Betreff)" }, style = MaterialTheme.typography.bodyMedium, fontWeight = weight, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (m.preview.isNotBlank()) {
                Text(m.preview, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

// --- Seitliches Menü ----------------------------------------------------------------------------------------

/** Ordner des aktiven Kontos mit Zahl der Ungelesenen, Trennlinie, Einstellungen. Ganz unten Abmelden. */
@Composable
fun DrawerContent(state: UiState, onBox: (Mailbox) -> Unit, onSettings: () -> Unit, onLogout: () -> Unit) {
    val colors = NavigationDrawerItemDefaults.colors()
    ModalDrawerSheet {
        Column(Modifier.fillMaxHeight().padding(horizontal = 12.dp, vertical = 12.dp)) {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                state.boxes.forEach { box ->
                    NavigationDrawerItem(
                        label = { Text(roleName(box)) },
                        selected = box.id == state.currentBox?.id,
                        badge = { if (box.unread > 0) Text(box.unread.toString(), style = MaterialTheme.typography.labelLarge) },
                        onClick = { onBox(box) },
                        colors = colors,
                    )
                }
                HorizontalDivider(Modifier.padding(vertical = 8.dp))
                NavigationDrawerItem(
                    label = { Text("Einstellungen") },
                    icon = { Icon(Icons.Default.Settings, null) },
                    selected = false,
                    onClick = onSettings,
                    colors = colors,
                )
            }
            NavigationDrawerItem(
                label = { Text("Abmelden") },
                icon = { Icon(Icons.AutoMirrored.Filled.ExitToApp, null) },
                selected = false,
                onClick = onLogout,
                colors = colors,
            )
        }
    }
}

/**
 * Wischen von links nach rechts öffnet das seitliche Menü, auch über den Zeilen. Die Zeilen (Wischen zum Löschen)
 * würden sonst jede waagerechte Bewegung für sich behalten. Nach links wischen bleibt bei der Zeile.
 */
private fun Modifier.openDrawerOnSwipeRight(enabled: Boolean, onOpen: () -> Unit): Modifier = composed {
    val open by rememberUpdatedState(onOpen)
    if (!enabled) return@composed this
    pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var dx = 0f
            var dy = 0f
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                if (!change.pressed) break
                val delta = change.positionChange()
                dx += delta.x
                dy += delta.y
                val slop = viewConfiguration.touchSlop
                if (dx > slop && dx > kotlin.math.abs(dy)) {
                    change.consume()
                    open()
                    // Rest der Bewegung schlucken, damit keine Zeile mitreagiert.
                    while (true) {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        val c = e.changes.firstOrNull { it.id == down.id } ?: break
                        c.consume()
                        if (!c.pressed) break
                    }
                    break
                }
                if (dx < -slop || kotlin.math.abs(dy) > slop) break
            }
        }
    }
}
