import Foundation
import OpenMailKern
import OpenMailDemo

/// Alles, was die App von außen braucht: Netz, Ablage der Anmeldung, Einstellungen.
/// Im Normalfall echt (URLSession, Schlüsselbund). Im Demo-Modus ein Schein-Server im Arbeitsspeicher.
struct AppEnvironment: @unchecked Sendable {
    let http: HTTPTransport
    let store: SecretStore
    let settings: AppSettings
    let notified: NotifiedStore
    /// Auf dem Gerät gilt immer: nur HTTPS. Es gibt keine Klartext-Ausnahme, auch nicht im Debug-Build.
    let policy = ServerPolicy(allowCleartext: false)
    var isDemo = false
    /// Nur Demo-Modus: Ansicht, die nach dem Start direkt gezeigt wird (für Bildschirmfotos).
    var demoScreen: String?

    static func make() -> AppEnvironment {
        #if DEBUG
        // Der Demo-Schalter wirkt nur im Debug-Build. Im Release-Build ist dieser Zweig nicht enthalten.
        let args = ProcessInfo.processInfo.arguments
        if args.contains("-demo") {
            return demo(screen: args.firstIndex(of: "-demoScreen").flatMap { $0 + 1 < args.count ? args[$0 + 1] : nil })
        }
        #endif
        return AppEnvironment(http: URLSessionTransport(), store: KeychainStore(), settings: AppSettings(), notified: DefaultsNotifiedStore())
    }

    #if DEBUG
    /// Schein-Server mit Testdaten (`example.test`). Kein Netz, kein Schlüsselbund, eigene flüchtige Einstellungen.
    private static func demo(screen: String?) -> AppEnvironment {
        let server = DemoServer.withSampleData()
        let loggedOut = screen == "anmeldung" || screen == "code" || screen == "schluesselbund"
        if screen == "code" { server.pendingPolls = -1 }
        let suite = "de.openmail.ios.demo"
        UserDefaults.standard.removePersistentDomain(forName: suite)
        let defaults = UserDefaults(suiteName: suite) ?? .standard
        return AppEnvironment(http: server, store: MemorySecretStore(loggedOut ? nil : server.issueSession()),
                              settings: AppSettings(defaults: defaults), notified: MemoryNotifiedStore(), isDemo: true, demoScreen: screen)
    }
    #endif
}
