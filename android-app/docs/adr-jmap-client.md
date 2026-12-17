# ADR: JMAP-Client und Login der Android-App

Stand: 14.12.2026. Entscheidung der Android-Session.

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
- Lesen: Klartext bevorzugt. HTML nur in einem WebView ohne JavaScript, ohne Netzzugriff und mit CSP.

## Entscheidung 7: Update auf Nachfrage über GitHub Releases

- Gewählt: manuelle Suche in der App. Quelle: `releases/latest` der GitHub-API ohne Token. Installation über den Android-Paketinstaller.
- Verworfen: automatische Hintergrundprüfung (Vorgabe des Inhabers: nur auf Nachfrage), Update über den eigenen Mail-Server, Play Store (12 Tester über 14 Tage nötig).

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
