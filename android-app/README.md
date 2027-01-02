# OpenMail für Android

Mail-App für Android. Spricht JMAP gegen den Stalwart-Server aus `../mailserver/`. Kotlin, Jetpack Compose, minSdk 26.

Stand: 30.12.2026. Priorität 2 im Projekt. Nur Testdaten.

## Funktionen
- Anmeldung per OAuth Device Flow gegen Stalwart. Kein Postfach-Passwort auf dem Gerät.
- Tokens im Android Keystore (`EncryptedSharedPreferences`).
- Abmelden löscht Tokens. Eine Gerätesperre am Server führt zurück zum Login.
- Startansicht ist der Posteingang des aktiven Kontos. Obere Leiste: Burger-Menü, Adresse des Kontos mit Pfeil (klappt die Kontoauswahl mit Ungelesen-Zahlen auf), Glocke mit Gesamtzahl, Aktualisieren.
- Seitliches Menü (Tippen auf das Symbol oder Wischen von links): Ordner mit Zähler, Einstellungen, ganz unten Abmelden.
- Nachrichtenliste mit Nachladen und manuellem Aktualisieren. Wischen nach links löscht (mit „Rückgängig“, im Papierkorb endgültig). Langes Drücken startet die Mehrfachauswahl (Alle auswählen, gelesen/ungelesen, Löschen).
- Glocke: Liste „Neue Nachrichten“ über alle Konten, Tippen öffnet die Mail im richtigen Konto.
- Einstellungen in Abschnitten: Benachrichtigungen (an/aus, fragt ab Android 13 die Berechtigung, Prüfintervall, „Jetzt prüfen“), Speicher, Updates (zwei Schalter und manuelle Suche), Info.
- Nachricht lesen: Textteil neu umbrochen, Zitate eingerückt, lange zitierte Vorgängermail eingeklappt, Links anklickbar mit Rückfrage. HTML ohne JavaScript und ohne Netzzugriff. Siehe Abschnitt „Mailansicht“.
- Anhänge anzeigen und mit einer passenden App öffnen.
- Schreiben, Senden, Antworten, Allen antworten.
- Als gelesen oder ungelesen markieren, auch mehrere Mails auf einmal.
- Löschen (Papierkorb, im Papierkorb endgültig), auch mehrere auf einmal, mit „Rückgängig“.
- Benachrichtigungen über neue Mails (Hintergrundprüfung per WorkManager, kein Google-Push), siehe Abschnitt „Benachrichtigungen“.
- Ungelesen-Zähler je Konto und eine Liste der ungelesenen Mails über alle Konten.
- Speicheranzeige (belegt/Grenze) in den Einstellungen, siehe Abschnitt „Speicheranzeige“.
- Updates: automatische Suche (täglich und beim Start, abschaltbar), auf Wunsch automatisches Laden und Installieren, dazu die manuelle Suche. Quelle sind Releases auf GitHub. Die APK wird nur mit passender SHA-256 installiert.
- Nicht enthalten: Sofort-Push, Offline-Cache, Suche, Anhänge beim Senden.

## Mailansicht
Stand 30.12.2026. Gebaut und per Unit-Test geprüft. Auf Emulator und Gerät ungeprüft.

- Kopf: Betreff groß, Absender mit Kreis, Name und Adresse, Datum. Die Empfänger stehen als Kurzfassung („an mich, Anna und 2 weitere“). Tippen klappt Von, Antwort an, An, Cc und Datum auf.
- Aktionen: oben rechts gelesen/ungelesen und Löschen. Unten eine feste Leiste mit „Antworten“ und, bei mehreren Empfängern, „Allen antworten“.
- Text: `parseMailText` fügt harte Umbrüche zusammen (Zeilen mit Leerzeichen am Ende, sonst nur „fast volle“ Zeilen einer fest umbrochenen Mail). Leerzeilen trennen Absätze. Listen, Grußformel und Signatur bleiben eigene Zeilen. Führende Tabs entfallen. Der Text ist auswählbar.
- Zitate: `>` entfällt, die Ebene wird als Einrückung mit linker Linie und gedämpfter Farbe gezeigt. Ein langes Zitat (ab 5 Absätzen oder 600 Zeichen) ist eingeklappt hinter „Zitierten Text anzeigen“.
- Links: http, https, `www.` und Mailadressen sind anklickbar. Fußnoten wie `Seite [1]` mit Block `Links:` am Ende werden aufgelöst: Das Wort vor `[1]` wird zum Link, der Block entfällt. Ist der Block nicht eindeutig, bleibt der Text unverändert.
- Ein Tipp öffnet nie direkt. Eine eigene Karte am unteren Rand zeigt den Host und die vollständige Adresse, warnt bei `http` und bietet „Öffnen“, „Kopieren“ und „Abbrechen“. `mailto:` öffnet das eigene Schreiben-Fenster. Andere Schemata werden abgelehnt.
- HTML: Hat die Mail einen HTML-Teil, wird er gezeigt (Vorgabe des Inhabers vom 31.12.2026), und zwar in der gehärteten Ansicht (kein JavaScript, kein Netz, CSP, keine Remote-Bilder). Hat sie auch einen Textteil, steht darunter der Umschalter „Text-Ansicht“. Die Höhe folgt dem Inhalt. Im Dunkelmodus erzwingt die App helle Schrift. Link-Tipps laufen über dieselbe Karte.
- Grenzen: Bei mehrwortigen Linktexten wird nur das letzte Wort vor `[1]` zum Link. Bilder aus dem Netz werden nie geladen. `_kursiv_` und `*fett*` bleiben als Zeichen stehen.

