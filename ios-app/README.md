# OpenMail für iOS

Mail-App für iPhone und iPad. Spricht JMAP gegen den Stalwart-Server aus `../mailserver/`. Swift, SwiftUI, ab iOS 17.
Gleiche Funktionen, Texte und Farben wie die Android-App.

Stand: 31.12.2026. Erste Fassung. Gebaut und im Simulator gestartet, auf keinem echten iPhone und gegen keinen echten Server geprüft. Nur Testdaten.

## Funktionen
- Anmeldung per OAuth Device Flow. Feld „Mailserver“, unter „Erweitert“ Anmeldeserver und Client-ID. Die App zeigt einen Code und öffnet die Anmeldeseite im Browser. Kein Postfach-Passwort auf dem Gerät.
- Tokens im iOS-Schlüsselbund, nur auf diesem Gerät, nicht in iCloud.
- Abmelden löscht die Tokens. Eine Gerätesperre am Server führt zurück zur Anmeldung.
- Startansicht ist der Posteingang des aktiven Kontos. Obere Leiste: Menü, Adresse des Kontos mit Pfeil (Kontoauswahl mit Ungelesen-Zahlen), Glocke mit Gesamtzahl, Aktualisieren.
- Seitliches Menü (Tippen oder Wischen vom linken Rand): Ordner mit Zähler, Einstellungen, unten Abmelden.
- Nachrichtenliste: Kreis mit Anfangsbuchstabe, ungelesen fett, Nachladen, Ziehen zum Aktualisieren. Wischen nach links löscht (mit „Rückgängig“, im Papierkorb endgültig). Langes Drücken startet die Mehrfachauswahl (alle auswählen, gelesen/ungelesen, löschen).
- Lesen: HTML-Ansicht als Vorgabe, gehärtet (kein JavaScript, kein Netz, keine Bilder aus dem Netz). Umschalter „Text-Ansicht“: Text neu umbrochen, Zitate eingerückt, lange Zitate eingeklappt, Links anklickbar.
- Links: Ein Tipp zeigt Host und volle Adresse. Erst „Öffnen“ verlässt die App. „Kopieren“ und „Abbrechen“. Nur http, https, mailto. `mailto:` öffnet das eigene Schreiben-Fenster.
- Anhänge: laden und an das Teilen-Blatt des Systems geben (Sichern, Vorschau, andere App). Die App öffnet sie nie selbst.
- Schreiben, Antworten, Allen antworten (nur Text).
- Glocke: „Neue Nachrichten“ über alle Konten. Tippen öffnet die Mail im richtigen Konto.
- Einstellungen: Benachrichtigungen, Speicher (belegt und Grenze), Info (Version, Hosts).
- Neue Mails: Hintergrundabfrage und lokale Meldung. Die Meldung nennt nur die Anzahl. **iOS bestimmt den Zeitpunkt, es kann Stunden dauern.** Sofort-Meldung bräuchte Push und einen Baustein am Server.
- Hell und dunkel nach System. Der Inhalt ist im App-Umschalter verdeckt.
- Nicht enthalten: Suche, Offline-Cache, Anhänge beim Senden, Push, Update-Suche (macht iOS), eigene Aufteilung für das iPad.

## Aufbau
```
Kern/                         Swift-Paket, nur Foundation
  Sources/OpenMailKern/
    ServerPolicy.swift        Adress-Regeln (nur HTTPS), Anmeldefelder prüfen
    OAuthClient.swift         Discovery, Registrierung, Device Flow, Refresh
    TokenSource.swift         Token-Erneuerung unter einer Sperre, Sperr-Signal, Ablage-Schnittstelle
    JmapClient.swift          JMAP-Aufrufe
    Http.swift                Netz-Schnittstelle, URLSession
    Model.swift, Format.swift Datentypen, Formatierung, Antwort-Entwurf
    MailText.swift            Mailtext aufbereiten, Links, erlaubte Ziele, HTML-Rahmen
    UiLogic.swift             Reine Oberflächenlogik (Ordner, Konten, Auswahl, Kreis, Datum, Speicher)
    NewMail.swift             Neue Mails erkennen, Text der Meldung
  Sources/OpenMailDemo/       Schein-Server mit Testdaten (example.test)
  Tests/OpenMailKernTests/    Unit-Tests
App/
  project.yml                 Projektbeschreibung für XcodeGen
  Sources/
    OpenMailApp.swift         Start, Wurzelansicht, Abdeckung, Meldungsleiste
    AppEnvironment.swift      Netz und Ablage: echt oder Demo
    MailModel.swift           Zustand und Abläufe
    KeychainStore.swift       Schlüsselbund
    AppSettings.swift         Schalter, Anmeldefelder, gemerkte Mail-IDs
    MailCheck.swift           Hintergrundabfrage, lokale Meldung
    Theme.swift               Farben, Kreis, Knöpfe
    LoginView.swift, HomeView.swift, ReadingView.swift, SafeHtmlView.swift,
    ComposeView.swift, SettingsView.swift
  Resources/Assets.xcassets   Symbol, Akzentfarbe, Startfarbe
tools/                        simulator.sh (Gerät wählen), bilder.sh (Bildschirmfotos)
docs/                         ADR, Sicherheit, Verteilung
```

