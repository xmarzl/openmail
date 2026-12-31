import SwiftUI
import OpenMailKern

/// Nachricht lesen: Kopf, HTML-Ansicht (Vorgabe) oder aufbereiteter Text, Anhänge, unten Antworten.
struct ReadingView: View {
    @Environment(MailModel.self) private var model
    @Environment(\.colorScheme) private var scheme
    @State private var htmlHeight: CGFloat = 60
    @State private var htmlUnavailable = false

    var body: some View {
        ZStack {
            Theme.surface.ignoresSafeArea()
            if let d = model.reading.detail {
                ScrollView {
                    VStack(alignment: .leading, spacing: 16) {
                        MailHeader(detail: d)
                        Divider()
                        content(d)
                        if hasBothBodies(text: d.text, html: d.html) {
                            Button(model.reading.preferText ? "Original-Ansicht (HTML)" : "Text-Ansicht") { model.toggleBodyView() }
                                .buttonStyle(OutlinedButtonStyle())
                                .frame(maxWidth: 260)
                        }
                        if !d.attachments.isEmpty {
                            Text("Anhänge (\(d.attachments.count))").font(.system(size: 14, weight: .medium)).foregroundStyle(Theme.onSurfaceVariant)
                            ForEach(d.attachments, id: \.self) { a in AttachmentRow(attachment: a) }
                        }
                    }
                    .padding(16)
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
                .safeAreaInset(edge: .bottom) {
                    ReplyBar(showReplyAll: d.to.count + d.cc.count > 1)
                }
            } else if model.reading.loading {
                ProgressView()
            } else {
                EmptyHint(text: "Nachricht nicht geladen")
            }
            if let url = model.pendingLink {
                LinkSheet(url: url)
            }
        }
        .foregroundStyle(Theme.onSurface)
        .animation(.easeOut(duration: 0.2), value: model.pendingLink)
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(Theme.surface, for: .navigationBar)
        .toolbar {
            ToolbarItemGroup(placement: .topBarTrailing) {
                if let d = model.reading.detail {
                    Button { Task { await model.toggleSeenCurrent() } } label: {
                        Image(systemName: d.seen ? "envelope.badge" : "envelope.open")
                    }
                    .accessibilityLabel(d.seen ? "Als ungelesen markieren" : "Als gelesen markieren")
                    Button { Task { await model.deleteCurrent() } } label: {
                        Image(systemName: "trash")
                    }
                    .accessibilityLabel("Löschen")
                }
            }
        }
        // Links im Text öffnen nie direkt: Der Tipp zeigt nur das volle Ziel.
        .environment(\.openURL, OpenURLAction { url in
            model.askLink(url.absoluteString)
            return .handled
        })
        .onChange(of: model.reading.detail?.id) { _, _ in
            htmlHeight = 60
            htmlUnavailable = false
        }
    }

    @ViewBuilder
    private func content(_ d: EmailDetail) -> some View {
        switch chooseBodyView(text: d.text, html: d.html, preferText: model.reading.preferText) {
        case .html:
            if htmlUnavailable {
                Text("Die HTML-Ansicht ist auf diesem Gerät nicht verfügbar.").foregroundStyle(Theme.onSurfaceVariant)
            } else {
                SafeHtmlView(html: d.html ?? "", dark: scheme == .dark,
                             onHeight: { htmlHeight = max($0, 20) },
                             onLink: { model.askLink($0) },
                             onUnavailable: { htmlUnavailable = true })
                    .frame(height: htmlHeight)
                    .frame(maxWidth: .infinity)
            }
        case .text:
            MailBody(text: d.text ?? "")
        case .empty:
            Text("(kein Text)").foregroundStyle(Theme.onSurfaceVariant)
        }
    }
}

/// Kopf: Betreff groß, Absender mit Kreis, Datum, Empfänger als Kurzfassung zum Aufklappen.
private struct MailHeader: View {
    @Environment(MailModel.self) private var model
    let detail: EmailDetail

