import SwiftUI
import OpenMailKern

/// Startansicht: obere Leiste, Nachrichtenliste des aktiven Kontos, seitliches Menü, Kontoauswahl.
struct HomeView: View {
    @Environment(MailModel.self) private var model

    var body: some View {
        VStack(spacing: 0) {
            if model.selection.active { SelectionBar() } else { TopBar() }
            MessageList()
        }
        .background(Theme.surface)
        .overlay(alignment: .bottomTrailing) {
            if !model.selection.active {
                Button { model.newMessage() } label: {
                    Image(systemName: "plus")
                        .font(.system(size: 22, weight: .medium))
                        .frame(width: 56, height: 56)
                        .foregroundStyle(Theme.onPrimaryContainer)
                        .background(Theme.primaryContainer, in: RoundedRectangle(cornerRadius: 16))
                        .shadow(color: .black.opacity(0.2), radius: 5, y: 3)
                }
                .accessibilityLabel("Neue Nachricht")
                .padding(.trailing, 16)
                .padding(.bottom, model.snack == nil ? 16 : 76)
            }
        }
        .overlay(alignment: .topLeading) {
            if model.accountsOpen { AccountPicker().padding(.top, 56) }
        }
        .overlay { DrawerOverlay() }
        .toolbar(.hidden, for: .navigationBar)
    }
}

/// Knopf der oberen Leiste: Symbol mit Tippfläche von 44 Punkten.
struct BarButton: View {
    let symbol: String
    let label: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: symbol).font(.system(size: 19, weight: .regular)).frame(width: 44, height: 44)
        }
        .foregroundStyle(Theme.onSurfaceVariant)
        .accessibilityLabel(label)
    }
}

private struct TopBar: View {
    @Environment(MailModel.self) private var model

    var body: some View {
        HStack(spacing: 0) {
            BarButton(symbol: "line.3.horizontal", label: "Menü") { withAnimation(.easeOut(duration: 0.2)) { model.drawerOpen = true } }
            Button {
                if model.accounts.count > 1 { withAnimation(.easeOut(duration: 0.15)) { model.accountsOpen.toggle() } }
            } label: {
                HStack(spacing: 4) {
                    Text(model.accountLabel).font(.system(size: 18, weight: .regular)).lineLimit(1).truncationMode(.middle)
                    if model.accounts.count > 1 {
                        Image(systemName: "arrowtriangle.down.fill").font(.system(size: 9)).rotationEffect(.degrees(model.accountsOpen ? 180 : 0))
                    }
                }
                .frame(maxWidth: .infinity, minHeight: 44, alignment: .leading)
                .contentShape(Rectangle())
            }
            .foregroundStyle(Theme.onSurface)
            .accessibilityLabel("Konto wählen, \(model.accountLabel)")
            .padding(.leading, 4)
            Button { Task { await model.showUnread() } } label: {
                Image(systemName: "bell.fill").font(.system(size: 18)).frame(width: 44, height: 44)
                    .overlay(alignment: .topTrailing) {
                        if model.bellCount > 0 {
                            Text(badgeText(model.bellCount))
                                .font(.system(size: 11, weight: .medium))
                                .foregroundStyle(Theme.onError)
                                .padding(.horizontal, 5)
                                .frame(minWidth: 16, minHeight: 16)
                                .background(Theme.error, in: Capsule())
                                .offset(x: -2, y: 5)
                        }
                    }
            }
            .foregroundStyle(Theme.onSurfaceVariant)
            .accessibilityLabel("Neue Nachrichten, \(model.bellCount)")
            if model.busy {
                ProgressView().frame(width: 44, height: 44)
            } else {
                BarButton(symbol: "arrow.clockwise", label: "Aktualisieren") { Task { await model.refresh() } }
            }
        }
        .padding(.horizontal, 4)
        .frame(height: 56)
        .background(Theme.surface)
    }
}

private struct SelectionBar: View {
    @Environment(MailModel.self) private var model

    var body: some View {
        let toSeen = markAsSeenTarget(model.selectedMails)
        HStack(spacing: 0) {
            BarButton(symbol: "xmark", label: "Auswahl beenden") { model.clearSelection() }
            Text("\(model.selection.count) ausgewählt").font(.system(size: 18)).frame(maxWidth: .infinity, alignment: .leading).padding(.leading, 4)
            BarButton(symbol: "checkmark.circle.fill", label: "Alle auswählen") { model.selectAllMessages() }
            BarButton(symbol: toSeen ? "envelope.open" : "envelope.badge", label: toSeen ? "Als gelesen markieren" : "Als ungelesen markieren") {
                Task { await model.markSelected() }
            }
            BarButton(symbol: "trash", label: "Löschen") { Task { await model.deleteSelected() } }
        }
        .padding(.horizontal, 4)
        .frame(height: 56)
        .foregroundStyle(Theme.onSurface)
        .background(Theme.surfaceContainer)
    }
}

