import SwiftUI
import OpenMailKern

@main
@MainActor
struct OpenMailApp: App {
    private static let env = AppEnvironment.make()
    @State private var model = MailModel(env: OpenMailApp.env)

    var body: some Scene {
        WindowGroup {
            RootView()
                .environment(model)
                .tint(Theme.primary)
        }
        // iOS weckt die App, wann es will. Jeder Lauf bittet um den nächsten.
        .backgroundTask(.appRefresh(MailCheck.taskId)) {
            let env = await OpenMailApp.env
            guard !env.isDemo, env.settings.notificationsEnabled else { return }
            MailCheck.schedule()
            await MailCheck.run(env)
        }
    }
}

@MainActor
struct RootView: View {
    @Environment(MailModel.self) private var model
    @Environment(\.scenePhase) private var phase

    var body: some View {
        @Bindable var model = model
        ZStack {
            Theme.surface.ignoresSafeArea()
            if model.loggedIn {
                NavigationStack(path: $model.path) {
                    HomeView()
                        .navigationDestination(for: Route.self) { route in
                            switch route {
                            case .reading: ReadingView()
                            case .settings: SettingsView()
                            case .unread: UnreadView()
                            }
                        }
                }
            } else {
                LoginView()
            }
            if let snack = model.snack {
                SnackbarView(snack: snack)
                    .frame(maxHeight: .infinity, alignment: .bottom)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                    .zIndex(2)
            }
            // Gegenstück zu FLAG_SECURE, so weit iOS es erlaubt: Sobald die App nicht mehr aktiv ist
            // (App-Umschalter, Sperre), liegt eine Abdeckung über dem Inhalt. Die Vorschau zeigt dann keine Mail.
            if phase != .active {
                PrivacyCover().zIndex(3)
            }
        }
        .animation(.easeOut(duration: 0.2), value: model.snack)
        .sheet(item: $model.compose) { _ in
            ComposeView().environment(model).tint(Theme.primary)
        }
        .sheet(item: $model.sharedFile) { file in
            ActivityView(url: file.url)
        }
        .task { await model.start() }
    }
}

/// Abdeckung für die Vorschau im App-Umschalter.
struct PrivacyCover: View {
    var body: some View {
        ZStack {
            Theme.surface.ignoresSafeArea()
            VStack(spacing: 12) {
                Image(systemName: "envelope.fill").font(.system(size: 48)).foregroundStyle(Theme.primary)
                Text("OpenMail").font(.title.weight(.semibold)).foregroundStyle(Theme.primary)
            }
        }
        .accessibilityHidden(true)
    }
}

/// Meldung am unteren Rand, bei gelöschten Mails mit „Rückgängig“.
struct SnackbarView: View {
    @Environment(MailModel.self) private var model
    let snack: Snack

    var body: some View {
        HStack(spacing: 12) {
            Text(snack.text).foregroundStyle(Theme.inverseOnSurface).frame(maxWidth: .infinity, alignment: .leading)
            if snack.undo {
                Button("Rückgängig") { Task { await model.undoDelete() } }
                    .font(.body.weight(.semibold))
                    .foregroundStyle(Theme.inversePrimary)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 14)
        .background(Theme.inverseSurface, in: RoundedRectangle(cornerRadius: 8))
        .shadow(color: .black.opacity(0.25), radius: 6, y: 3)
        .padding(.horizontal, 16)
        .padding(.bottom, 12)
        .onTapGesture { if !snack.undo { model.dismissSnack() } }
    }
}

/// Teilen-Blatt des Systems für einen geladenen Anhang. Die App öffnet Anhänge nie selbst.
struct ActivityView: UIViewControllerRepresentable {
    let url: URL

    func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [url], applicationActivities: nil)
    }

    func updateUIViewController(_ controller: UIActivityViewController, context: Context) {}
}