    var body: some View {
        let sender = detail.from.first
        let name = (sender?.display() ?? "").isEmpty ? "Unbekannt" : sender!.display()
        let open = model.reading.headerOpen
        VStack(alignment: .leading, spacing: 12) {
            Text(detail.subject.isEmpty ? "(kein Betreff)" : detail.subject).font(.system(size: 24, weight: .regular)).textSelection(.enabled)
            HStack(spacing: 12) {
                SenderAvatar(name: name)
                VStack(alignment: .leading, spacing: 1) {
                    Text(name).font(.system(size: 16, weight: .medium)).lineLimit(1)
                    if let sender, sender.display() != sender.email {
                        Text(sender.email).font(.system(size: 12)).foregroundStyle(Theme.onSurfaceVariant).lineLimit(1).truncationMode(.middle)
                    }
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Text(formatListDate(detail.receivedAt)).font(.system(size: 12, weight: .medium)).foregroundStyle(Theme.onSurfaceVariant)
            }
            Button { withAnimation(.easeOut(duration: 0.15)) { model.toggleHeader() } } label: {
                HStack(spacing: 4) {
                    let summary = recipientSummary(to: detail.to, cc: detail.cc, me: model.selfAddress)
                    Text(summary.isEmpty ? "Einzelheiten" : summary).font(.system(size: 14)).lineLimit(1)
                    Image(systemName: "arrowtriangle.down.fill").font(.system(size: 8)).rotationEffect(.degrees(open ? 180 : 0))
                    Spacer(minLength: 0)
                }
                .frame(minHeight: 40)
                .contentShape(Rectangle())
            }
            .foregroundStyle(Theme.onSurfaceVariant)
            .accessibilityLabel(open ? "Einzelheiten ausblenden" : "Einzelheiten anzeigen")
            if open {
                VStack(alignment: .leading, spacing: 6) {
                    DetailLine(label: "Von", value: detail.from.map { $0.full() }.joined(separator: ", "))
                    if !detail.replyTo.isEmpty { DetailLine(label: "Antwort an", value: detail.replyTo.map { $0.full() }.joined(separator: ", ")) }
                    if !detail.to.isEmpty { DetailLine(label: "An", value: detail.to.map { $0.full() }.joined(separator: ", ")) }
                    if !detail.cc.isEmpty { DetailLine(label: "Cc", value: detail.cc.map { $0.full() }.joined(separator: ", ")) }
                    DetailLine(label: "Datum", value: formatDate(detail.receivedAt))
                }
            }
        }
    }
}

private struct DetailLine: View {
    let label: String
    let value: String

    var body: some View {
        HStack(alignment: .top, spacing: 8) {
            Text(label).foregroundStyle(Theme.onSurfaceVariant).frame(width: 84, alignment: .leading)
            Text(value).textSelection(.enabled).frame(maxWidth: .infinity, alignment: .leading)
        }
        .font(.system(size: 12))
    }
}

/// Textteil der Mail: neu umbrochene Absätze, Zitate eingerückt mit Linie, lange Zitate anfangs eingeklappt.
private struct MailBody: View {
    @Environment(MailModel.self) private var model
    let text: String

    var body: some View {
        let segments = segmentBody(parseMailText(text))
        if segments.isEmpty {
            Text("(kein Text)").foregroundStyle(Theme.onSurfaceVariant)
        } else {
            VStack(alignment: .leading, spacing: 14) {
                ForEach(Array(segments.enumerated()), id: \.offset) { index, segment in
                    switch segment {
                    case .own(let blocks):
                        ForEach(Array(blocks.enumerated()), id: \.offset) { _, block in BlockText(block: block) }
                    case .quote(let blocks, let collapsed):
                        let open = !collapsed || model.reading.expandedQuotes.contains(index)
                        if collapsed {
                            Button(open ? "Zitierten Text ausblenden" : "Zitierten Text anzeigen") { model.toggleQuote(index) }
                                .buttonStyle(OutlinedButtonStyle())
                                .frame(maxWidth: 260)
                        }
                        if open {
                            ForEach(Array(blocks.enumerated()), id: \.offset) { _, block in QuoteBlock(block: block) }
                        }
                    }
                }
            }
        }
    }
}

private struct QuoteBlock: View {
    let block: TextBlock

    var body: some View {
        let indent = CGFloat((min(max(block.quoteLevel, 1), 3) - 1) * 12)
        HStack(alignment: .top, spacing: 0) {
            Rectangle().fill(Theme.outlineVariant).frame(width: 3)
            BlockText(block: block, quoted: true).padding(.leading, 14)
        }
        .fixedSize(horizontal: false, vertical: true)
        .padding(.leading, indent)
    }
}

/// Ein Absatz mit anklickbaren Stellen. Der Tipp läuft über `openURL` zur Link-Karte.
private struct BlockText: View {
    let block: TextBlock
    var quoted = false

    private var attributed: AttributedString {
        let ns = NSMutableAttributedString(string: block.text)
        for link in block.links {
            let range = NSRange(location: link.start, length: link.end - link.start)
            guard range.location >= 0, range.location + range.length <= ns.length, let url = URL(string: link.url) else { continue }
            ns.addAttribute(.link, value: url, range: range)
            ns.addAttribute(.underlineStyle, value: NSUnderlineStyle.single.rawValue, range: range)
        }
        return AttributedString(ns)
    }

