# Sicherheits-Prüfliste iOS-App

Stand: 31.12.2026. Ergebnis je Punkt mit Beleg. „Geprüft“ heißt: gesehen oder getestet, nicht angenommen.

Womit geprüft wurde:
- **Test**: Unit-Tests des Kerns (`swift test`), hier unter Linux und im CI auf macOS.
- **Code**: im Quelltext gelesen, vom Compiler im CI übersetzt.
- **Simulator**: im CI im iOS-Simulator gestartet und auf dem Bildschirmfoto gesehen. Nur Demo-Modus mit Schein-Server.
- **Ungeprüft (Gerät)**: braucht ein echtes iPhone oder einen echten Server. Es gab keins von beiden.

| # | Punkt | Ergebnis | Beleg |
|---|---|---|---|
| 1 | Nur HTTPS | Geprüft (Test, Code), Ungeprüft (Gerät) | Die App setzt fest `ServerPolicy(allowCleartext: false)` (`AppEnvironment`). `ServerPolicyTests`: http abgelehnt, auch zu Loopback. Das erzeugte `Info.plist` hat keinen Eintrag `NSAppTransportSecurity`, also gilt die Sperre des Systems. Ungeprüft: Verbindung zu einem echten Server. |
| 2 | Zertifikatsprüfung | Geprüft (Code) | `URLSession` mit Systemvertrauen. Kein Delegat für Vertrauensfragen, kein Pinning. |
| 3 | Adressen aus Serverantworten werden geprüft | Geprüft (Test) | `adopt()` für Discovery, JMAP-Sitzung, Download-Adresse und die Anmeldeseite. Tests: Klartext, Zugangsdaten und Unlesbares abgelehnt. Fremder `issuer` abgelehnt. |
| 4 | Weiterleitungen | Geprüft (Code) | `URLSessionTransport` folgt nur zum selben Ursprung. Das Bearer-Token geht nie an einen anderen Host. Ohne Test (braucht einen echten HTTP-Server). |
| 5 | Kein Postfach-Passwort in der App | Geprüft (Code, Simulator) | Kein Passwortfeld. Anmeldung nur über Code und Browser. Bilder 01 und 02. |
| 6 | Tokens nur im Schlüsselbund | Geprüft (Code, Simulator), Ungeprüft (Gerät) | `KeychainStore`: `AfterFirstUnlockThisDeviceOnly`, nicht synchronisiert. UserDefaults enthalten nur Schalter, Anmeldefelder und Mail-IDs. Simulator (CI, 31.12.): Der Debug-Selbsttest speichert, liest und löscht einen eigenen Eintrag mit erfundenen Werten, Systemcode 0 (Bild 17). Im ganz unsignierten Bau schlug das Schreiben fehl. Darum baut der CI-Lauf den Simulator-Bau mit Ad-hoc-Signatur. Scheitert das Speichern bei der Anmeldung, bricht die App mit Meldung ab. Ungeprüft: echtes Gerät, Verhalten nach Neustart und bei gesperrtem Gerät. Die Anmeldung selbst lief nie über den Schlüsselbund (der Demo-Modus nutzt den Arbeitsspeicher). |
| 7 | Abmelden und Sperre löschen die Tokens | Geprüft (Test, Code), Ungeprüft (Gerät) | Test: abgelehntes Refresh-Token leert die Ablage und meldet die Sperre. Test gegen den Schein-Server: gesperrt führt zu `SessionRevokedError`, Ablage leer. `endSession` leert Ablage, Anhänge, gemerkte IDs und Meldungen. Ungeprüft: gegen Stalwart, und mit dem echten Schlüsselbund. |
| 8 | Refresh-Token-Rotation | Geprüft (Test) | Erneuern unter prozessweiter Sperre. Tests: 2 und 20 gleichzeitige Aufrufe und zwei Instanzen senden das Refresh-Token einmal. Neues Refresh-Token wird sofort gesichert. Serverfehler (5xx) löscht nichts. |
| 9 | Tokens nicht in Texten | Geprüft (Test) | `Tokens`, `DeviceCode`, `StoredSession`: Beschreibung, Debug-Text und `dump` maskiert. |
| 10 | Keine Logs mit Tokens oder Mailinhalt | Geprüft (Code) | Suche in `Kern/Sources` und `App/Sources`: kein `print`, `NSLog`, `os_log`, `Logger`, `debugPrint`. Fehlertexte enthalten nur Statuscode oder Fehlernummer. |
| 11 | HTML-Mail: kein JavaScript, kein Netz | Geprüft (Code, Simulator), Ungeprüft (Gerät) | `SafeHtmlView`: JavaScript aus, Inhaltsregel blockt alles außer `data:`, CSP, flüchtiger Datenspeicher. Test: Die Richtlinie steht vor dem Inhalt, kein `script-src`. Simulator: Mail mit `<script>`, `<style>` und Zählpixel wird angezeigt (Bild 07). **Nicht** gemessen: ob wirklich kein Abruf das Gerät verlässt. Der Zähl-Server-Versuch von Android (Punkt 14 dort) fehlt hier. |
| 12 | Links nur nach Anzeige des Ziels | Geprüft (Test, Code, Simulator) | Text: `openURL` ist umgeleitet auf `askLink`. HTML: jede Navigation wird abgebrochen, nur ein Tipp wird gemeldet. `isAllowedLink`: nur http, https, mailto (Tests mit `javascript:`, `file:`, `tel:`, Steuerzeichen, Überlänge). Geprüft beim Antippen und noch einmal vor dem Öffnen. Die Karte zeigt Host (Punycode, Angaben vor `@` zählen nicht) und volle Adresse (Bild 10). Ungeprüft: Bedienung mit dem Finger. |
| 13 | Keine Link-Vorschau, keine Datenerkennung | Geprüft (Code), Ungeprüft (Gerät) | `allowsLinkPreview = false`, `dataDetectorTypes = []`, Kontextmenü aus. Sonst würde langes Drücken die Seite laden. |
| 14 | `mailto:` bleibt in der App | Geprüft (Test, Code) | `mailtoAddresses` nimmt nur Adressen, nie Betreff oder Text. Das Schreiben-Fenster öffnet erst nach Bestätigung. |
| 15 | Anhänge | Geprüft (Test, Code), Ungeprüft (Gerät) | Die App öffnet nie selbst. Sie lädt in den Cache (`anhaenge/`, Dateischutz „vollständig“) und zeigt das Teilen-Blatt. Name bereinigt (`safeFileName`, Test). Größe auf 50 MB begrenzt (Test). Abmelden leert den Ordner. Ungeprüft: Teilen-Blatt auf einem Gerät. |
| 16 | Vorschau im App-Umschalter | Geprüft (Code), Ungeprüft (Gerät) | Sobald die Szene nicht aktiv ist, liegt `PrivacyCover` über dem Inhalt. Grenze: iOS kann Bildschirmfotos und Bildschirmaufnahmen nicht verbieten. Android (`FLAG_SECURE`) kann das. Auf keinem Gerät angesehen. |
| 17 | Systemmeldung ohne Inhalt | Geprüft (Test, Code), Ungeprüft (Gerät) | Titel „OpenMail“, Text „Neue Nachricht“ oder „n neue Nachrichten“. Kein Absender, kein Betreff. Gemerkt werden nur Mail-IDs (höchstens 200 je Konto, Test). |
| 18 | Benachrichtigungs-Erlaubnis nur auf Nachfrage | Geprüft (Code), Ungeprüft (Gerät) | Die App fragt erst, wenn der Nutzer den Schalter einschaltet. Bei Ablehnung bleibt der Schalter aus, ein Hinweis nennt den Weg in die Einstellungen. |
| 19 | Hintergrundabfrage | Geprüft (Code), Ungeprüft (Gerät) | Läuft nur bei eingeschaltetem Schalter und gespeicherter Anmeldung. Sperre beendet den Zeitplan. Erste Prüfung meldet keine Altlasten (Test). **Nie gelaufen:** ob und wann iOS die App weckt. |
| 20 | Löschen, Rückgängig, Kontowechsel | Geprüft (Test, Code, Simulator) | „Rückgängig“ gilt nur im Konto des Löschens. Im Papierkorb endgültig, ohne „Rückgängig“. Tests für `trashOrDestroy`, `restore`, `reinsertRows`. Bild 15 zeigt die Meldung. |
| 21 | Demo-Schalter nicht im Release | Geprüft (Code, CI) | Der Zweig steht in `#if DEBUG`. Der Release-Bau für den Simulator läuft im CI durch. Nicht geprüft: Start des Release-Baus mit `-demo`. |
| 22 | Keine echten Adressen, keine Geheimnisse im Repo | Geprüft | Nur `example.test`, `example.com` als Platzhalter und Loopback. `.gitignore` deckt Profile, Zertifikate und Schlüssel (`*.p12`, `*.p8`, `*.mobileprovision`). |
| 23 | Abhängigkeiten | Geprüft | Keine fremden Swift-Pakete. Nur Foundation, SwiftUI, WebKit, Security, BackgroundTasks, UserNotifications. XcodeGen (MIT) ist nur Werkzeug im Bau. |
| 24 | Paket signiert | Nicht vorhanden | Kein Apple-Konto, kein Zertifikat. Es gibt kein installierbares Paket. Siehe `verteilung.md`. |

## Offene Punkte
- Erster Start auf einem echten iPhone: Punkte 1, 6, 7, 13, 15 bis 19 nachholen.
- Abstürze: Ein Absturz im Demo-Sprung „schreiben“ fiel erst im Simulator auf (gleichzeitiges Lesen und Schreiben eines Werts, behoben). Solche Fehler findet kein Unit-Test des Kerns. Das Bilder-Skript meldet jetzt eine abgestürzte Ansicht als Fehler.
- Anmeldung gegen den eigenen Stalwart-Server über HTTPS. Gegen Stalwart ist der Swift-Kern nie gelaufen, nur gegen den Schein-Server.
- Zähl-Server-Versuch für die HTML-Ansicht (Punkt 11): Mail mit Bild, Stylesheet, iframe und Skript auf einen eigenen Zähler, Treffer müssen 0 sein.
- Schlüsselbund nach Neuinstallation: alte Anmeldung beim ersten Start löschen (ADR Entscheidung 5).
- Bildschirmaufnahme erkennen und den Inhalt dann verdecken (`UIScreen.isCaptured`). Heute nicht gebaut.
- Kein Test bedient die Oberfläche. Die Bilder entstehen über direkte Sprünge im Demo-Modus.
