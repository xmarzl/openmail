# ADR: JMAP-Client und Login der Android-App

Stand: 30.12.2026. Entscheidung der Android-Session.

## Entscheidung 1: JMAP nativ in Kotlin (nicht Rust-Kern per UniFFI)

- Gewählt: Option 1 aus dem Brief. OkHttp 4.12, kotlinx.serialization (nur `JsonObject`, keine generierten Serializer), Coroutines.
- Verworfen für jetzt: `apple-mail-bridge/kern` per UniFFI.

Gründe:
- Kein NDK, keine Cross-Kompilierung für vier ABIs, kein JNI-Debugging.
- Der Umfang ist klein (Session, Mailbox/get, Email/query, Email/get, Email/set, EmailSubmission/set, Blob-Download).
- Der Kern ist an `ureq` und blockierende Aufrufe gebunden. Die App braucht Coroutines und Abbruch.
- Der Aufwand für UniFFI-Bindings und Android-Build des Kerns passt nicht zum Zeitrahmen.

Folgen:
- Die JMAP-Logik ist zweimal vorhanden (Rust-Bridge und Kotlin). Das Protokoll ist klein und per Test abgesichert.
- Option 2 bleibt offen. Die Schnittstelle (`JmapClient`, `TokenSource`) trennt Protokoll von UI. Ein Austausch gegen UniFFI ist später möglich.

## Entscheidung 2: Login per OAuth Device Flow (RFC 8628)

- Gewählt: Device Flow. Verworfen: Auth Code mit PKCE.

Gründe:
- Gleicher Ablauf wie in der Bridge (`apple-mail-bridge/kern/src/oauth.rs`) und gegen Stalwart getestet (`mailserver/tests`).
- Kein Redirect zurück in die App nötig. Keine Intent-Filter, keine Custom-Scheme-Übernahme, kein Risiko durch fremde Apps, die den Redirect abfangen.
- Das Postfach-Passwort wird nur im Browser des Nutzers eingegeben, nie in der App.
- Funktioniert gleich mit Passkey oder TOTP, die Stalwart auf der Anmeldeseite anbietet.

Folgen:
- Der Nutzer sieht einen Code und bestätigt im Browser. Ein Schritt mehr als bei PKCE, dafür ohne App-Wechsel-Fehler.
- Die App öffnet die Anmeldeseite selbst (`verification_uri_complete`, sonst `verification_uri`).
- Die App registriert sich bei jedem Login per Dynamic Client Registration (RFC 7591) als öffentlicher Client ohne Geheimnis.
- Auth Code mit PKCE bleibt später ergänzbar, falls Authelia oder Authentik das Device-Grant nicht anbieten (P8, ungeprüft).

## Entscheidung 3: Token-Speicher

- `EncryptedSharedPreferences` mit Master-Key im Android Keystore (AES-256-GCM, vom System verwaltet).
- Gespeichert: Server-Adresse, Client-ID, Access-Token, Refresh-Token. Kein Passwort.
- `allowBackup=false` und leere Data-Extraction-Rules. Nichts geht in Cloud-Backup oder Geräteübertragung.
- Hinweis: `androidx.security:security-crypto` ist als veraltet markiert. Eine Alternative (Keystore-Schlüssel plus DataStore) bleibt offen und betrifft nur `SecretStore`.

## Entscheidung 4: Verhalten bei Sperre

- 401 vom JMAP-Endpunkt: genau ein Refresh-Versuch mit dem Refresh-Token, unter einem Mutex (Refresh-Token-Rotation).
- Refresh mit HTTP 400 oder 401: Tokens lokal löschen, zurück zum Login mit Hinweis.
- Ein zweites 401 nach erfolgreichem Refresh zählt ebenfalls als gesperrt.

## Entscheidung 5: Netz und Klartext

- Release: nur HTTPS (`network_security_config.xml`, `ServerPolicy`).
- Debug: Klartext nur zu `10.0.2.2`, `127.0.0.1` und `localhost` (`src/debug/res/xml`), zusätzlich `ServerPolicy(allowCleartext=true)` aus `BuildConfig.ALLOW_CLEARTEXT`.
- Adressen aus Serverantworten (Discovery, JMAP-Session) laufen durch dieselbe Prüfung. Nur im Debug-Build gegen einen lokalen Server werden lokale Hosts der Antwort auf die eingegebene Adresse gelegt (Stalwart nennt in der Session seine öffentliche Adresse).

