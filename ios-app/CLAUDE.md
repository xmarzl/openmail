# CLAUDE.md — ios-app

## Zweck
- Eigene Mail-App für iPhone und iPad. Spricht JMAP direkt gegen den Stalwart-Server. Swift, SwiftUI, ab iOS 17.
- Gleiche Funktionen, Texte und Farben wie die Android-App. Bedienung wie auf iOS üblich (Wischen, Zurück).
- Einstieg: `README.md`. Entscheidungen: `docs/adr-ios.md`. Sicherheit: `docs/sicherheit.md`. Verteilung: `docs/verteilung.md`.

## Aufbau
- `Kern/`: Swift-Paket `OpenMailKern` (nur Foundation). Protokoll und reine Logik, mit Tests. Dazu `OpenMailDemo`: Schein-Server mit Testdaten.
- `App/`: SwiftUI-App `OpenMail` (Bundle-ID `de.openmail.ios`). Projektdatei entsteht aus `App/project.yml` (XcodeGen) und wird nie eingecheckt.
- `tools/`: Simulator wählen, Bildschirmfotos.

## Regeln
- Keine echten Zugangsdaten, keine echten Serveradressen. Nur `example.test`.
- Anmeldung nur per OAuth (Device Flow). Kein Passwortfeld in der App.
- Tokens nur im Schlüsselbund (`KeychainStore`, `AfterFirstUnlockThisDeviceOnly`, nicht in iCloud). Nie in UserDefaults, Dateien oder Logs.
- Nur HTTPS. Keine Ausnahme von App Transport Security im `Info.plist`. Die App setzt immer `ServerPolicy(allowCleartext: false)`. Klartext zu Loopback gibt es nur in den Tests des Kerns.
- Kein `print`, kein `NSLog`, kein `os_log` mit Tokens, Adressen oder Mailinhalt. Fehlertexte nennen nur Statuscode oder Fehlerart.
- Keine eigene Kryptografie. Keine fremden Swift-Pakete ohne Begründung und Lizenzprüfung. Stand: keine.
- Der Kern folgt dem Kotlin-Kern (`../android-app/.../mail/`): gleiche Regeln, gleiche Fehlertexte, gleiche Testfälle. Ändert sich dort eine Regel, hier nachziehen, mit Test.
- Reine Logik gehört in den Kern mit Test. Zustand und Abläufe gehören in `MailModel`, nie in Ansichten.
- HTML-Ansicht ist die Vorgabe (Inhaber, 31.12.2026). HTML nur in `SafeHtmlView`: JavaScript aus, Inhaltsregel blockt jeden Abruf, CSP, keine Navigation. Diese Sperren nie lockern.
- Links öffnen nie direkt. Ein Tipp zeigt das volle Ziel (`LinkSheet`), erst „Öffnen“ verlässt die App. Nur http, https, mailto (`isAllowedLink`).
- Anhänge öffnet die App nie selbst. Sie gehen an das Teilen-Blatt des Systems.
- Systemmeldungen nennen nur die Anzahl neuer Mails.
- Der Demo-Schalter (`-demo`) steht in `#if DEBUG` und darf im Release-Build nie wirken.
- Die Abdeckung im App-Umschalter (`PrivacyCover`) nicht entfernen.
- Prüfen: `cd Kern && swift test` (geht auch unter Linux). App bauen und Bilder machen nur auf macOS oder im CI (`.github/workflows/ios.yml`).
- Ein fehlschlagender Test wird gefixt, nie abgeschwächt.
- Bundle-ID `de.openmail.ios` und der Name des Schlüsselbund-Eintrags nie ändern: sonst verlieren installierte Apps ihre Anmeldung.

## Offene Fragen
- Nachziehen aus Android (02.01.2027): Bilder in HTML-Mails (eingebettete sofort, fremde nach „Bilder laden“), Anhangliste ohne eingebettete Bilder, „Leeren“ für Papierkorb und Spam, Farbschema, Signatur vom Server (`Identity.textSignature`). Hier bisher nur der neue Speichertext.
- Kein echtes iPhone und kein echter Server geprüft. Liste in `docs/sicherheit.md`.
- Verteilung braucht das Apple Developer Program (Inhaber). Bis dahin gibt es kein installierbares Paket. Siehe `docs/verteilung.md`.
- Sofortige Meldung neuer Mails braucht Push (APNs) und einen Baustein am Server. Heute: Hintergrundabfrage, Zeitpunkt bestimmt iOS.
- Gemeinsamer Kern für alle Apps (Kotlin Multiplatform oder Rust mit UniFFI) statt drei Fassungen des Protokolls.
- DSA-Händlerstatus und App-Store-Fragen: `../apple-mail-bridge/docs/recherche/plattformen-verteilung.md`.
- Nicht enthalten wie bei Android: Suche, Offline-Cache, Anhänge beim Senden. Zusätzlich offen: Vorgaben für Serveradressen beim Bauen, iPad-Aufteilung in Spalten.
