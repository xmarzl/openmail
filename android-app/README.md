# OpenMail für Android

Mail-App für Android. Spricht JMAP gegen den Stalwart-Server aus `../mailserver/`. Kotlin, Jetpack Compose, minSdk 26.

Stand: 17.12.2026. Priorität 2 im Projekt. Nur Testdaten.

## Funktionen
- Anmeldung per OAuth Device Flow gegen Stalwart. Kein Postfach-Passwort auf dem Gerät.
- Tokens im Android Keystore (`EncryptedSharedPreferences`).
- Abmelden löscht Tokens. Eine Gerätesperre am Server führt zurück zum Login.
- Startansicht ist der Posteingang des aktiven Kontos. Obere Leiste: Burger-Menü, Adresse des Kontos mit Pfeil (klappt die Kontoauswahl mit Ungelesen-Zahlen auf), Glocke mit Gesamtzahl, Aktualisieren.
- Seitliches Menü (Tippen auf das Symbol oder Wischen von links): Ordner mit Zähler, Einstellungen, ganz unten Abmelden.
- Nachrichtenliste mit Nachladen und manuellem Aktualisieren. Wischen nach links löscht (mit „Rückgängig“, im Papierkorb endgültig). Langes Drücken startet die Mehrfachauswahl (Alle auswählen, gelesen/ungelesen, Löschen).
- Glocke: Liste „Neue Nachrichten“ über alle Konten, Tippen öffnet die Mail im richtigen Konto.
- Einstellungen: Benachrichtigungen an/aus (fragt ab Android 13 die Berechtigung), Prüfintervall, „Jetzt prüfen“, Speicheranzeige, Updates, Info.
- Nachricht lesen (Klartext bevorzugt, HTML ohne JavaScript und ohne Netzzugriff).
- Anhänge anzeigen und mit einer passenden App öffnen.
- Schreiben, Senden, Antworten, Allen antworten.
- Als gelesen oder ungelesen markieren, auch mehrere Mails auf einmal.
- Löschen (Papierkorb, im Papierkorb endgültig), auch mehrere auf einmal, mit „Rückgängig“.
- Benachrichtigungen über neue Mails (Hintergrundprüfung per WorkManager, kein Google-Push), siehe Abschnitt „Benachrichtigungen“.
- Ungelesen-Zähler je Konto und eine Liste der ungelesenen Mails über alle Konten.
- Speicheranzeige (belegt/Grenze) in den Einstellungen, siehe Abschnitt „Speicheranzeige“.
- Update auf Nachfrage: sucht Releases auf GitHub, lädt die APK, prüft die SHA-256 und übergibt sie dem Android-Installer.
- Nicht enthalten: Sofort-Push, Offline-Cache, Suche, Anhänge beim Senden.

## Benachrichtigungen
- Kein Google-Push (FCM). Android startet alle 15, 30 oder 60 Minuten (Standard 15, Minimum von WorkManager) eine kurze Prüfung, nur mit Netz und nur bei eingeschaltetem Schalter. Mails kommen also mit bis zu 15 Minuten Verzögerung, bei Doze später. Begründung und spätere Option: ADR Entscheidung 8.
- Je Konto eine Meldung: eine neue Mail zeigt Absender und Betreff, mehrere eine Sammelmeldung („3 neue Nachrichten“, Konto als Untertitel). Tippen öffnet die App. Auf dem Sperrbildschirm steht nur „Neue Nachricht“. Keine Textkörper, keine Logs.
- Die erste Prüfung nach der Anmeldung merkt nur den Zustand und meldet keine alten ungelesenen Mails.
- Die Berechtigung `POST_NOTIFICATIONS` (Android 13+) fragt die Oberfläche, wenn der Nutzer den Schalter in den Einstellungen einschaltet. Bei Ablehnung bleibt der Schalter aus und ein Hinweis nennt den Weg in die Android-Einstellungen.
- Start der Prüfung: nach der Anmeldung und beim App-Start mit gespeicherter Sitzung (wenn der Schalter an ist). `MailSync.onLogout` läuft beim Abmelden und bei Sperre durch den Server. Ein Tipp auf die Meldung öffnet die App (`singleTop`, `onNewIntent` aktualisiert die Liste).
- Bausteine: `AppSettings` (Schalter, Abstand), `NewMailDetector` (gemerkte Mail-IDs), `Notifications`, `MailSyncWorker`, `MailSync` (`schedule`, `cancel`, `runNow`, `onLogout`). Beim Abmelden `MailSync.onLogout` aufrufen.