## Entscheidung 6: Umfang

- Nur Klartext beim Schreiben, keine Anhänge beim Senden, kein Offline-Cache, keine Suche. Neue-Mails-Benachrichtigung per Polling (Entscheidung 8), kein Push.
- Lesen: Klartext bevorzugt. HTML nur in einem WebView ohne JavaScript, ohne Netzzugriff und mit CSP. Einzelheiten: Entscheidung 9 und 10.

## Entscheidung 7: Update über GitHub Releases

Geändert am 30.12.2026: Die Vorgabe „nur auf Nachfrage“ hat der Inhaber aufgehoben. Wann gesucht und installiert wird, regelt Entscheidung 11. Quelle, Prüfung und Folgen unten gelten weiter.

- Gewählt: manuelle Suche in der App. Quelle: `releases/latest` der GitHub-API ohne Token. Installation über den Android-Paketinstaller.
- Verworfen: Update über den eigenen Mail-Server, Play Store (12 Tester über 14 Tage nötig). Bis 30.12.2026 auch verworfen: automatische Hintergrundprüfung.

Gründe:
- Passt zu Entscheidung E7 (Verteilung über GitHub Releases).
- Kein Token im Gerät. Die App kennt keine Zugangsdaten zu GitHub.

Folgen:
- Das Repo (oder ein eigenes Release-Repo) muss öffentlich sein. Offen, hängt an E9 (Lizenz).
- Die App braucht `REQUEST_INSTALL_PACKAGES`. Der Nutzer erlaubt das Installieren einmalig in den Android-Einstellungen.
- Updates funktionieren nur mit festem Signierschlüssel. Geht der Schlüssel verloren, muss jede Installation neu aufgesetzt werden.
- Antworttexte werden auf dem IO-Thread gelesen (`Response.text()`). Auf dem Main-Thread wirft Android eine `NetworkOnMainThreadException`.

## Entscheidung 8: Benachrichtigungen per Polling (WorkManager) statt FCM

Stand: 17.12.2026.

- Gewählt: Hintergrundprüfung mit WorkManager (`PeriodicWork`, Abstand 15, 30 oder 60 Minuten, nur mit Netz). Ein Lauf holt die Posteingänge aller Konten (`unreadMails`), vergleicht mit den gemerkten Mail-IDs (`NewMailDetector`) und zeigt Benachrichtigungen.
- Verworfen: Push über Firebase Cloud Messaging (FCM).

Gründe:
- Datenschutz: FCM braucht einen Google-Dienst und eine Gerätekennung bei Google. Dazu müsste der Mailserver (oder ein Relais) Push-Nachrichten über Google schicken. Beides widerspricht dem Zweck eines eigenen Mailservers.
- Kein Google-Dienst nötig, die App läuft auch auf Geräten ohne Play-Dienste.
- Kein zusätzlicher Server und keine Push-Zugangsdaten im Betrieb.

Folgen:
- Verzögerung bis zu 15 Minuten (Minimum von WorkManager). Bei Doze oder Akkusparmodus später. Für schnellere Zustellung gibt es keinen sauberen Weg ohne Dauerverbindung.
- Spätere Option: JMAP-EventSource (RFC 8620, Abschnitt 7.3) in einem Vordergrunddienst. Das gibt Sofortmeldungen, kostet aber eine dauerhafte Verbindung und eine sichtbare Dauer-Benachrichtigung. Entscheidung offen.
- Der Worker teilt sich den Token-Speicher mit der Oberfläche. Die Refresh-Sperre (Mutex) gilt deshalb prozessweit (`SessionTokenSource`).
- Der erste Lauf je Konto meldet nichts (nur Zustand merken), damit nach der Anmeldung keine Altlasten aufpoppen.
- Auf dem Sperrbildschirm steht nur „Neue Nachricht“. Absender und Betreff erscheinen erst bei entsperrtem Gerät.
- WorkManager bringt `WAKE_LOCK`, `ACCESS_NETWORK_STATE`, `RECEIVE_BOOT_COMPLETED` und `FOREGROUND_SERVICE` in das Manifest (Normal-Berechtigungen).