// --- Nachrichtenliste --------------------------------------------------------------------------------------------

private struct MessageList: View {
    @Environment(MailModel.self) private var model

    var body: some View {
        let selecting = model.selection.active
        List {
            if model.messages.isEmpty && !model.busy {
                EmptyHint(text: "Keine Nachrichten")
                    .listRowSeparator(.hidden)
                    .listRowBackground(Theme.surface)
            }
            ForEach(model.messages) { m in
                MessageRow(mail: m, selected: model.selection.contains(m.id))
                    .contentShape(Rectangle())
                    .onTapGesture {
                        if selecting { model.toggleSelection(m.id) } else { Task { await model.open(m) } }
                    }
                    .onLongPressGesture {
                        if selecting { model.toggleSelection(m.id) } else { model.startSelection(m.id) }
                    }
                    .listRowInsets(EdgeInsets())
                    .listRowSeparator(.hidden)
                    .listRowBackground(model.selection.contains(m.id) ? Theme.primaryContainer : Theme.surface)
                    .swipeActions(edge: .trailing, allowsFullSwipe: true) {
                        if !selecting {
                            Button(role: .destructive) {
                                Task { await model.deleteMails([m]) }
                            } label: {
                                Label("Löschen", systemImage: "trash")
                            }
                            .tint(Theme.error)
                        }
                    }
                    .accessibilityElement(children: .combine)
                    .accessibilityAddTraits(.isButton)
            }
            if model.messages.count < model.total {
                Button("Mehr laden (\(model.messages.count) von \(model.total))") { Task { await model.loadMore() } }
                    .frame(maxWidth: .infinity, minHeight: 56)
                    .foregroundStyle(Theme.primary)
                    .listRowSeparator(.hidden)
                    .listRowBackground(Theme.surface)
            }
            // Platz, damit der Knopf „Neue Nachricht“ die letzte Zeile nicht verdeckt.
            Color.clear.frame(height: 72).listRowSeparator(.hidden).listRowBackground(Theme.surface)
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .background(Theme.surface)
        .refreshable { await model.refresh() }
    }
}

/// Eine Zeile der Liste: Kreis mit Anfangsbuchstabe, Absender, Datum, Betreff, Vorschau. Ungelesen ist fett.
struct MessageRow: View {
    let mail: EmailSummary
    var selected = false
    var account: String?