    var body: some View {
        Text(attributed)
            .font(isHeadingBlock(block) ? .system(size: 14, weight: .semibold) : .system(size: 16))
            .lineSpacing(4)
            .foregroundStyle(quoted ? Theme.onSurfaceVariant : Theme.onSurface)
            .tint(Theme.primary)
            .textSelection(.enabled)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

private struct AttachmentRow: View {
    @Environment(MailModel.self) private var model
    let attachment: Attachment

    var body: some View {
        Button { Task { await model.openAttachment(attachment) } } label: {
            HStack(spacing: 12) {
                Image(systemName: "paperclip").foregroundStyle(Theme.primary)
                VStack(alignment: .leading, spacing: 1) {
                    Text(attachment.name).lineLimit(1).truncationMode(.middle)
                    Text(formatSize(attachment.size)).font(.system(size: 12)).foregroundStyle(Theme.onSurfaceVariant)
                }
                .frame(maxWidth: .infinity, alignment: .leading)
                Text("Sichern").font(.system(size: 14, weight: .medium)).foregroundStyle(Theme.primary)
            }
            .padding(.horizontal, 14)
            .padding(.vertical, 10)
            .frame(minHeight: 56)
            .overlay(RoundedRectangle(cornerRadius: 12).stroke(Theme.outlineVariant, lineWidth: 1))
            .contentShape(Rectangle())
        }
        .foregroundStyle(Theme.onSurface)
        .accessibilityLabel("Anhang \(attachment.name), \(formatSize(attachment.size)), sichern oder teilen")
    }
}

/// Feste Leiste unten: Antworten und, bei mehreren Empfängern, Allen antworten.
private struct ReplyBar: View {
    @Environment(MailModel.self) private var model
    let showReplyAll: Bool

    var body: some View {
        HStack(spacing: 12) {
            Button { model.reply(all: false) } label: {
                Label("Antworten", systemImage: "arrowshape.turn.up.left")
            }
            .buttonStyle(TonalButtonStyle())
            if showReplyAll {
                Button { model.reply(all: true) } label: {
                    Label("Allen antworten", systemImage: "arrowshape.turn.up.left.2").lineLimit(1)
                }
                .buttonStyle(OutlinedButtonStyle())
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
        .background(Theme.surfaceContainer)
    }
}

/// Eigener Baustein statt System-Dialog: zeigt das vollständige Ziel eines angetippten Links.
/// Erst „Öffnen“ verlässt die App. So fällt auf, wenn der Linktext ein anderes Ziel vortäuscht.
struct LinkSheet: View {
    @Environment(MailModel.self) private var model
    let url: String

    var body: some View {
        let mail = url.lowercased().hasPrefix("mailto:")
        ZStack(alignment: .bottom) {
            Color.black.opacity(0.32).ignoresSafeArea().onTapGesture { model.dismissLink() }
                .accessibilityLabel("Schließen")
            VStack(alignment: .leading, spacing: 12) {
                Text(mail ? "Nachricht schreiben?" : "Link öffnen?").font(.system(size: 22))
                if mail {
                    let addresses = mailtoAddresses(url).joined(separator: ", ")
                    Text(addresses.isEmpty ? "Ungültige Adresse" : addresses).font(.system(size: 16, weight: .bold))
                } else {
                    Text("Ziel: \(linkHost(url) ?? "unbekannt")").font(.system(size: 16, weight: .bold))
                    if url.lowercased().hasPrefix("http://") {
                        Text("Unverschlüsselte Verbindung (http).").font(.system(size: 14)).foregroundStyle(Theme.error)
                    }
                }
                ScrollView {
                    Text(url)
                        .font(.system(size: 14, design: .monospaced))
                        .textSelection(.enabled)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(12)
                }
                .frame(maxHeight: 160)
                .fixedSize(horizontal: false, vertical: true)
                .background(Theme.surfaceVariant, in: RoundedRectangle(cornerRadius: 8))
                HStack(spacing: 8) {
                    Spacer(minLength: 0)
                    Button("Abbrechen") { model.dismissLink() }
                        .foregroundStyle(Theme.primary)
                        .lineLimit(1)
                        .fixedSize()
                        .padding(.horizontal, 8)
                        .frame(minHeight: 44)
                    Button("Kopieren") { model.copyLink() }
                        .buttonStyle(OutlinedButtonStyle())
                        .frame(width: 104)
                    Button(mail ? "Schreiben" : "Öffnen") { model.openLink() }
                        .buttonStyle(FilledButtonStyle())
                        .frame(width: 104)
                }
            }
            .padding(.horizontal, 24)
            .padding(.top, 20)
            .padding(.bottom, 12)
            .frame(maxWidth: .infinity, alignment: .leading)
            .foregroundStyle(Theme.onSurface)
            .background {
                UnevenRoundedRectangle(topLeadingRadius: 28, topTrailingRadius: 28).fill(Theme.surfaceContainerHigh).ignoresSafeArea(edges: .bottom)
            }
            .transition(.move(edge: .bottom))
        }
    }
}