## Entscheidung 9: Der Textteil hat Vorrang und wird aufbereitet

Geändert am 31.12.2026 durch den Inhaber: **Die HTML-Ansicht ist die Vorgabe**, in der App und am Rechner. Hat eine Mail einen HTML-Teil, erscheint er in der gehärteten Ansicht. Der aufbereitete Textteil erscheint, wenn es kein HTML gibt, oder über den Umschalter „Text-Ansicht“ (`chooseBodyView(text, html, preferText)`). Die Wahl gilt nur für die offene Mail. Die Härtung bleibt unverändert: kein JavaScript, kein Netz, keine Remote-Bilder. Der Text unten beschreibt den Stand davor und die Aufbereitung des Textteils, die weiter gilt.

Stand: 30.12.2026. Anlass: Mails sahen auf dem Handy zerhackt aus und Links waren nicht anklickbar.

- Gewählt: Hat eine Mail einen Textteil, zeigt die App ihn. `MailText.kt` bereitet ihn auf: Umbrüche zusammenfügen, Zitate als Ebene, Fußnoten-Links auflösen, Links erkennen. Hat die Mail beide Teile, steht darunter der Umschalter „Original-Ansicht (HTML)“. Nur-HTML-Mails gehen in die gehärtete Ansicht.
- Verworfen: HTML als Vorgabe. HTML mit eigenem Parser in Compose-Text umwandeln.

Gründe:
- Der Textteil ist ungefährlich: kein Rendering fremder Auszeichnung, keine Bilder, keine versteckten Ziele. Sicherheitspunkt 15 bleibt.
- Die Ursache der schlechten Darstellung war nicht der Textteil selbst, sondern seine harte Zeilenlänge (etwa 72 Zeichen, format=flowed wurde nicht aufgelöst). Das behebt die Aufbereitung.
- Die Logik ist reines Kotlin ohne Android. Die Desktop-App kann sie mitbenutzen. Unit-Tests decken sie ab.
- Ein eigener HTML-Parser wäre viel Code mit vielen Sonderfällen. Der WebView ist dafür da und ist schon gehärtet.

Folgen:
- Die Aufbereitung rät. Regeln: Zeilen mit Leerzeichen am Ende werden immer zusammengefügt. Ohne Leerzeichen nur, wenn die Mail keine Zeile über 100 Zeichen hat, die Zeile mindestens 60 Prozent der längsten Zeile füllt und das nächste Wort nicht mehr gepasst hätte. Listen, eingerückte Zeilen und der Signaturtrenner werden nie angefügt.
- Fußnoten werden nur aufgelöst, wenn der Block eindeutig ist (Zeile `Links:`, danach nur `[n] Adresse`, jedes Ziel erlaubt, jede Nummer im Text benutzt). Sonst bleibt alles stehen. Bei mehrwortigen Linktexten wird nur das letzte Wort zum Link.
- Gestaltung der Mail (Farben, Bilder, Tabellen) sieht der Nutzer nur in der Original-Ansicht, und dort ohne Bilder aus dem Netz.
- Offen für den Inhaber: Soll für bestimmte Absender oder generell HTML die Vorgabe sein? Heute nein.

## Entscheidung 10: Links nur nach Anzeige des Ziels

Stand: 30.12.2026.

- Gewählt: Ein Tipp auf einen Link öffnet nichts. Eine eigene Karte am unteren Rand (`LinkSheet`, kein System-Dialog) zeigt den Host und die vollständige Adresse. Erst „Öffnen“ übergibt an den Browser. „Kopieren“ legt die Adresse in die Zwischenablage. `mailto:` öffnet das eigene Schreiben-Fenster.
- Erlaubt sind nur `http`, `https` und `mailto` (`isAllowedLink`). Alles andere (`javascript:`, `intent:`, `file:`, `content:`, `tel:`) wird abgelehnt.
- Gilt gleich für Textansicht und HTML-Ansicht. Der WebView lädt nie selbst (`shouldOverrideUrlLoading` gibt immer `true` zurück) und meldet nur Ziele, die der Nutzer angetippt hat (`hasGesture`).

