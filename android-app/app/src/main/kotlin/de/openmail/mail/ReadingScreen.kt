package de.openmail.mail

import android.content.ClipData
import android.content.ClipboardManager
import android.graphics.Color as AndroidColor
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.CookieManager
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.DisableSelection
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.MailOutline
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView

// --- Symbole, die es im kleinen Symbolpaket nicht gibt (Material-Pfade) -------------------------------------------

private fun materialIcon(name: String, path: String): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(addPathNodes(path), fill = SolidColor(Color.Black)).build()

internal val ReplyIcon: ImageVector by lazy {
    materialIcon("Reply", "M10,9V5l-7,7 7,7v-4.1c5,0 8.5,1.6 11,5.1 -1,-5 -4,-10 -11,-11z")
}
internal val ReplyAllIcon: ImageVector by lazy {
    materialIcon("ReplyAll", "M7,8V5l-7,7 7,7v-3l-4,-4 4,-4zM13,9V5l-7,7 7,7v-4.1c5,0 8.5,1.6 11,5.1 -1,-5 -4,-10 -11,-11z")
}
internal val AttachIcon: ImageVector by lazy {
    materialIcon(
        "Attach",
        "M16.5,6v11.5c0,2.21 -1.79,4 -4,4s-4,-1.79 -4,-4V5c0,-1.38 1.12,-2.5 2.5,-2.5s2.5,1.12 2.5,2.5v10.5c0,0.55 -0.45,1 -1,1s-1,-0.45 -1,-1V6H10v9.5" +
            "c0,1.38 1.12,2.5 2.5,2.5s2.5,-1.12 2.5,-2.5V5c0,-2.21 -1.79,-4 -4,-4S7,2.79 7,5v12.5c0,3.04 2.46,5.5 5.5,5.5s5.5,-2.46 5.5,-5.5V6h-1.5z",
    )
}
internal val SendIcon: ImageVector by lazy { materialIcon("Send", "M2.01,21L23,12 2.01,3 2,10l15,2 -15,2z") }