    var body: some View {
        let unread = !mail.seen
        let name = mail.from.display().isEmpty ? "Unbekannt" : mail.from.display()
        VStack(spacing: 0) {
            HStack(alignment: .top, spacing: 16) {
                SenderAvatar(name: name, selected: selected)
                VStack(alignment: .leading, spacing: 2) {
                    HStack(spacing: 8) {
                        if unread { Circle().fill(Theme.primary).frame(width: 8, height: 8).accessibilityLabel("Ungelesen") }
                        Text(name).font(.system(size: 15, weight: unread ? .bold : .medium)).lineLimit(1).frame(maxWidth: .infinity, alignment: .leading)
                        if mail.hasAttachment {
                            Image(systemName: "paperclip").font(.system(size: 13)).foregroundStyle(Theme.onSurfaceVariant).accessibilityLabel("Mit Anhang")
                        }
                        Text(formatListDate(mail.receivedAt)).font(.system(size: 12, weight: .medium)).foregroundStyle(unread ? Theme.primary : Theme.onSurfaceVariant)
                    }
                    Text(mail.subject.isEmpty ? "(kein Betreff)" : mail.subject).font(.system(size: 15, weight: unread ? .bold : .regular)).lineLimit(1)
                    if !mail.preview.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
                        Text(mail.preview).font(.system(size: 13)).foregroundStyle(Theme.onSurfaceVariant).lineLimit(2)
                    }
                    if let account {
                        Text(account).font(.system(size: 12, weight: .medium)).foregroundStyle(Theme.primary).lineLimit(1)
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            Rectangle().fill(Theme.outlineVariant.opacity(0.6)).frame(height: 1).padding(.leading, 72)
        }
        .foregroundStyle(Theme.onSurface)
    }
}

// --- Kontoauswahl ------------------------------------------------------------------------------------------------

/// Kontoauswahl unter der oberen Leiste: eigenes Konto zuerst, dann geteilte Postfächer, je mit Ungelesen-Zahl.
private struct AccountPicker: View {
    @Environment(MailModel.self) private var model

    var body: some View {
        VStack(spacing: 0) {
            ForEach(model.accountRowsList) { row in
                Button { Task { await model.selectAccount(row.account) } } label: {
                    HStack(spacing: 12) {
                        SenderAvatar(name: row.account.name, size: 32)
                        Text(row.account.name).lineLimit(1).truncationMode(.middle).frame(maxWidth: .infinity, alignment: .leading)
                        if let unread = row.unread, unread > 0 {
                            Text(badgeText(unread)).font(.system(size: 13, weight: .semibold)).foregroundStyle(Theme.primary)
                        }
                        Image(systemName: "checkmark").foregroundStyle(Theme.primary).opacity(row.active ? 1 : 0)
                    }
                    .padding(.horizontal, 16)
                    .frame(minHeight: 52)
                    .contentShape(Rectangle())
                }
                .foregroundStyle(Theme.onSurface)
                .background(row.active ? Theme.secondaryContainer.opacity(0.6) : Color.clear)
            }
        }
        .padding(.vertical, 8)
        .background(Theme.surfaceContainerHigh, in: RoundedRectangle(cornerRadius: 12))
        .shadow(color: .black.opacity(0.2), radius: 8, y: 4)
        .padding(.horizontal, 12)
        .frame(maxWidth: 420)
    }
}

// --- Seitliches Menü ---------------------------------------------------------------------------------------------

/// Ordner des aktiven Kontos mit Zahl der Ungelesenen, Trennlinie, Einstellungen. Ganz unten Abmelden.
private struct DrawerOverlay: View {
    @Environment(MailModel.self) private var model

    private func close() { withAnimation(.easeOut(duration: 0.2)) { model.drawerOpen = false } }

    var body: some View {
        GeometryReader { geo in
            let width = min(320, geo.size.width * 0.85)
            ZStack(alignment: .leading) {
                if model.drawerOpen {
                    Color.black.opacity(0.32).ignoresSafeArea().onTapGesture { close() }.transition(.opacity)
                        .accessibilityLabel("Menü schließen")
                    DrawerContent(close: close)
                        .frame(width: width)
                        .frame(maxHeight: .infinity)
                        .background(Theme.surfaceContainer.ignoresSafeArea())
                        .transition(.move(edge: .leading))
                        .gesture(DragGesture(minimumDistance: 20).onEnded { if $0.translation.width < -40 { close() } })
                } else if !model.selection.active {
                    // Wischen vom linken Rand öffnet das Menü.
                    Color.clear.frame(width: 18).frame(maxHeight: .infinity).contentShape(Rectangle())
                        .gesture(DragGesture(minimumDistance: 15).onEnded {
                            if $0.translation.width > 40 { withAnimation(.easeOut(duration: 0.2)) { model.drawerOpen = true } }
                        })
                }
            }
        }
    }
}

private struct DrawerContent: View {
    @Environment(MailModel.self) private var model
    let close: () -> Void

    private func symbol(_ role: String?) -> String {
        switch role {
        case "inbox": return "tray"
        case "drafts": return "doc"
        case "sent": return "paperplane"
        case "archive": return "archivebox"
        case "junk": return "exclamationmark.octagon"
        case "trash": return "trash"
        default: return "folder"
        }
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            VStack(alignment: .leading, spacing: 2) {
                Text("OpenMail").font(.title2.weight(.medium)).foregroundStyle(Theme.primary)
                Text(model.accountLabel).font(.footnote).foregroundStyle(Theme.onSurfaceVariant).lineLimit(1).truncationMode(.middle)
            }
            .padding(.horizontal, 28)
            .padding(.top, 20)
            .padding(.bottom, 12)
            ScrollView {
                VStack(spacing: 0) {
                    ForEach(model.boxes) { box in
                        DrawerItem(symbol: symbol(box.role), title: roleName(box), badge: box.unread > 0 ? "\(box.unread)" : nil,
                                   selected: box.id == model.currentBoxId, label: box.unread > 0 ? "\(roleName(box)), \(box.unread) ungelesen" : roleName(box)) {
                            Task { await model.selectBox(box) }
                        }
                    }
                    Divider().padding(.horizontal, 28).padding(.vertical, 8)
                    DrawerItem(symbol: "gearshape", title: "Einstellungen", badge: nil, selected: false, label: "Einstellungen") {
                        Task { await model.showSettings() }
                    }
                }
            }
            Divider().padding(.horizontal, 28)
            DrawerItem(symbol: "rectangle.portrait.and.arrow.right", title: "Abmelden", badge: nil, selected: false, label: "Abmelden") {
                model.logout()
            }
            .padding(.vertical, 8)
        }
        .foregroundStyle(Theme.onSurfaceVariant)
    }
}

private struct DrawerItem: View {
    let symbol: String
    let title: String
    let badge: String?
    let selected: Bool
    let label: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            HStack(spacing: 12) {
                Image(systemName: symbol).frame(width: 24)
                Text(title).font(.system(size: 15, weight: .medium)).frame(maxWidth: .infinity, alignment: .leading)
                if let badge { Text(badge).font(.system(size: 14, weight: .medium)) }
            }
            .padding(.leading, 16)
            .padding(.trailing, 24)
            .frame(minHeight: 52)
            .foregroundStyle(selected ? Theme.onSecondaryContainer : Theme.onSurfaceVariant)
            .background(selected ? Theme.secondaryContainer : Color.clear, in: Capsule())
            .contentShape(Capsule())
        }
        .padding(.horizontal, 12)
        .accessibilityLabel(label)
    }
}