## Bauen
Voraussetzung: macOS mit Xcode (im CI Xcode 26) und XcodeGen.

```
brew install xcodegen
cd ios-app/App
xcodegen generate          # erzeugt OpenMail.xcodeproj und Generated/Info.plist (beide ignoriert)
open OpenMail.xcodeproj    # oder:
xcodebuild -project OpenMail.xcodeproj -scheme OpenMail -configuration Debug \
  -destination "platform=iOS Simulator,id=$(../tools/simulator.sh)" CODE_SIGN_IDENTITY=- build
```
`CODE_SIGN_IDENTITY=-` ist die Ad-hoc-Signatur für den Simulator: ohne Zertifikat, ohne Konto. Ganz ohne Signatur (`CODE_SIGNING_ALLOWED=NO`) baut die App auch, aber der Simulator verweigert dann den Schlüsselbund.

Auf ein echtes iPhone geht es nur mit Signatur: in Xcode ein Team wählen. Mit kostenloser Apple-ID läuft die App 7 Tage. Alles Weitere: [`docs/verteilung.md`](docs/verteilung.md).

## Testen

### Kern
```
cd ios-app/Kern
swift test
```
Läuft auf macOS und unter Linux (Swift 6), ohne Netz. 155 Tests.
Abgedeckt: Adress-Regeln, Anmeldefelder, OAuth (Discovery, OpenID-Rückfall, fremder Issuer, Registrierung, Device Flow, Refresh, Sperre), Token-Erneuerung unter der Sperre, JMAP (Sitzung, Postfächer, Liste, Lesen, Markieren, Löschen, Senden, Anhang mit Größengrenze, 401-Wiederholung, Sammelaktionen, Rückgängig, Ungelesen je Konto, Speicher), Formatierung, Antwort-Entwurf, Oberflächenlogik, Mailtext (Umbruch, Zitate, Fußnoten, Links, erlaubte Ziele, Punycode, HTML-Rahmen), Neue-Mails-Erkennung, und der ganze Weg gegen den Schein-Server.
Die Fälle stammen aus den Kotlin-Tests der Android-App.

### Demo-Modus
Ein Debug-Build startet mit dem Argument `-demo` gegen einen eingebauten Schein-Server: Testdaten, kein Netz, kein Schlüsselbund.
`-demoScreen <name>` öffnet direkt eine Ansicht: `anmeldung`, `code`, `menue`, `konten`, `auswahl`, `lesen-html`, `lesen-text`, `lesen-zitat`, `link`, `lesen-anhang`, `schreiben`, `neu`, `neue`, `einstellungen`, `geloescht`.
`schluesselbund` ist ein Selbsttest: Er speichert, liest und löscht einen eigenen Eintrag mit erfundenen Werten und zeigt das Ergebnis.

```
xcrun simctl launch booted de.openmail.ios -demo -demoScreen lesen-html
```
Im Release-Build wirkt der Schalter nicht.

### Bildschirmfotos
```
cd ios-app
tools/bilder.sh "$(tools/simulator.sh)" <Pfad zu OpenMail.app> build/bilder
```
Der CI-Lauf (`.github/workflows/ios.yml`) macht das bei jedem Push und legt die Bilder als Artefakt `bilder-iOS` ab.

## Stand der Prüfung
| Was | Stand |
|---|---|
| Tests des Kerns (155) | Geprüft: Linux (Swift 6.0) und CI auf macOS 26 (Swift 6.3) |
| App baut für den Simulator (Debug und Release) | Geprüft im CI (Xcode 26.6, iPhone 17, iOS 26.5) |
| Ansichten im Simulator, Demo-Modus | Geprüft: 20 Bildschirmfotos aus dem CI angesehen (hell, drei dunkel). Kein Absturz |
| Bedienung mit dem Finger (Wischen, langes Drücken, Blätter) | Ungeprüft |
| Echtes iPhone | Ungeprüft (Gerät) |
| Anmeldung und Mail gegen Stalwart über HTTPS | Ungeprüft |
| Schlüsselbund | Im Simulator: Selbsttest bestanden (speichern, lesen, löschen). Ungeprüft (Gerät). Die Anmeldung selbst lief nie darüber |
| Ältere Systeme (iOS 17, 18) | Ungeprüft. Der CI-Lauf nutzt nur den neuesten Simulator |
| Hintergrundabfrage und Benachrichtigung | Ungeprüft (Gerät). Nie gelaufen |
| HTML-Ansicht lädt nichts aus dem Netz | Im Code vierfach gesperrt, aber nicht mit einem Zähl-Server gemessen |
| Signatur, TestFlight | Nicht vorhanden |

Einzelheiten und Belege: [`docs/sicherheit.md`](docs/sicherheit.md).

## Entscheidungen
[`docs/adr-ios.md`](docs/adr-ios.md): warum Swift, warum ein eigener Kern, Schlüsselbund, HTML-Ansicht, Hintergrundabfrage, Demo-Modus.
