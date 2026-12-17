# Recherche: Plattformen, Sprache/Framework, Verteilung und Updates
- Keine Rechtsberatung.
- Alle Quellen: abgerufen 2026-12-03, sofern nicht anders vermerkt.
- Apple-Doku-Seiten (developer.apple.com/documentation) lieferten per Abruf nur den Titel. Aussagen dazu stammen aus Forum- und Technote-Treffern oder sind als ungeprüft markiert.

## Kernaussagen
### iOS: lokale Bridge im Hintergrund
- Ein suspendierter iOS-App-Prozess führt keinen Code aus und nimmt keine Verbindungen auf einem Listening-Socket an. Quelle: https://developer.apple.com/library/prerelease/mac/technotes/tn2277/_index.html (Suchtreffer-Auszug, 2026-12-03)
- Loopback-Sockets sind nicht ausgenommen (Apple-Mailingliste, 2011). Quelle: https://lists.apple.com/archives/macnetworkprog/2011/Aug/msg00008.html
- Ein Background Task verlängert nur kurz (Sekunden bis wenige Minuten). Quelle: https://developer.apple.com/forums/thread/750136
- App Review Guideline 2.5.4: Multitasking-Apps dürfen Hintergrunddienste nur für den vorgesehenen Zweck nutzen. Quelle: https://developer.apple.com/app-store/review/guidelines/ (abgerufen 2026-12-03)
- Folgerung: Stille Audio-/VoIP-/Location-Tricks als Dauerlauf sind ein Ablehnungsgrund (2.5.4, 2.4.2).
- Mail.app erlaubt Server nur per Domainname, keine IP. Self-signed-Zertifikate werden in iOS 17/18 oft abgelehnt. Quelle: https://developer.apple.com/forums/thread/782365 und https://developer.apple.com/forums/thread/764665 (Suchtreffer-Auszug)
- Mail-Profile (`com.apple.mail.managed`) kennen als Auth nur EmailAuthNone, Password, CRAMMD5, NTLM, HTTPMD5. Kein Client-Zertifikat, kein OAuth. Quelle: https://github.com/apple/device-management/blob/release/mdm/profiles/com.apple.mail.managed.yaml (abgerufen 2026-12-03)
- Bewertung "iOS erlaubt keine lokale Bridge im Hintergrund wie am Desktop": bestätigt (Guideline 2.5.4, TN2277).
- Bewertung "Ohne IMAP funktioniert kein fremdes Mail-Programm auf dem iPhone": im Kern bestätigt. Ein lokaler Endpunkt scheidet aus, bleibt ein Endpunkt am Server (Folgerung).
- Folge (Folgerung): Auf iOS bleiben (a) eigene Mail-App mit eigenem Protokoll, (b) PWA/Webmail, (c) IMAP am Server mit App-Passwort. (c) erfüllt "kein Passwort im Mail-Programm" nicht.

### Android: Foreground Service als lokale Bridge
- Ab Android 14 muss jeder Foreground Service einen Typ im Manifest deklarieren. Quelle: https://developer.android.com/develop/background-work/services/fgs/service-types (abgerufen 2026-12-03)
- Typ `specialUse` deckt Fälle ohne anderen Typ. Freitext-Begründung im Manifest, Prüfung in der Play Console. Quelle: gleiche Seite.
- `dataSync` und `mediaProcessing` haben ab Android 15 ein 6-Stunden-Limit je 24 h. Für `specialUse` ist keines genannt. Quelle: https://developer.android.com/develop/background-work/services/fgs/timeout (Suchtreffer 2026-12-03)
- Ab Android 15 darf `dataSync` nicht aus einem BOOT_COMPLETED-Receiver starten.
- Play Console: Foreground-Service-Typen unter Policy > App content deklarieren, mit Beschreibung und Demo-Video. Quelle: https://support.google.com/googleplay/android-developer/answer/13392821 (Suchtreffer-Auszug)
- Folgerung: Lokale Bridge als `specialUse`-Service ist technisch möglich. Risiko ist die Play-Review. Auf Android kaum nötig, da eine eigene App direkt mit dem Server sprechen kann.
- Android Developer Verification: Durchsetzung ab 2026-09-30 in Brasilien, Indonesien, Singapur, Thailand, global 2027. Sideloading bleibt mit Warnung und per ADB möglich. Limited-Distribution-Konto: bis 20 Geräte. Quelle: https://android-developers.googleblog.com/2026/03/android-developer-verification-rolling-out-to-all-developers.html und https://developer.android.com/developer-verification/guides (Suchtreffer-Auszug)