## Benachrichtigungen
- Kein Google-Push (FCM). Android startet alle 15, 30 oder 60 Minuten (Standard 15, Minimum von WorkManager) eine kurze Prüfung, nur mit Netz und nur bei eingeschaltetem Schalter. Mails kommen also mit bis zu 15 Minuten Verzögerung, bei Doze später. Begründung und spätere Option: ADR Entscheidung 8.
- Akku-Sparen: Ohne Ausnahme schiebt Android die Prüfung oft auf, bis die App wieder geöffnet wird (Doze, App-Standby; gemeldet vom Inhaber am 01.01.2027). Die App zeigt dann auf der Startseite „Benachrichtigungen kommen verspätet“ und in den Einstellungen den Knopf „Akku-Sparen für OpenMail ausschalten“ (`REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, Rückfrage des Systems). Manche Hersteller (Samsung, Xiaomi, Huawei) haben zusätzlich eigene Schlaf-Listen in ihren Einstellungen. Auf einem Gerät ungeprüft.
- Je Konto eine Meldung: eine neue Mail zeigt Absender und Betreff, mehrere eine Sammelmeldung („3 neue Nachrichten“, Konto als Untertitel). Tippen öffnet die App. Auf dem Sperrbildschirm steht nur „Neue Nachricht“. Keine Textkörper, keine Logs.
- Die erste Prüfung nach der Anmeldung merkt nur den Zustand und meldet keine alten ungelesenen Mails.
- Die Berechtigung `POST_NOTIFICATIONS` (Android 13+) fragt die Oberfläche, wenn der Nutzer den Schalter in den Einstellungen einschaltet. Bei Ablehnung bleibt der Schalter aus und ein Hinweis nennt den Weg in die Android-Einstellungen.
- Start der Prüfung: nach der Anmeldung und beim App-Start mit gespeicherter Sitzung (wenn der Schalter an ist). `MailSync.onLogout` läuft beim Abmelden und bei Sperre durch den Server. Ein Tipp auf die Meldung öffnet die App (`singleTop`, `onNewIntent` aktualisiert die Liste).
- Bausteine: `AppSettings` (Schalter, Abstand), `NewMailDetector` (gemerkte Mail-IDs), `Notifications`, `MailSyncWorker`, `MailSync` (`schedule`, `cancel`, `runNow`, `onLogout`). Beim Abmelden `MailSync.onLogout` aufrufen.

## Bilder, Anhänge, Ordner leeren (02.01.2027, Wunsch des Inhabers)
- Eingebettete Bilder (`cid:`) lädt die App vom eigenen Mailserver und setzt sie als `data:`-Adresse in die HTML-Ansicht (`splitParts`, `embedInlineImages`, `MailViewModel.loadInlineImages`). Grenzen: 3 MB je Bild, 10 MB und 30 Bilder je Mail, kein SVG.
- Bilder aus dem Internet bleiben gesperrt, bis der Nutzer im Hinweis über der Mail „Bilder laden“ tippt. Das gilt nur für die offene Mail. Dann erlaubt die Ansicht Bilder über HTTPS (`SAFE_HTML_CSP_IMAGES`), sonst weiter nichts: kein JavaScript, kein HTTP, keine Schriften oder Rahmen, keine Cookies, kein Referrer.
- Die Anhangliste zeigt nur echte Anhänge. Eingebettete Bilder (Bild mit Content-ID, im HTML gezeigt oder als „inline“ markiert) stehen in `EmailDetail.inlineImages`.
- Papierkorb und Spam haben „Leeren“ mit Rückfrage in der App (`emptyMailbox`). Endgültig, ohne „Rückgängig“. Mails, die auch in einem anderen Ordner liegen, verlieren nur diesen Ordner.
- Farbschema in den Einstellungen unter „Darstellung“: „Wie das Gerät“ (Vorgabe), „Hell“, „Dunkel“ (`AppSettings.theme`). Gilt auch für die HTML-Ansicht.
- Auf einem Gerät ungeprüft. Die Desktop-App hat dieselben Funktionen (dort zeichnet die App die Bilder selbst). iOS fehlt noch.

## Signatur (02.01.2027, Wunsch des Inhabers)
- Die Signatur liegt am Mailserver an der Absender-Identität (JMAP `Identity`, Feld `textSignature`, RFC 8621). `JmapClient.identity()` liest sie, `setSignature` speichert sie. Nichts davon liegt auf dem Gerät.
- Dadurch teilen sich alle OpenMail-Apps eines Postfachs dieselbe Signatur (Android, Desktop). Roundcube und andere IMAP-Programme speichern Signaturen in ihrer eigenen Datenbank und sehen diese nicht.
- Neue Nachrichten und Antworten bekommen die Signatur mit der Trennzeile „-- “, bei Antworten über dem Zitat (`withSignature`, `draftWithSignature`). Nur Text, höchstens 2000 Zeichen.
- Einstellen unter Einstellungen, „Signatur“. Gegen einen echten Stalwart ungeprüft (nur Test-Server). iOS fehlt noch.

## Speicheranzeige
`JmapClient.quota()` fragt `Quota/get` (RFC 9425, Typ `octets`, Eintrag für das Konto) und liefert belegte Bytes und die Grenze, oder `null`.
Dev-Instanz (Stalwart, 17.12.2026): Die Sitzung bietet `urn:ietf:params:jmap:quota` an (ja). `Quota/get` liefert dort aber eine leere Liste, weil für das Testkonto kein Kontingent gesetzt ist. Ergebnis: `null`, die Oberfläche zeigt dann „Für dieses Postfach ist kein Limit eingestellt. Der Platz endet erst, wenn die Festplatte des Servers voll ist.“ (Text geändert am 02.01.2027 auf Wunsch des Inhabers: „kein Limit“ war irreführend). Eine echte Zahl zeigt die App erst, wenn am Server ein Kontingent für das Postfach gesetzt ist.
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
Ab Version 0.4.0 signiert der Release-Lauf bei GitHub (`.github/workflows/release.yml`) mit einem neuen Schlüssel aus den GitHub-Secrets (Entscheidung des Inhabers vom 02.01.2027). Zertifikat `CN=OpenMail`, SHA-256 beginnt mit `ba034c63`. Versionen bis 0.3.1 tragen den alten Schlüssel (`CN=OpenMail Android`): Android nimmt 0.4.0 nicht als Update darüber an, die alte App muss einmal deinstalliert werden. `release.sh` am eigenen Rechner darf für öffentliche Releases nur noch mit dem neuen Schlüssel laufen.

## Testen

### Unit-Tests (Mock-JMAP, kein Server nötig)
```
./gradlew testDebugUnitTest
```
Abgedeckt: Mailtext (Umbruch, Zitate, Listen, Fußnoten, Links, erlaubte Ziele, HTML-Rahmen), Update-Regeln und -Schalter, Adress-Regeln, OAuth (Discovery, Registrierung, Device Flow, Refresh, Sperre), Token-Erneuerung unter Mutex, JMAP-Aufrufe (Postfächer, Liste, Lesen, Markieren, Löschen, Senden, Anhang, 401-Wiederholung, Sammelaktionen, Rückgängig, Ungelesen je Konto, Speicheranzeige), Neue-Mails-Erkennung, Benachrichtigungstexte, Formatierung und Antwort-Entwurf. Der Worker selbst wird im Emulator geprüft.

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
Entscheidung des Inhabers vom 30.12.2026: Die App sucht selbst nach Updates. Vorher galt „nur auf Nachfrage“.

Einstellungen, Abschnitt „Updates“:
- „Automatisch nach Updates suchen“ (Vorgabe an): höchstens einmal täglich im Hintergrund (WorkManager, nur mit Netz) und beim App-Start (höchstens einmal je Stunde). Aus: keine Suche ohne Nachfrage.
- „Updates automatisch laden und installieren“ (Vorgabe aus): Die Hintergrundsuche lädt die APK, prüft die SHA-256 und übergibt sie Android.
- „Jetzt nach Updates suchen“: manuelle Suche, bleibt immer möglich (auch auf der Anmeldeseite).

Fund ohne automatisches Installieren: ein Hinweis über der Nachrichtenliste („Update 0.3.0 verfügbar“) und eine Benachrichtigung „Update verfügbar“, je Version einmal. Sie nennt nur die Version. Sie erscheint nur, wenn Benachrichtigungen für die App erlaubt sind.

Was Android ohne Play Store erlaubt:
- Ab Android 12 darf eine App sich selbst ohne Rückfrage aktualisieren. Bedingungen: Berechtigung `UPDATE_PACKAGES_WITHOUT_USER_ACTION`, die App aktualisiert sich selbst, gleicher Signierschlüssel, und der Nutzer hat „Unbekannte Apps installieren“ für OpenMail einmal erlaubt. Die App bittet darum (`USER_ACTION_NOT_REQUIRED`). Ob Android zustimmt, entscheidet das Gerät. Manche Hersteller fragen trotzdem.
- Android 8 bis 11: Das System fragt bei jedem Update nach.
- Rückfall in beiden Fällen: Die Meldung „Update bereit“ öffnet die Rückfrage des Systems. Ist die App offen, erscheint die Rückfrage sofort.
- Das Installieren beendet die App. Darum installiert die Hintergrundsuche nur, wenn die App nicht offen ist. Nach dem Update startet Android die App nicht neu. Die Meldung „OpenMail aktualisiert“ sagt, was geschehen ist. Die Zeitpläne werden neu angelegt (`AppUpdatedReceiver`).
- Ungeprüft auf Emulator und Gerät: die ganze automatische Strecke (Zeitplan, Meldungen, Installieren ohne Rückfrage, Rückfall). Geprüft sind die Regeln per Unit-Test und der Bau. Die manuelle Strecke ist unverändert (Emulator-Prüfung, Punkt 25 der Prüfliste).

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
- Links öffnen erst nach Anzeige des vollständigen Ziels. Nur http, https, mailto.
- `FLAG_SECURE`: keine Bildschirmfotos, keine Vorschau in den letzten Apps.

## Aufbau
```
app/src/main/kotlin/de/openmail/mail/
  ServerPolicy.kt     Adress-Regeln (HTTPS, Debug-Ausnahme)
  OAuthClient.kt      Discovery, Registrierung, Device Flow, Refresh
  TokenSource.kt      Token-Erneuerung unter Mutex, Sperr-Signal
  SecretStore.kt      Keystore-gestützter Token-Speicher
  JmapClient.kt       JMAP-Aufrufe
  AppSettings.kt      Einstellungen (Benachrichtigungen, Prüfabstand, Update-Schalter)
  NewMailDetector.kt  Merkt gemeldete Mail-IDs, erkennt neue Mails
  Notifications.kt    Kanäle, Meldungen (neue Mails, Updates), Sperrbildschirm privat
  MailSyncWorker.kt, MailSync.kt  Hintergrundprüfung (WorkManager)
  UpdateSync.kt       Tägliche Update-Suche, Installer-Sitzung, Empfänger für das Ergebnis
  Model.kt, Format.kt Datenklassen, Formatierung, Antwort-Entwurf
  MailText.kt         Mailtext aufbereiten: Absätze, Zitate, Links, Fußnoten, HTML-Rahmen (ohne Android)
  UiLogic.kt          Reine Oberflächenlogik (Auswahl, Konten-Liste, Kreis, Datum, Speichertext, Empfängerzeile, Update-Regeln)
  MailViewModel.kt    Zustand und Abläufe
  MainActivity.kt     Fenster, seitliches Menü, Berechtigungsabfrage
  MailHome.kt         Startansicht: obere Leiste, Kontoauswahl, Liste, Menüinhalt
  SettingsScreen.kt   Einstellungen und „Neue Nachrichten“
  ReadingScreen.kt    Lesen: Kopf, Text, Zitate, Anhänge, Link-Karte, gehärtete HTML-Ansicht
  Screens.kt          Anmeldung, Schreiben, Update-Karte
app/src/test/         Unit- und Integrationstests
docs/                 ADR und Sicherheits-Prüfliste
```

## Verteilung
Zuerst APK direkt. Ein persönliches Play-Konto braucht 12 Tester über 14 Tage, Play Store folgt später.
