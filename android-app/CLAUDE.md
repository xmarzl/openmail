# CLAUDE.md — android-app

## Zweck
- Eigene Mail-App für Android. JMAP gegen den Stalwart-Server. Priorität 2.
- Einstieg: `README.md`. Entscheidungen: `docs/adr-jmap-client.md`. Sicherheit: `docs/sicherheit.md`.

## Regeln
- Keine echten Zugangsdaten. Nur Testserver aus `../mailserver/`.
- Login per OAuth über Stalwart (Device Flow). Kein Postfach-Passwort im Gerät.
- Release nur HTTPS. Klartext nur im Debug-Build zu Loopback und `10.0.2.2`.
- Keine Logs mit Tokens oder Mailinhalt. Keine Krypto selbst bauen.
- Keine `local.properties`, Keystores oder Passwörter ins Repo.
- Bauen und prüfen: `./gradlew assembleDebug testDebugUnitTest lint` (JDK 17+, `ANDROID_HOME` oder `local.properties`).
- `FLAG_SECURE` ist gesetzt: Bildschirmfotos sind schwarz, Emulator-Prüfung per `uiautomator dump`.
- Keine echten Serveradressen im Repo. Vorgaben nur in `~/.config/openmail/android-defaults.properties`.
- Release bauen nur mit `./release.sh <version>`. Signierschlüssel liegt in `~/.config/openmail/` und nie im Repo.
- Antworttexte nur über `Response.text()` lesen (IO-Thread), nie `body.string()` auf dem Main-Thread.
- Updates: automatische Suche höchstens täglich (`UpdateSync`, WorkManager) und beim App-Start, abschaltbar. Automatisches Laden und Installieren nur mit eigenem Schalter (Vorgabe aus). Manuelle Suche bleibt. Entscheidung des Inhabers vom 30.12.2026 (ADR Entscheidung 7 und 11). Installiert wird nur eine APK mit passender SHA-256. Benachrichtigung nennt nur die Version.
- Mailansicht: Die HTML-Ansicht hat Vorrang (Vorgabe des Inhabers vom 31.12.2026, ADR Entscheidung 9). Der Textteil wird in `MailText.kt` aufbereitet und erscheint ohne HTML-Teil oder über den Umschalter „Text-Ansicht“. HTML nur in der gehärteten Ansicht `SafeHtml`: kein JavaScript, CSP, kein Netz. Einzige Ausnahme (Inhaber, 02.01.2027): Nach Tipp auf „Bilder laden“ lädt die offene Mail Bilder über HTTPS, sonst nichts. Eingebettete Bilder kommen als `data:` vom eigenen Mailserver. Diese Regeln nie weiter lockern.
- Links öffnen nie direkt. Ein Tipp zeigt das vollständige Ziel (`LinkSheet`), erst „Öffnen“ verlässt die App. Nur http, https, mailto (`isAllowedLink`).
- Kern-Dateien für die Desktop-App (Liste in `../desktop-app/build.gradle.kts`) und `MailText.kt` bleiben ohne Android-Importe und ohne `BuildConfig`. Test-Hilfen mit Android-Bezug gehören nach `AndroidFakes.kt`, nicht nach `Fakes.kt`.
- Neue Mails: Polling per WorkManager (`MailSync`), kein Google-Push (ADR Entscheidung 8). Damit Android die Prüfung nicht aufschiebt, bietet die App die Ausnahme vom Akku-Sparen an (nur auf Tipp des Nutzers). Auf dem Sperrbildschirm nur „Neue Nachricht“, keine Mailinhalte in Benachrichtigungen oder Logs. Refresh-Sperre prozessweit (`SessionTokenSource`).
- Oberfläche: Startansicht ist der Posteingang des aktiven Kontos, Ordner und Einstellungen im seitlichen Menü (`ModalNavigationDrawer`), keine System-Dialoge oder Popups (Kontoauswahl, Intervall als eigene Bausteine). Reine Logik gehört nach `UiLogic.kt` oder `MailText.kt` mit Test. Auswahlzustand, Konten-Zahlen und der Zustand der Leseansicht (`ReadingUi`) nie in Composables halten, sondern im `MailViewModel`.
- Ein fehlschlagender Test wird gefixt, nie abgeschwächt.

## Offene Fragen
- Neue Leseansicht, Link-Bestätigung, HTML-Höhe und automatische Updates sind nur gebaut und per Unit-Test geprüft. Auf Emulator und Gerät ungeprüft (Liste in `docs/sicherheit.md`, Punkte 40 bis 47).
- Installieren ohne Rückfrage (Android 12+) hängt vom Gerät ab. Ungeprüft. Rückfall ist die Rückfrage des Systems.
- Update-Quelle muss öffentlich sein (Repo oder eigenes Release-Repo). Abhängig von E9 (Lizenz).
- Rust-Kern per UniFFI später? Entscheidung heute: JMAP nativ in Kotlin (ADR).
- Auth Code mit PKCE ergänzen, falls externe OIDC-Anbieter kein Device-Grant bieten (P8 ungeprüft).