### macOS
- Außerhalb des App Store: Signatur mit "Developer ID Application", Hardened Runtime, Notarisierung, Stapling. Quelle: https://developer.apple.com/documentation/security/notarizing-macos-software-before-distribution (abgerufen 2026-12-03, Seitenauszug dünn)
- Apple Developer Program: 99 USD pro Jahr. Quelle: https://developer.apple.com/programs/ (abgerufen 2026-12-03)
- Mac-App-Store-Regel 2.4.5(iii): Auto-Launch nur mit Zustimmung. Quelle: App Review Guidelines.
- Auto-Update: Sparkle 2 mit EdDSA-Signatur, Appcast über `SUFeedURL`. Privatschlüssel nicht auf den Update-Server. Quelle: https://sparkle-project.org/documentation/ (abgerufen 2026-12-03)

### Windows
- Azure Artifact Signing (früher Trusted Signing): ab 9,99 USD/Monat (Basic). Kein Hardware-Token, CI-tauglich, Identity Validation Pflicht. Quelle: https://learn.microsoft.com/en-us/windows/apps/package-and-deploy/smartscreen-reputation (abgerufen 2026-12-03)
- Quota Basic 5.000 Signaturen/Monat, Premium 100.000. Quelle: https://azure.microsoft.com/de-de/pricing/details/artifact-signing/ (Suchtreffer-Auszug)
- Abrechnung pauschal je SKU, kein Free/Trial. Quelle: https://learn.microsoft.com/en-us/azure/artifact-signing/faq (abgerufen 2026-12-03)
- Public Trust: Organisationen in USA, Kanada, EU, UK, Australien, Neuseeland, Japan, Südkorea, Singapur, Schweiz, Norwegen, Israel. Einzelpersonen nur USA oder Kanada. Quelle: https://learn.microsoft.com/en-us/azure/artifact-signing/quickstart (abgerufen 2026-12-03)
- Validierung dauert 1 bis 30 Werktage, 3 Upload-Versuche. Artifact Signing stellt keine EV-Zertifikate aus.
- EV-Zertifikate umgehen SmartScreen nicht mehr. Reputation baut sich über Downloads auf. Der Microsoft Store umgeht SmartScreen. Quelle: SmartScreen-Seite oben.
- OV/EV-Zertifikate: max. 460 Tage Laufzeit bei Ausstellung ab 2026-03-01. Quelle: https://cabforum.org/working-groups/code-signing/requirements/ (Suchtreffer 2026-12-03)

### App Store und Play Store
- Apple: 99 USD/Jahr. DSA: Trader-Status Pflicht, sonst Entfernung aus dem EU-Store seit 2025-02-17. Kontaktdaten werden auf der Produktseite angezeigt. Quelle: https://developer.apple.com/help/app-store-connect/manage-compliance-information/manage-eu-digital-services-act-compliance-information (Suchtreffer 2026-12-03)
- Google Play: einmalig 25 USD. Quelle: Google-Blog Developer Verification (Suchtreffer-Auszug).
- Google Play: persönliche Konten nach 2023-11-13 brauchen Closed Test mit mindestens 12 Testern über 14 Tage, dann "Apply for production". Quelle: https://support.google.com/googleplay/android-developer/answer/14151465 (abgerufen 2026-12-03)
- Google Play Trader-Erklärung: aktive Konten bis 2027-02-01, neue Konten sofort. Ab 2027-03-01 öffentlich: Kontakt, D-U-N-S, bei Individual-Tradern Telefon und Adresse. Quelle: https://support.google.com/googleplay/android-developer/answer/17594752 (abgerufen 2026-12-03)