// --- Nachricht lesen ----------------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReadingScreen(state: UiState, vm: MailViewModel, modifier: Modifier) {
    val d = state.detail
    val r = state.reading
    Box(modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            TopAppBar(
                windowInsets = WindowInsets(0),
                title = {},
                navigationIcon = { IconButton(onClick = { vm.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Zurück") } },
                actions = {
                    if (d != null) {
                        IconButton(onClick = vm::toggleSeen) {
                            Icon(
                                if (d.seen) Icons.Default.Email else Icons.Default.MailOutline,
                                if (d.seen) "Als ungelesen markieren" else "Als gelesen markieren",
                            )
                        }
                        IconButton(onClick = vm::deleteCurrent) { Icon(Icons.Default.Delete, "Löschen") }
                    }
                },
            )
            if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (d == null) return@Column
            Column(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                MailHeader(d, state.username, r.recipientsOpen, vm::toggleRecipients)
                HorizontalDivider()
                val view = chooseBodyView(d.text, d.html, r.showText)
                when (view) {
                    BodyView.TEXT -> MailBody(d.text.orEmpty(), r.expandedQuotes, vm::toggleQuote, vm::requestLink)
                    BodyView.HTML -> {
                        if (!r.remoteImages && hasRemoteImages(d.html)) RemoteImagesHint(vm::loadRemoteImages)
                        SafeHtml(embedInlineImages(d.html.orEmpty(), r.inlineData), vm::requestLink, r.remoteImages)
                    }
                    BodyView.EMPTY -> Text("(kein Text)", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (hasBothBodies(d.text, d.html)) {
                    TextButton(onClick = vm::toggleHtml) { Text(if (view == BodyView.HTML) "Text-Ansicht" else "Original-Ansicht (HTML)") }
                }
                if (d.attachments.isNotEmpty()) {
                    HorizontalDivider()
                    Text("Anhänge (${d.attachments.size})", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    d.attachments.forEach { a -> AttachmentRow(a) { vm.openAttachment(a) } }
                }
                Spacer(Modifier.height(8.dp))
            }
            ReplyBar(showReplyAll = d.to.size + d.cc.size > 1, onReply = { vm.reply(false) }, onReplyAll = { vm.reply(true) })
        }
        r.pendingLink?.let { url ->
            val context = LocalContext.current
            LinkSheet(
                url = url,
                onOpen = vm::openPendingLink,
                onCopy = {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Adresse", url))
                    vm.linkCopied(announce = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU)
                },
                onDismiss = vm::dismissLink,
            )
        }
    }
}

/** Kopf: Betreff groß, Absender mit Kreis, Datum, Empfänger als Kurzfassung zum Aufklappen. */
@Composable
private fun MailHeader(d: EmailDetail, self: String, open: Boolean, onToggle: () -> Unit) {
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    val sender = d.from.firstOrNull()
    val name = sender?.display().orEmpty().ifEmpty { "Unbekannt" }
    Text(d.subject.ifEmpty { "(kein Betreff)" }, style = MaterialTheme.typography.headlineSmall)
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        SenderAvatar(name)
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sender != null && !sender.name.isNullOrBlank()) {
                Text(sender.email, style = MaterialTheme.typography.bodySmall, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        Text(formatListDate(d.receivedAt), style = MaterialTheme.typography.labelMedium, color = muted)
    }
    val angle by animateFloatAsState(if (open) 180f else 0f, label = "empfaenger")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 40.dp).clickable(onClickLabel = if (open) "Einzelheiten ausblenden" else "Einzelheiten anzeigen", onClick = onToggle),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            recipientSummary(d.to, d.cc, self).ifEmpty { "Einzelheiten" },
            style = MaterialTheme.typography.bodyMedium, color = muted, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(Icons.Default.ArrowDropDown, null, Modifier.rotate(angle), tint = muted)
    }
    if (open) {
        SelectionContainer {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                DetailLine("Von", d.from.joinToString(", ") { it.full() })
                if (d.replyTo.isNotEmpty()) DetailLine("Antwort an", d.replyTo.joinToString(", ") { it.full() })
                if (d.to.isNotEmpty()) DetailLine("An", d.to.joinToString(", ") { it.full() })
                if (d.cc.isNotEmpty()) DetailLine("Cc", d.cc.joinToString(", ") { it.full() })
                DetailLine("Datum", formatDate(d.receivedAt))
            }
        }
    }
}

@Composable
private fun DetailLine(label: String, value: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(label, Modifier.width(84.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
    }
}

/** Textteil der Mail: neu umbrochene Absätze, Zitate eingerückt mit Linie, lange Zitate anfangs eingeklappt. */
@Composable
private fun MailBody(text: String, expanded: Set<Int>, onToggleQuote: (Int) -> Unit, onLink: (String) -> Unit) {
    val segments = remember(text) { segmentBody(parseMailText(text)) }
    if (segments.isEmpty()) {
        Text("(kein Text)", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    SelectionContainer {
        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            segments.forEachIndexed { index, segment ->
                when (segment) {
                    is BodySegment.Own -> segment.blocks.forEach { BlockText(it, onLink) }
                    is BodySegment.Quote -> {
                        val open = !segment.collapsed || index in expanded
                        if (segment.collapsed) {
                            DisableSelection {
                                OutlinedButton(onClick = { onToggleQuote(index) }) {
                                    Text(if (open) "Zitierten Text ausblenden" else "Zitierten Text anzeigen")
                                }
                            }
                        }
                        if (open) segment.blocks.forEach { QuoteBlock(it, onLink) }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuoteBlock(block: TextBlock, onLink: (String) -> Unit) {
    val line = MaterialTheme.colorScheme.outlineVariant
    val indent = (block.quoteLevel.coerceIn(1, 3) - 1) * 12
    Box(
        Modifier.fillMaxWidth().padding(start = indent.dp)
            .drawBehind { drawRect(line, size = Size(3.dp.toPx(), size.height)) }
            .padding(start = 14.dp),
    ) { BlockText(block, onLink) }
}

@Composable
private fun BlockText(block: TextBlock, onLink: (String) -> Unit) {
    val open by rememberUpdatedState(onLink)
    val quoted = block.quoteLevel > 0
    val linkColor = MaterialTheme.colorScheme.primary
    val annotated = remember(block, linkColor) {
        val styles = TextLinkStyles(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
        buildAnnotatedString {
            append(block.text)
            block.links.forEach { l ->
                if (l.start in 0 until l.end && l.end <= block.text.length) {
                    addLink(LinkAnnotation.Clickable(l.url, styles) { open(l.url) }, l.start, l.end)
                }
            }
        }
    }
    val heading = isHeadingBlock(block)
    val base = if (heading) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyLarge.copy(lineHeight = 26.sp)
    Text(
        annotated,
        style = base,
        fontWeight = if (heading) FontWeight.Bold else null,
        color = if (quoted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
    )
}

@Composable
private fun AttachmentRow(a: Attachment, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = MaterialTheme.shapes.medium,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp).heightIn(min = 36.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(AttachIcon, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(a.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(formatSize(a.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Text("Öffnen", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        }
    }
}

/** Feste Leiste unten: Antworten und, bei mehreren Empfängern, Allen antworten. */
@Composable
private fun ReplyBar(showReplyAll: Boolean, onReply: () -> Unit, onReplyAll: () -> Unit) {
    Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            FilledTonalButton(onClick = onReply, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                Icon(ReplyIcon, null, Modifier.size(18.dp))
                Spacer(Modifier.size(8.dp))
                Text("Antworten", maxLines = 1)
            }
            if (showReplyAll) {
                OutlinedButton(onClick = onReplyAll, modifier = Modifier.weight(1f).heightIn(min = 48.dp)) {
                    Icon(ReplyAllIcon, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text("Allen antworten", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

// --- Link bestätigen ----------------------------------------------------------------------------------------------

/**
 * Eigener Baustein statt System-Dialog: zeigt das vollständige Ziel eines angetippten Links.
 * Erst „Öffnen“ verlässt die App. So fällt auf, wenn der Linktext ein anderes Ziel vortäuscht.
 */
@Composable
private fun BoxScope.LinkSheet(url: String, onOpen: () -> Unit, onCopy: () -> Unit, onDismiss: () -> Unit) {
    val mail = url.startsWith("mailto:", ignoreCase = true)
    val host = linkHost(url)
    Box(
        Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.4f))
            .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }, onClickLabel = "Schließen", onClick = onDismiss),
    )
    Surface(
        modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth()
            // Tippen auf die Karte selbst schließt nicht.
            .clickable(indication = null, interactionSource = remember { MutableInteractionSource() }, onClick = {}),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        tonalElevation = 6.dp,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (mail) "Nachricht schreiben?" else "Link öffnen?", style = MaterialTheme.typography.titleLarge)
            if (mail) {
                Text(mailtoAddresses(url).joinToString(", ").ifEmpty { "Ungültige Adresse" }, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            } else {
                Text("Ziel: ${host ?: "unbekannt"}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                if (url.startsWith("http://", ignoreCase = true)) {
                    Text("Unverschlüsselte Verbindung (http).", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
            }
            Surface(color = MaterialTheme.colorScheme.surfaceVariant, shape = MaterialTheme.shapes.small, modifier = Modifier.fillMaxWidth()) {
                SelectionContainer {
                    Text(
                        url,
                        Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()).padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace,
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onDismiss) { Text("Abbrechen") }
                OutlinedButton(onClick = onCopy) { Text("Kopieren") }
                Button(onClick = onOpen) { Text(if (mail) "Schreiben" else "Öffnen") }
            }
        }
    }
}

// --- HTML-Mail ----------------------------------------------------------------------------------------------------

/** Adressarten, die die HTML-Ansicht nie abruft. HTTPS ist nur für Bilder nach „Bilder laden“ offen. */
private val BLOCKED_SCHEMES = setOf("http", "ws", "wss", "ftp", "file", "content")

/** Hinweis über einer Mail mit Bildern aus dem Internet. Erst der Tipp auf „Bilder laden“ erlaubt sie, nur für diese Mail. */
@Composable
private fun RemoteImagesHint(onLoad: () -> Unit) {
    Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 4.dp)) {
            Text(
                "Bilder aus dem Internet sind blockiert. Beim Laden erfährt der Absender, dass und wann die Mail geöffnet wurde.",
                color = MaterialTheme.colorScheme.onSecondaryContainer, style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onLoad, modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp)) { Text("Bilder laden") }
        }
    }
}

/**
 * HTML-Mail ohne JavaScript. Ohne [remoteImages] auch ohne Netzzugriff: Bilder aus dem Internet bleiben weg (Tracking-Pixel).
 * Mit [remoteImages] (Tipp des Nutzers, nur diese Mail) lädt die Ansicht Bilder über HTTPS, sonst weiterhin nichts:
 * keine Skripte, Schriften, Rahmen, kein HTTP, keine Cookies.
 * Zusätzlich sperrt eine Richtlinie alles außer Inline-Stilen ([safeHtmlDocument]).
 * Links öffnet die Ansicht nie selbst: Ein Tipp meldet nur das Ziel an [onLink], die App fragt dann nach.
 * Die Höhe folgt dem Inhalt, gescrollt wird mit der ganzen Nachricht.
 */
@Composable
fun SafeHtml(html: String, onLink: (String) -> Unit, remoteImages: Boolean = false) {
    val dark = LocalDarkTheme.current
    val link by rememberUpdatedState(onLink)
    val fontScale = LocalDensity.current.fontScale
    val page = remember(html, dark, remoteImages) { safeHtmlDocument(html, dark, remoteImages) }
    key(page, remoteImages) {
        AndroidView(
            modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp),
            factory = { ctx ->
                WebView(ctx).apply {
                    layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    setBackgroundColor(AndroidColor.TRANSPARENT)
                    isVerticalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_NEVER
                    settings.javaScriptEnabled = false
                    settings.blockNetworkLoads = !remoteImages
                    settings.blockNetworkImage = !remoteImages
                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    CookieManager.getInstance().setAcceptCookie(false)
                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, false)
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.domStorageEnabled = false
                    settings.setGeolocationEnabled(false)
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.setSupportMultipleWindows(false)
                    settings.textZoom = (fontScale * 100).toInt().coerceIn(50, 300)
                    webViewClient = object : WebViewClient() {
                        /** Zweite Sperre neben der Richtlinie: Aus dem Netz kommt höchstens ein Abruf per GET über HTTPS. */
                        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                            val scheme = request.url.scheme?.lowercase()
                            val image = remoteImages && scheme == "https" && request.method == "GET" && !request.isForMainFrame
                            val blocked = scheme in BLOCKED_SCHEMES || (scheme == "https" && !image)
                            return if (blocked) WebResourceResponse("text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0))) else null
                        }

                        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                            // Nie in der Ansicht laden. Nur ein echter Tipp meldet das Ziel, keine Weiterleitung der Mail.
                            if (request.hasGesture()) link(request.url.toString())
                            return true
                        }
                    }
                    loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
                }
            },
            onRelease = { it.destroy() },
        )
    }
}