## Speicheranzeige
`JmapClient.quota()` fragt `Quota/get` (RFC 9425, Typ `octets`, Eintrag für das Konto) und liefert belegte Bytes und die Grenze, oder `null`.
Dev-Instanz (Stalwart, 17.12.2026): Die Sitzung bietet `urn:ietf:params:jmap:quota` an (ja). `Quota/get` liefert dort aber eine leere Liste, weil für das Testkonto kein Kontingent gesetzt ist. Ergebnis: `null`, die Oberfläche zeigt dann „Speicherplatz: Der Server meldet kein Limit.“.
Die Einstellungen zeigen den Speicher des Hauptkontos (eigener Client ohne Kontowahl, damit das aktive Konto nie umgestellt wird). Text und Balken kommen aus `formatQuota` (Balken wird ab 90 Prozent rot). Mit gesetztem Kontingent noch nicht gegen den echten Server geprüft (nur Mock-Tests).

## Entscheidungen
Siehe [`docs/adr-jmap-client.md`](docs/adr-jmap-client.md): JMAP nativ in Kotlin, Device Flow, Token-Speicher, Verhalten bei Sperre.

## Bauen
Voraussetzungen: JDK 17 oder neuer (getestet mit 21) und Android SDK (Plattform 35, Build-Tools 35.0.0).

```
cd android-app
echo "sdk.dir=$HOME/Library/Android/sdk" > local.properties   # ist ignoriert
export JAVA_HOME=/opt/homebrew/opt/openjdk@21                   # Beispiel macOS mit Homebrew
./gradlew assembleDebug testDebugUnitTest lint
```

Die Debug-APK liegt danach unter `app/build/outputs/apk/debug/app-debug.apk`.
Release (`./gradlew assembleRelease`) ist unsigniert. Signierschlüssel liegen nie im Repo.

## Testen

### Unit-Tests (Mock-JMAP, kein Server nötig)
```
./gradlew testDebugUnitTest
```
Abgedeckt: Adress-Regeln, OAuth (Discovery, Registrierung, Device Flow, Refresh, Sperre), Token-Erneuerung unter Mutex, JMAP-Aufrufe (Postfächer, Liste, Lesen, Markieren, Löschen, Senden, Anhang, 401-Wiederholung, Sammelaktionen, Rückgängig, Ungelesen je Konto, Speicheranzeige), Neue-Mails-Erkennung, Benachrichtigungstexte, Formatierung und Antwort-Entwurf. Der Worker selbst wird im Emulator geprüft.

### Integrationslauf gegen die Dev-Instanz
Die Dev-Instanz baut die Server-Session (`../mailserver/dev/README.md`, `make dev-up` im Ordner `mailserver/`).
Der Test meldet sich als alice und bob an (Freigabe über `/api/auth` statt Browser), sendet, liest, markiert (einzeln und gesammelt), zählt Ungelesene je Konto, löscht, stellt wieder her, lädt einen Anhang, prüft die Speicheranzeige und die Sperre.
Die Passwörter stehen in `mailserver/dev/zugang.txt` (nicht im Repo) und gehen nur als Umgebung in den Test:

```
OPENMAIL_DEV_URL=http://127.0.0.1:18480 \
OPENMAIL_DEV_ALICE_PW=... OPENMAIL_DEV_BOB_PW=... \
./gradlew testDebugUnitTest --tests '*DevInstanz*'
```
Ohne diese Variablen werden die 5 Tests als übersprungen gemeldet.

### Emulator
```
adb reverse tcp:18480 tcp:18480
adb install -r app/build/outputs/apk/debug/app-debug.apk
```
In der App als Server `127.0.0.1:18480` eintragen (Debug-Build erlaubt Klartext nur zu Loopback und `10.0.2.2`).
Die App zeigt einen Code und öffnet die Anmeldeseite. Dort bestätigen.
Wegen `FLAG_SECURE` sind Bildschirmfotos schwarz. Für Prüfungen per Skript: `adb shell uiautomator dump`.

## Vorbelegte Serveradressen
Im Repo und in öffentlichen Releases steht keine echte Serveradresse. Die Felder der Anmeldeseite sind dort leer.
Für den eigenen Server liegen die Vorgaben außerhalb des Repos in `~/.config/openmail/android-defaults.properties`:
```
defaultMailUrl=https://mail.example.com
defaultIssuerUrl=https://auth.example.com
defaultClientId=meine-client-id
```
Alternativ beim Bauen: `-PdefaultMailUrl=... -PdefaultIssuerUrl=... -PdefaultClientId=...`.
Debug-Builds nehmen die Datei automatisch. `./release.sh` ignoriert sie, außer mit `--privat`.

