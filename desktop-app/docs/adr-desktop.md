# ADR: Desktop-App für macOS und Windows

Stand: 30.12.2026. Entscheidungen der Desktop-Session. Der Inhaber kann jede ändern.

## Entscheidung 1: Ein Quelltext für beide Systeme, Compose Multiplatform

- Gewählt: Kotlin mit Compose Multiplatform für Desktop (JetBrains), Version 1.8.2, Kotlin 2.2.0 wie die Android-App.
- Verworfen: zwei native Programme (SwiftUI und WinUI), Tauri mit Web-Oberfläche und Rust-Kern, Electron.

Gründe:
- Vorgabe des Inhabers: gleiches Design wie die Android-App, macOS und Windows gleichzeitig.
- Die Android-App ist in Jetpack Compose geschrieben. Compose Multiplatform nutzt dieselben Bausteine (Material 3). Das Aussehen stimmt dadurch ohne Nachbau überein.
- Der Protokoll-Kern der Android-App (JMAP, OAuth, Token-Erneuerung) ist reines Kotlin und läuft unverändert auf dem Rechner. Seine 156 Tests laufen hier mit.
- Zwei native Programme hieße: Oberfläche und Protokoll je zweimal neu, also vier Stellen für jede Sicherheitskorrektur.

Folgen:
- Die App bringt eine eigene Java-Laufzeit mit (Programmordner etwa 140 MB). Der Nutzer muss kein Java installieren.
- Abweichung von E5 (Rust als Sprache des Kerns): Der Rust-Kern aus `apple-mail-bridge/kern` wird hier nicht benutzt, wie schon bei Android (dortiges ADR, Entscheidung 1). Der Rust-Kern bleibt der Kern der Bridges.
- Die Roadmap schätzte M9 und M10 auf je 30 bis 45 Arbeitstage. Durch den gemeinsamen Quelltext fällt der Aufwand nur einmal an.

## Entscheidung 2: Kern wird aus der Android-App geholt, nicht kopiert

- `build.gradle.kts` holt beim Bauen zwölf Dateien aus `../android-app/app/src/main/kotlin/de/openmail/mail/` und die zugehörigen Tests.
- Im Repo gibt es dadurch jede Protokoll-Datei nur einmal.

Folgen:
- Die Desktop-App baut nur im Monorepo, nicht allein.
- Wer in einer Kern-Datei einen Android-Import ergänzt, bricht den Desktop-Bau. Das ist gewollt und fällt im CI-Lauf auf.
- Nicht geteilt sind `MailViewModel` (Android) und `MailController` (Desktop). Sie sind sich sehr ähnlich. Ein gemeinsames Modul ist offen.
- Einzige Änderung an der Android-App: `UpdateChecker` nimmt die Dateiendung des Pakets als Parameter (Vorgabe `.apk`).

## Entscheidung 3: Ein gemeinsamer Ordner `desktop-app/`

- Der Quelltext liegt in `desktop-app/`. Die Ordner `apple-desktop-app/` und `windows-desktop-app/` bleiben als Verweis.
- Grund: Regel „ein Baustein = ein Unterordner“. Es ist ein Baustein mit zwei Paketen.

## Entscheidung 4: Tokens im Schlüsselbund des Systems

- macOS Keychain und Windows Credential Manager über die Bibliothek `java-keyring` 1.0.4 (BSD-3-Clause).
- Keine eigene Kryptografie, keine Token-Datei.
- Windows erlaubt je Eintrag etwa 1280 Zeichen. Die Sitzung wird deshalb in Stücke geteilt (`KeyringSecretStore`).
- Ohne Schlüsselbund (Linux ohne Secret Service) bleibt die Sitzung nur im Arbeitsspeicher. Die Anmeldeseite sagt das.
- Die App läuft je Benutzer nur einmal (Sperrdatei). Sonst könnten zwei Instanzen dasselbe Refresh-Token senden.

