# OpenMail für macOS und Windows

Mail-Programm für den Rechner. Spricht JMAP gegen den Stalwart-Server. Kotlin, Compose Multiplatform, ein Quelltext für beide Systeme.

Stand: 30.12.2026. Version 0.1.0. Nur Testdaten. Tests und Paketbau laufen auf echtem macOS und Windows (GitHub Actions). Von einem Menschen gestartet wurde die App dort noch nicht (siehe „Stand der Prüfung“).

## So meldet man sich an
1. App starten und die Adresse des Mailservers eintragen, zum Beispiel `mail.example.com`.
2. „Anmelden“ drücken. Die App zeigt einen Code und öffnet die Anmeldeseite des Servers im Browser.
3. Im Browser anmelden und den Code bestätigen. Die App wechselt von selbst in den Posteingang.

Das Postfach-Passwort gibt man nur im Browser auf der Seite des eigenen Servers ein. Die App sieht es nie.
Sie bekommt vom Server ein Token für genau dieses Gerät. Am Server lässt sich das Gerät einzeln sperren.
Die Felder „Anmeldeserver“ und „Client-ID“ unter „Erweitert“ braucht nur, wer einen getrennten Anmeldedienst betreibt.

## Was die Verbindung schützt
- Nur HTTPS. Das Zertifikat des Servers prüft das System (kein eigenes Vertrauen, keine Ausnahmen).
- Kein IMAP, kein POP3, kein SMTP-Login. Lesen und Senden laufen über JMAP auf Port 443.
- Anmeldung per OAuth 2.0 (Geräte-Anmeldung, RFC 8628). Tokens liegen im Schlüsselbund des Systems: macOS Keychain, Windows Credential Manager.
- Am Server ist nichts Zusätzliches nötig. Stalwart bringt JMAP und OAuth mit. Der Server muss nur so eingerichtet sein wie in `../mailserver/`.

Hinweis zum Begriff: Die App benutzt kein eigenes Client-Zertifikat. Der Server weist sich mit seinem TLS-Zertifikat aus, das Gerät mit seinem Token.

## Funktionen
- Drei Spalten: links die Ordner mit Zähler, in der Mitte die Nachrichtenliste, rechts Lesen, Schreiben oder Einstellungen.
- Mehrere Konten der Sitzung (eigenes Postfach und geteilte Postfächer) mit Ungelesen-Zahlen. Glocke: neue Nachrichten über alle Konten.
- Lesen, Schreiben, Antworten, Allen antworten. Als gelesen oder ungelesen markieren.
- Löschen mit „Rückgängig“ (im Papierkorb endgültig). Maus über einer Zeile zeigt den Papierkorb. Klick auf den Kreis wählt mehrere Mails aus.
- Anhänge: ein Klick speichert in „Downloads“. Die App öffnet Anhänge nie selbst.
- Mailtext wird aufbereitet wie in der Android-App: hart umbrochene Zeilen fließen wieder, Zitate stehen eingerückt, eine lange zitierte Vorgängermail ist eingeklappt.
- Links sind anklickbar. Ein Klick zeigt erst das volle Ziel, „Öffnen“ ruft den Browser. Mail-Adressen öffnen das eigene Schreiben-Fenster.
- HTML-Mails erscheinen formatiert (Vorgabe): Überschriften, fett, kursiv, Listen, Tabellenzeilen, Zitate, Links. Die App zeichnet das selbst, sie enthält keinen Browser. Bilder, Farben und Schriften des Absenders entfallen, nichts wird aus dem Netz geladen. Mit Textteil gibt es den Umschalter „Text-Ansicht“.
- Neue Mails: Prüfung alle 1, 5, 15 oder 30 Minuten, solange die App läuft. Die Systemmeldung nennt nur die Anzahl.
- Einstellungen: Benachrichtigungen, Prüfabstand, Speicheranzeige, Updates, Info.
- Updates: sucht einmal am Tag von selbst nach einer neuen Version (abschaltbar) und meldet einen Fund. Mit dem zweiten Schalter lädt und installiert die App von selbst (Vorgabe aus). Die manuelle Suche bleibt. Siehe Abschnitt „Updates“.
- Tasten: Befehl+N (Windows: Strg+N) neue Nachricht, Befehl+R (Strg+R) aktualisieren.
- Hell und dunkel nach dem System.
- Nicht enthalten: Suche, Offline-Cache, Anhänge beim Senden, Benachrichtigungen bei geschlossener App.

## Bauen
Voraussetzung: JDK 21. Sonst nichts, Gradle lädt den Rest.

```
cd desktop-app
./gradlew test                 # alle Tests
./gradlew run                  # App starten
./gradlew packageDmg           # nur auf macOS: build/compose/binaries/main/dmg/
./gradlew packageMsi           # nur auf Windows: build/compose/binaries/main/msi/
```

Ein Paket lässt sich nur auf dem System bauen, für das es ist. Ohne Mac oder Windows-Rechner baut GitHub die Pakete:
`.github/workflows/desktop.yml` läuft bei Änderungen an `desktop-app/` und auf Knopfdruck (Actions, „Desktop-App“, „Run workflow“).
Die fertigen Pakete hängen als Artefakte am Lauf.

