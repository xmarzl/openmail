import SwiftUI
import OpenMailKern

/// Eingabefeld mit Rahmen und Beschriftung, angelehnt an `OutlinedTextField` der Android-App.
struct OutlinedField: View {
    let label: String
    var placeholder = ""
    var hint: String?
    @Binding var text: String
    var keyboard: UIKeyboardType = .default

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(label).font(.caption).foregroundStyle(Theme.onSurfaceVariant)
            TextField(placeholder, text: $text)
                .keyboardType(keyboard)
                .textInputAutocapitalization(.never)
                .autocorrectionDisabled()
                .padding(.horizontal, 14)
                .frame(minHeight: 52)
                .overlay(RoundedRectangle(cornerRadius: 6).stroke(Theme.outline, lineWidth: 1))
            if let hint {
                Text(hint).font(.caption).foregroundStyle(Theme.onSurfaceVariant)
            }
        }
    }
}

struct LoginView: View {
    @Environment(MailModel.self) private var model
    @State private var advanced = false

    var body: some View {
        @Bindable var model = model
        ScrollView {
            VStack(alignment: .leading, spacing: 16) {
                Text("OpenMail").font(.largeTitle.weight(.regular)).foregroundStyle(Theme.primary)
                Text("Anmeldung über Ihren Mail-Server. Es wird kein Postfach-Passwort auf dem Gerät gespeichert.")
                    .foregroundStyle(Theme.onSurfaceVariant)
                if let notice = model.login.notice {
                    Text(notice)
                        .padding(12)
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .foregroundStyle(Theme.onSecondaryContainer)
                        .background(Theme.secondaryContainer, in: RoundedRectangle(cornerRadius: 12))
                }
                if let code = model.login.code {
                    Text("Bestätigen Sie die Anmeldung im Browser mit diesem Code:")
                    Text(code.userCode)
                        .font(.system(size: 34, weight: .bold, design: .monospaced))
                        .kerning(2)
                        .minimumScaleFactor(0.5)
                        .lineLimit(1)
                        .textSelection(.enabled)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 20)
                        .padding(.horizontal, 12)
                        .foregroundStyle(Theme.onSecondaryContainer)
                        .background(Theme.secondaryContainer, in: RoundedRectangle(cornerRadius: 16))
                    Button("Anmeldeseite öffnen") { model.openVerification() }
                        .buttonStyle(FilledButtonStyle())
                    HStack(spacing: 12) {
                        ProgressView()
                        Text("Warte auf Bestätigung ...").foregroundStyle(Theme.onSurfaceVariant)
                    }
                    Button("Abbrechen") { model.cancelLogin() }
                        .buttonStyle(OutlinedButtonStyle())
                } else {
                    OutlinedField(label: "Mailserver", placeholder: "mail.example.com", text: $model.login.server, keyboard: .URL)
                        .disabled(model.login.busy)
                    DisclosureGroup("Erweitert", isExpanded: $advanced) {
                        VStack(alignment: .leading, spacing: 16) {
                            OutlinedField(label: "Anmeldeserver", placeholder: "auth.example.com", hint: "Leer lassen, wenn der Mailserver selbst anmeldet.",
                                          text: $model.login.issuer, keyboard: .URL)
                            OutlinedField(label: "Client-ID", hint: "Leer lassen für automatische Registrierung.", text: $model.login.clientId)
                        }
                        .padding(.top, 12)
                        .disabled(model.login.busy)
                    }
                    .tint(Theme.primary)
                    Button("Anmelden") { model.startLogin() }
                        .buttonStyle(FilledButtonStyle())
                        .disabled(model.login.busy || model.login.server.trimmingCharacters(in: .whitespaces).isEmpty)
                    if model.login.busy {
                        ProgressView().frame(maxWidth: .infinity)
                    }
                }
                if let error = model.login.error {
                    Text(error).foregroundStyle(Theme.error)
                }
                Divider().padding(.top, 8)
                Text("Version \(model.appVersion)").font(.footnote).foregroundStyle(Theme.onSurfaceVariant)
            }
            .padding(24)
            .frame(maxWidth: 560)
            .frame(maxWidth: .infinity)
        }
        .foregroundStyle(Theme.onSurface)
        .background(Theme.surface)
        .onAppear {
            // Ein gespeicherter Anmeldeserver oder eine Client-ID soll sichtbar sein.
            if !model.login.issuer.isEmpty || !model.login.clientId.isEmpty { advanced = true }
        }
    }
}
