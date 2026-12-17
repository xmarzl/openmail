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
- Updates laufen nur auf Nachfrage (`UpdateChecker`). Keine Hintergrundprüfung für Updates.
- Neue Mails: Polling per WorkManager (`MailSync`), kein Google-Push (ADR Entscheidung 8). Auf dem Sperrbildschirm nur „Neue Nachricht“, keine Mailinhalte in Benachrichtigungen oder Logs. Refresh-Sperre prozessweit (`SessionTokenSource`).
- Oberfläche: Startansicht ist der Posteingang des aktiven Kontos, Ordner und Einstellungen im seitlichen Menü (`ModalNavigationDrawer`), keine System-Dialoge oder Popups (Kontoauswahl, Intervall als eigene Bausteine). Reine Logik gehört nach `UiLogic.kt` mit Test. Auswahlzustand und Konten-Zahlen nie in Composables halten, sondern im `MailViewModel`.
- Ein fehlschlagender Test wird gefixt, nie abgeschwächt.

## Offene Fragen
- Update-Quelle muss öffentlich sein (Repo oder eigenes Release-Repo). Abhängig von E9 (Lizenz).
- Rust-Kern per UniFFI später? Entscheidung heute: JMAP nativ in Kotlin (ADR).
- Auth Code mit PKCE ergänzen, falls externe OIDC-Anbieter kein Device-Grant bieten (P8 ungeprüft).