### Sprache und Framework
- UniFFI (Rust): Bindings Kotlin, Swift, Python, Ruby. Drittanbieter u. a. Go, C#, Dart, JS. Lizenz MPL-2.0. Quelle: https://github.com/mozilla/uniffi-rs (abgerufen 2026-12-03)
- gomobile bind: erzeugt AAR und XCFramework. Braucht Android SDK/Xcode. Quelle: https://pkg.go.dev/golang.org/x/mobile/cmd/gomobile (abgerufen 2026-12-03)
- Compose Multiplatform für iOS ist stabil seit 1.8.0 (Mai 2025). Quelle: https://blog.jetbrains.com/kotlin/2025/05/compose-multiplatform-1-8-0-released-compose-multiplatform-for-ios-is-stable-and-production-ready/ (Suchtreffer 2026-12-03)
- Tauri 2.0 ist stabil seit Oktober 2024. Mobil nutzbar, nicht alle Desktop-Plugins gehen mobil. Quelle: https://v2.tauri.app/blog/tauri-20/ (Suchtreffer 2026-12-03)

Einschätzung für 1 Entwickler (keine Messung):
| Option | Einschätzung |
|---|---|
| Go | Kern gut (Single Binary), UI je Plattform extra |
| Rust + UniFFI | Meiste Wiederverwendung im Kern, höchste Lernkurve |
| Kotlin Multiplatform | Viel UI-Sharing, schwere JVM-Laufzeit am Server |
| Flutter | Ein UI-Code, Kern separat nötig |
| React Native | TypeScript-Kern, schwache Desktop-Story |
| Tauri 2 | Web-UI plus Rust-Kern, Mobil-Reife offen |

## Ungeprüft
- Network Extension als IMAP-Server für Mail.app: Apple-Doku nicht lesbar, nur Modellwissen.
- iOS-Aussagen aus Suchtreffer-Auszügen (TN2277, Foren): Primärseiten nicht selbst gelesen. Mailingliste ist von 2011.
- Foreground Service zeigt dauerhafte Notification: Allgemeinwissen, nicht in gelesenen Seiten geprüft.
- Play: Befreiung von Organisationskonten bei der 12-Tester-Regel: nur Sekundärquelle.
- Als Gewerbetreibender gilt man als Trader, Adresse und Telefon werden öffentlich, Postfach zulässig: Folgerung, Zulässigkeit je Store unklar.
- Sign in with Apple und Konto-Löschung für Mail-Client-Apps: nicht geprüft.
- macOS: Befehlsdetails Notarisierung Allgemeinwissen. SMAppService und `requiresApproval`: Apple-Doku nicht lesbar.
- Sparkle-Lizenz: auf Doku-Seite nicht genannt. Sparkle ohne App-Bundle (CLI/Daemon): Folgerung.
- Windows: Einzelunternehmen als "Organization" bei Artifact Signing: nicht belegt. Preise klassischer OV/EV-Zertifikate nicht recherchiert.
- Windows: Dienst-/Autostart-Weg und Update-Weg (WinSparkle, MSIX, Velopack, winget) nicht recherchiert.
- Preisfelder der Artifact-Signing-Preisseite waren leer.
- Go-Bewertung "Proton Bridge ist Go" und "Stalwart ist Rust": ungeprüft. Kotlin Wasm/JS beta: ungeprüft.
- Tauri-2-Mobil-Reife Ende 2026: keine 2026-Berichte gefunden.
- Hypothese "Kern in Rust oder Go, Web-UI in TypeScript, Mobil über Tauri 2 oder native Shells": ungeprüft, Entscheidung im ADR.