Gründe:
- Ein Linktext kann ein anderes Ziel vortäuschen, in HTML und nach dem Auflösen von Fußnoten auch im Text. Der Nutzer sieht das echte Ziel vor dem Öffnen.
- Der Host wird so gezeigt, wie der Browser ihn auflöst (Sonderzeichen-Domains als Punycode, Angaben vor `@` zählen nicht zum Host).
- `http` bekommt einen Warnhinweis.

Folgen:
- Ein Tipp mehr je Link. Das ist gewollt.
- Der Zustand (angetippter Link) liegt im `MailViewModel`. „Zurück“ schließt die Karte.

## Entscheidung 11: Automatische Update-Suche und automatisches Installieren

Stand: 30.12.2026. Vorgabe des Inhabers. Ersetzt „nur auf Nachfrage“ aus Entscheidung 7.

- Gewählt: zwei Schalter in den Einstellungen.
  - „Automatisch nach Updates suchen“, Vorgabe an. Tägliche Suche per WorkManager (`UpdateSync`, nur mit Netz, erster Lauf nach 24 Stunden) und eine stille Suche beim App-Start (höchstens einmal je Stunde). Ohne Token, über den vorhandenen `UpdateChecker`.
  - „Updates automatisch laden und installieren“, Vorgabe aus. Die Hintergrundsuche lädt die APK, prüft die SHA-256 und übergibt sie einer Installer-Sitzung (`UpdateInstaller`).
- Die manuelle Suche bleibt.
- Fund ohne automatisches Installieren: Hinweis über der Nachrichtenliste und Benachrichtigung „Update verfügbar“ mit der Versionsnummer, je Version einmal.

Installieren ohne Rückfrage:
- Android erlaubt das ab Version 12 über `USER_ACTION_NOT_REQUIRED`, wenn die App die Berechtigung `UPDATE_PACKAGES_WITHOUT_USER_ACTION` hat, sich selbst aktualisiert, die Signatur gleich ist und „Unbekannte Apps installieren“ erlaubt wurde. Das ist eine Bitte an das System, keine Zusage.
- Rückfall: Meldet Android „Bestätigung nötig“, öffnet die App die Rückfrage des Systems (App offen) oder zeigt die Benachrichtigung „Update bereit“ (Hintergrund). Android 8 bis 11 fragt immer.
- Scheitert das Laden, die Prüfsumme oder die Übergabe, bleibt es bei der Benachrichtigung „Update verfügbar“.

Gründe:
- Der Inhaber will, dass alle Anwendungen sich selbst aktuell halten. Sicherheitskorrekturen kommen so ohne Zutun an.
- Die Vorgabe „Installieren aus“ lässt dem Nutzer die Entscheidung, ob eine App sich ohne Rückfrage ändern darf.
- Die Absicherung bleibt die Signatur: Android nimmt nur eine APK mit dem Schlüssel der installierten App.

Folgen:
- Wer das GitHub-Konto und den Signierschlüssel hat, kann bei eingeschaltetem Schalter ohne Rückfrage Code auf die Geräte bringen. Der Schlüssel muss entsprechend geschützt sein.
- Die App fragt einmal täglich und bei Starts `api.github.com`. GitHub sieht dabei die IP-Adresse. Abschaltbar.
- Das Installieren beendet die App. Die Hintergrundsuche installiert deshalb nur, wenn die App nicht offen ist. Android startet die App danach nicht neu. Bis zum nächsten Öffnen prüft WorkManager weiter auf neue Mails (Zeitpläne legt `AppUpdatedReceiver` neu an).
- Der Download läuft auch über Mobilfunk (APK wenige Megabyte, Grenze 100 MB).
- Ohne erlaubte Benachrichtigungen gibt es keine Meldung. Dann zeigt nur der Hinweis in der App das Update.
- Ungeprüft auf Emulator und Gerät: Zeitplan, Meldungen, Installieren ohne Rückfrage, Rückfall. Siehe `sicherheit.md`, Punkte 44 bis 47.