Reihenfolge der Vorbelegung: zuerst die zuletzt benutzten Werte (nach erfolgreicher Anmeldung gemerkt, bleiben nach Update, Abmelden und Sperre), sonst die Vorgaben aus dem Build.
Ein bewusst leerer Anmeldeserver bleibt leer, wenn er so gespeichert wurde. Eine bestehende Sitzung einer älteren Version wird beim ersten Start übernommen.

## Updates und Releases
Die App prüft nur, wenn der Nutzer auf „Nach Updates suchen“ tippt (Anmeldeseite und Postfachliste, ganz unten).
Quelle: `GET https://api.github.com/repos/xmarzl/openmail/releases/latest` ohne Token.

Voraussetzungen:
- Das Repo (oder ein eigenes Release-Repo, Gradle-Property `-PupdateRepo=owner/repo`) muss öffentlich sein. Bei privaten Repos antwortet GitHub ohne Token mit 404.
- Das Release enthält eine `.apk`. Die Prüfsumme kommt aus dem `digest` des Assets oder aus `<name>.apk.sha256`.
- Die APK ist mit demselben Schlüssel signiert wie die installierte App.

Release bauen (Schlüssel liegt in `~/.config/openmail/android-release.env`, nie im Repo):
```
cd android-app
./release.sh 0.2.0            # neutral, ohne Serveradressen: gehört ins öffentliche Release
./release.sh 0.2.0 --privat   # mit Vorgaben für den eigenen Server: nur für eigene Geräte, nie veröffentlichen
```
Ergebnis in `dist/`: `openmail-android-<version>.apk` und `.apk.sha256`.
Danach auf GitHub ein Release mit Tag `v0.2.0` anlegen und beide Dateien anhängen.
Der Versionscode wird aus der Version berechnet (`0.2.0` ergibt `200`).

Der Wechsel von einer Debug-Installation auf die signierte Release-APK geht nur über Deinstallieren, weil sich der Schlüssel unterscheidet.

Update-Ablauf lokal testen (Debug-Build, GitHub-Mock): `./gradlew assembleDebug -PversionName=0.1.0 -PupdateApiBase=http://127.0.0.1:18992`.
Der Release-Build ignoriert `updateApiBase`.

## Sicherheit
Prüfliste mit Ergebnis je Punkt: [`docs/sicherheit.md`](docs/sicherheit.md).
Kurz:
- Release: nur HTTPS. Klartext nur im Debug-Build zu Loopback und `10.0.2.2`.
- `allowBackup=false`, keine Backup-Übertragung.
- Keine Logs mit Tokens oder Mailinhalt.
- Anhänge und Update-APK nur über `FileProvider`.
- HTML-Mail ohne JavaScript, ohne Remote-Bilder.
- `FLAG_SECURE`: keine Bildschirmfotos, keine Vorschau in den letzten Apps.

## Aufbau
```
app/src/main/kotlin/de/openmail/mail/
  ServerPolicy.kt     Adress-Regeln (HTTPS, Debug-Ausnahme)
  OAuthClient.kt      Discovery, Registrierung, Device Flow, Refresh
  TokenSource.kt      Token-Erneuerung unter Mutex, Sperr-Signal
  SecretStore.kt      Keystore-gestützter Token-Speicher
  JmapClient.kt       JMAP-Aufrufe
  AppSettings.kt      Einstellungen (Benachrichtigungen, Prüfabstand)
  NewMailDetector.kt  Merkt gemeldete Mail-IDs, erkennt neue Mails
  Notifications.kt    Kanal, Meldungen, Sperrbildschirm privat
  MailSyncWorker.kt, MailSync.kt  Hintergrundprüfung (WorkManager)
  Model.kt, Format.kt Datenklassen, Formatierung, Antwort-Entwurf
  UiLogic.kt          Reine Oberflächenlogik (Auswahl, Konten-Liste, Kreis, Datum, Speichertext)
  MailViewModel.kt    Zustand und Abläufe
  MainActivity.kt     Fenster, seitliches Menü, Berechtigungsabfrage
  MailHome.kt         Startansicht: obere Leiste, Kontoauswahl, Liste, Menüinhalt
  SettingsScreen.kt   Einstellungen und „Neue Nachrichten“
  Screens.kt          Anmeldung, Lesen, Schreiben, Update-Karte
app/src/test/         Unit- und Integrationstests
docs/                 ADR und Sicherheits-Prüfliste
```

## Verteilung
Zuerst APK direkt. Ein persönliches Play-Konto braucht 12 Tester über 14 Tage, Play Store folgt später.
