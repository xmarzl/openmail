import SwiftUI
import OpenMailKern

/// Einstellungen in Abschnitten: Benachrichtigungen, Speicher, Info.
struct SettingsView: View {
    @Environment(MailModel.self) private var model

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                SectionTitle("Benachrichtigungen")
                Toggle(isOn: Binding(get: { model.notificationsEnabled }, set: { on in Task { await model.toggleNotifications(on) } })) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Benachrichtigungen bei neuen Nachrichten")
                        Text("Die App prüft im Hintergrund. Wann, bestimmt iOS. Kein Push-Dienst. Die Meldung nennt nur die Anzahl.")
                            .font(.system(size: 13)).foregroundStyle(Theme.onSurfaceVariant)
                    }
                }
                .tint(Theme.primary)
                if model.notificationsDenied {
                    Text("Benachrichtigungen sind für OpenMail nicht erlaubt. Erlauben unter Einstellungen, OpenMail, Mitteilungen.")
                        .font(.system(size: 13)).foregroundStyle(Theme.error)
                    Button("iOS-Einstellungen öffnen") { model.openSystemSettings() }
                        .buttonStyle(OutlinedButtonStyle())
                }
                Button("Jetzt auf neue Nachrichten prüfen") { Task { await model.checkNow() } }
                    .buttonStyle(OutlinedButtonStyle())
                    .disabled(!model.notificationsEnabled)
                    .opacity(model.notificationsEnabled ? 1 : 0.5)

                Divider().padding(.vertical, 8)
                SectionTitle("Speicher")
                if let q = model.quota {
                    if let fraction = q.fraction {
                        ProgressView(value: fraction).tint(q.critical ? Theme.error : Theme.primary)
                        HStack {
                            Text(q.text)
                            Spacer()
                            if let percent = q.percent { Text("\(percent) %").foregroundStyle(q.critical ? Theme.error : Theme.onSurfaceVariant) }
                        }
                        .font(.system(size: 14))
                    } else {
                        Text(q.text.hasPrefix("Speicherplatz") ? q.text : "Speicherplatz: \(q.text)").font(.system(size: 14))
                    }
                } else {
                    Text("Speicherplatz: unbekannt").font(.system(size: 14)).foregroundStyle(Theme.onSurfaceVariant)
                }

                Divider().padding(.vertical, 8)
                SectionTitle("Info")
                Text("Version \(model.appVersion)")
                Text("Mailserver: \(model.mailHost)")
                Text("Anmeldeserver: \(model.issuerHost)")
                Text("Updates kommen über TestFlight oder den App Store. iOS installiert sie selbst. Die App kann sich nicht selbst aktualisieren.")
                    .font(.system(size: 13)).foregroundStyle(Theme.onSurfaceVariant)
            }
            .padding(16)
            .frame(maxWidth: 640, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
        .foregroundStyle(Theme.onSurface)
        .background(Theme.surface)
        .navigationTitle("Einstellungen")
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(Theme.surface, for: .navigationBar)
    }
}

private struct SectionTitle: View {
    let text: String
    init(_ text: String) { self.text = text }

    var body: some View {
        Text(text).font(.system(size: 14, weight: .semibold)).foregroundStyle(Theme.primary)
    }
}

/// „Neue Nachrichten“: ungelesene Mails über alle Konten. Tippen öffnet die Mail im richtigen Konto.
struct UnreadView: View {
    @Environment(MailModel.self) private var model

    var body: some View {
        ScrollView {
            LazyVStack(spacing: 0) {
                if model.unreadLoading && model.unreadMails.isEmpty {
                    ProgressView().padding(.top, 64)
                } else if model.unreadMails.isEmpty {
                    EmptyHint(text: "Keine ungelesenen Nachrichten")
                }
                ForEach(model.unreadMails) { item in
                    Button { Task { await model.openUnread(item) } } label: {
                        MessageRow(mail: item.mail, account: model.accounts.count > 1 ? item.accountName : nil)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }
            }
        }
        .background(Theme.surface)
        .navigationTitle("Neue Nachrichten")
        .navigationBarTitleDisplayMode(.inline)
        .toolbarBackground(Theme.surface, for: .navigationBar)
    }
}
