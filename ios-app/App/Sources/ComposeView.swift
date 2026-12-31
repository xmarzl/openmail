import SwiftUI
import OpenMailKern

/// Schreiben, Antworten, Allen antworten. Nur Text, keine Anhänge.
struct ComposeView: View {
    @Environment(MailModel.self) private var model

    private func field(_ get: @escaping (ComposeState) -> String, _ set: @escaping (inout ComposeState, String) -> Void) -> Binding<String> {
        Binding(get: { model.compose.map(get) ?? "" }, set: { value in
            guard var c = model.compose else { return }
            set(&c, value)
            model.compose = c
        })
    }

    var body: some View {
        let sending = model.compose?.sending ?? false
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 0) {
                    ComposeLine(label: "An", text: field({ $0.to }, { $0.to = $1 }), keyboard: .emailAddress)
                    ComposeLine(label: "Cc", text: field({ $0.cc }, { $0.cc = $1 }), keyboard: .emailAddress)
                    ComposeLine(label: "Betreff", text: field({ $0.subject }, { $0.subject = $1 }), capitalize: true)
                    if let error = model.compose?.error {
                        Text(error).foregroundStyle(Theme.error).padding(.horizontal, 16).padding(.top, 12)
                    }
                    TextEditor(text: field({ $0.body }, { $0.body = $1 }))
                        .font(.system(size: 16))
                        .scrollContentBackground(.hidden)
                        .frame(minHeight: 320)
                        .padding(.horizontal, 12)
                        .padding(.top, 8)
                        .accessibilityLabel("Nachricht")
                }
            }
            .background(Theme.surface)
            .foregroundStyle(Theme.onSurface)
            .disabled(sending)
            .navigationTitle(model.compose?.title ?? "Neue Nachricht")
            .navigationBarTitleDisplayMode(.inline)
            .toolbarBackground(Theme.surface, for: .navigationBar)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Abbrechen") { model.compose = nil }
                }
                ToolbarItem(placement: .confirmationAction) {
                    if sending {
                        ProgressView()
                    } else {
                        Button { Task { await model.send() } } label: {
                            Label("Senden", systemImage: "paperplane.fill").labelStyle(.titleAndIcon)
                        }
                        .fontWeight(.semibold)
                    }
                }
            }
        }
        .interactiveDismissDisabled(sending)
    }
}

private struct ComposeLine: View {
    let label: String
    @Binding var text: String
    var keyboard: UIKeyboardType = .default
    var capitalize = false

    var body: some View {
        VStack(spacing: 0) {
            HStack(spacing: 8) {
                Text(label).foregroundStyle(Theme.onSurfaceVariant).frame(width: 64, alignment: .leading)
                TextField("", text: $text)
                    .keyboardType(keyboard)
                    .textInputAutocapitalization(capitalize ? .sentences : .never)
                    .autocorrectionDisabled(!capitalize)
                    .accessibilityLabel(label)
            }
            .padding(.horizontal, 16)
            .frame(minHeight: 52)
            Rectangle().fill(Theme.outlineVariant).frame(height: 1)
        }
    }
}