Die Pakete sind nicht signiert. macOS meldet beim ersten Start, dass der Entwickler unbekannt ist (Rechtsklick, „Öffnen“). Windows zeigt die SmartScreen-Warnung („Weitere Informationen“, „Trotzdem ausführen“). Das endet mit einer Signatur. Was dafür zu tun ist: [`docs/signatur.md`](docs/signatur.md).

## Updates
Einstellungen, Abschnitt „Updates“:
- „Automatisch nach Updates suchen“ (Vorgabe an): einmal am Tag und beim Start, wenn die letzte Suche einen Tag her ist. Quelle ist das neueste GitHub-Release, ohne Token. Ein Fund erscheint als Meldung und in den Einstellungen.
- „Updates automatisch laden und installieren“ (Vorgabe aus): lädt das Paket, prüft die SHA-256 und installiert ohne Rückfrage. OpenMail beendet sich dafür kurz und startet neu. Während eine Nachricht geschrieben wird, wartet die Installation.
- Beide aus: nur „Nach Updates suchen“ von Hand.

So wird installiert: Windows über den Windows-Installer mit Fortschrittsbalken (`msiexec /passive`, ohne Administratorrechte). macOS über einen kleinen Helfer, der das Programm im Programme-Ordner ersetzt. Geht das nicht (zum Beispiel fehlende Schreibrechte), öffnet sich das Paket zum Installieren von Hand.
Beides ist auf echten Geräten noch nicht gelaufen (`docs/sicherheit.md`).
Ein Release muss das Paket für das System enthalten (`.dmg`, `.msi`) und eine Prüfsumme, sonst wird nichts geladen.

## Vorbelegte Serveradresse
Im Repo und in öffentlichen Paketen steht keine echte Serveradresse. Für den eigenen Server liegen Vorgaben außerhalb des Repos in `~/.config/openmail/desktop-defaults.properties`:
```
defaultMailUrl=https://mail.example.com
```
Auch möglich: `defaultIssuerUrl`, `defaultClientId`, oder `-PdefaultMailUrl=...` beim Bauen. `-Pneutral=true` ignoriert die Datei (so baut der CI-Lauf).
Die App merkt sich die zuletzt benutzte Adresse ohnehin.

## Testen
```
LC_ALL=C.UTF-8 ./gradlew test
```
- 156 Tests des gemeinsamen Kerns, unverändert aus `../android-app/` (JMAP, OAuth, Token-Erneuerung, Adress-Regeln, Update-Prüfer, Mailtext, Oberflächenlogik).
- 55 Tests der Desktop-App: Schlüsselbund-Ablage, Einstellungen, HTML-Aufbereitung, Ordner je System, Installation von Updates, und die Abläufe gegen einen Test-Server im Speicher (`FakeMailServer`): Anmeldung, Lesen, Löschen und Rückgängig, Senden, Anhang, Kontowechsel, Token-Erneuerung, Sperre, Neustart, neue Mails, automatische Updates.
- `ScreenshotTest` zeichnet alle Ansichten ohne Bildschirm. Bilder ablegen: `./gradlew test --tests '*ScreenshotTest*' -Pscreenshots=/pfad`.

Gegen eine lokale Dev-Instanz des Servers (`../mailserver/dev/`): `./gradlew run -PallowCleartext=true`, als Server `127.0.0.1:18480` eintragen.

## Stand der Prüfung
Geprüft in einer Linux-Umgebung: alle Tests, Start der App, Start des gebauten Programmpakets mit eigener Java-Laufzeit, Ansichten per Bild.
Geprüft auf macOS und Windows (GitHub Actions, 30.12.2026): alle Tests, Bau von `.dmg` und `.msi`.
Nicht geprüft, weil dafür jemand am Mac oder Windows-Rechner sitzen muss: Installation und Start des Pakets, Schlüsselbund, Systemmeldungen, Installation eines Updates, Anmeldung gegen einen echten Stalwart-Server über HTTPS.
Einzelheiten: [`docs/sicherheit.md`](docs/sicherheit.md).

## Aufbau
```
build.gradle.kts        Bau, Paketierung, Liste der Kern-Dateien aus ../android-app/
src/main/kotlin/de/openmail/desktop/
  Main.kt               Fenster, Sperrdatei, Systemmeldungen, Tasten
  MailController.kt     Zustand und Abläufe (Vorbild: MailViewModel der Android-App)
  Ui.kt                 Drei Spalten, Ordner, Nachrichtenliste, Kontoauswahl
  Panes.kt              Anmeldung, Lesen, Schreiben, Einstellungen, Update-Karte
  KeyringSecretStore.kt Tokens im Schlüsselbund des Systems
  DesktopSettings.kt    Einstellungen (keine Geheimnisse)
  HtmlBlocks.kt         HTML-Mail zu formatierten Absätzen (ohne Browser)
  Downloads.kt          Anhänge speichern, als Download kennzeichnen
  SelfUpdate.kt         Geladenes Update installieren und neu starten
  AppDirs.kt            Ordner je System
src/main/kotlin/de/openmail/mail/SecretStore.kt   Schnittstelle der Token-Ablage (wie Android)
src/test/               Tests und Test-Server
packaging/              Programmsymbole
docs/                   ADR und Sicherheits-Prüfliste
```