## Entscheidung 5: HTML-Ansicht als Vorgabe, aber kein Browser in der App

- Vorgabe des Inhabers vom 31.12.2026: Die HTML-Ansicht ist Standard, in der App und am Rechner.
- Am Rechner zeichnet die App die Mail selbst (`HtmlBlocks.kt`, Zerlegung mit `jsoup`, MIT): Überschriften, fett, kursiv, unterstrichen, Listen, Zitate, Tabellenzeilen, Links.
- Verworfen: eingebettete Browser-Komponente. Sie wäre die größte Angriffsfläche der App, vergrößert das Paket um rund 200 MB und müsste eigene Sicherheits-Updates bekommen.
- Kein JavaScript, kein Nachladen, keine Zählpixel: Es gibt nichts, was das könnte. Versteckter Vorschautext und Formulare erscheinen nicht.
- Preis: Die Mail sieht nicht aus wie im Browser. Bilder, Farben, Schriften und Spalten-Layouts des Absenders entfallen. Von Bildern erscheint nur der Ersatztext. Android zeigt dieselbe Mail im gehärteten WebView näher am Original.
- Links sind anklickbar und zeigen vor dem Öffnen das volle Ziel. Nur http, https und mailto werden zu Links.
- Hat die Mail auch einen Textteil, gibt es den Umschalter „Text-Ansicht“. Der Textteil wird aufbereitet (`MailText.kt` aus dem Kern, wie Android).

## Entscheidung 6: Anhänge speichern statt öffnen

- Ein Klick speichert in „Downloads“, ohne etwas zu überschreiben. Die App öffnet die Datei nie.
- Grund: Am Rechner kann ein Anhang ein Programm sein. Android fragt eine passende App, ein Rechner würde es ausführen.
- Die Datei wird wie ein Browser-Download gekennzeichnet (Windows `Zone.Identifier`, macOS Quarantäne). Das System warnt dann selbst.

## Entscheidung 7: Neue Mails per Abfrage, solange die App läuft

- Abstand 1, 5, 15 oder 30 Minuten. Vorgabe 5.
- Die Systemmeldung nennt nur die Anzahl. Grund: Ein Bildschirm am Arbeitsplatz ist oft für andere sichtbar, und die App erkennt keinen Sperrbildschirm.
- Kein Hintergrunddienst. Ist die App zu, kommt keine Meldung. Spätere Option wie bei Android: JMAP-EventSource.

## Entscheidung 8: Verteilung und Update

- Pakete `.dmg` und `.msi` baut GitHub Actions auf macOS und Windows (`.github/workflows/desktop.yml`). Passt zu E7.
- Updates (Vorgabe des Inhabers vom 30.12.2026): automatische Suche einmal am Tag, abschaltbar. Automatisches Laden und Installieren mit eigenem Schalter, Vorgabe aus. Manuelle Suche bleibt. Gleicher Prüfer wie Android.
- Installation ohne Rückfrage: Windows per `msiexec /passive` (Installation je Benutzer, keine Administratorrechte). macOS per Helfer-Skript, das das Programm ersetzt und neu startet. Rückfall: das System öffnet das Paket.
- Die Vorgabe für das automatische Installieren ist aus, weil die Pakete noch nicht signiert sind. Die SHA-256 kommt vom selben Anbieter wie das Paket und schützt nur vor Übertragungsfehlern. Wer das GitHub-Konto übernimmt, könnte ein fremdes Paket verteilen. Android sichert Updates zusätzlich über den Signierschlüssel ab. Am Rechner leistet das erst eine Signatur (Apple Developer ID, Windows-Zertifikat) mit Prüfung vor dem Installieren. Das fehlt noch.
- macOS verlangt Paketnummern ab 1.0.0. Solange die App 0.x heißt, wird nur die Paketnummer angehoben (0.1.0 wird 1.1.0). Die App zeigt die echte Version.
