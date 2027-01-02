# CLAUDE.md — desktop-app

## Zweck
- Eigenes Mail-Programm für macOS und Windows aus einem Quelltext. Spricht JMAP direkt gegen den Stalwart-Server.
- Kotlin und Compose Multiplatform (Desktop). Gleiche Bausteine, Farben und Texte wie die Android-App.
- Einstieg: `README.md`. Entscheidungen: `docs/adr-desktop.md`. Sicherheit: `docs/sicherheit.md`.
- Die Ordner `../apple-desktop-app/` und `../windows-desktop-app/` verweisen hierher.

## Regeln
- Keine echten Zugangsdaten, keine echten Serveradressen im Repo. Vorgaben nur in `~/.config/openmail/desktop-defaults.properties`.
- Der Protokoll-Kern (JMAP, OAuth, Token-Erneuerung, Update-Prüfer, Oberflächenlogik) wird nicht kopiert. `build.gradle.kts` holt die Dateien beim Bauen aus `../android-app/` (Listen `sharedMain`, `sharedTest`). Änderungen am Kern gehören in die Android-Dateien und müssen dort ohne Android-Importe bleiben.
- Login nur per OAuth (Device Flow). Kein Passwortfeld in der App.
- Tokens nur im Schlüsselbund des Systems (`KeyringSecretStore`). Nie in eine Datei, nie in Logs. Ohne Schlüsselbund nur im Arbeitsspeicher.
- Pakete sprechen nur HTTPS. Klartext nur mit `-PallowCleartext=true` zu Loopback (Entwicklung).
- Updates: automatische Suche einmal am Tag (abschaltbar), automatisches Installieren nur mit eigenem Schalter (Vorgabe aus). Installiert wird nur ein Paket mit passender SHA-256. In Befehle (`SelfUpdate.kt`) nie Text aus Dateinamen einsetzen.
- Links aus Mails öffnen nie direkt: erst das volle Ziel zeigen (`askLink`, `openLink`), nur http, https, mailto.
- Anhänge werden gespeichert, nie von der App geöffnet. HTML-Mails zeichnet die App selbst (`HtmlBlocks.kt`): HTML-Ansicht ist Vorgabe, ohne Browser. Eingebettete Bilder kommen vom eigenen Mailserver. Bilder aus dem Internet lädt die App nur nach Klick auf „Bilder laden“, nur für die offene Mail, nur über HTTPS, ohne Anmeldung und Cookies (`loadRemoteImages`, Inhaber 02.01.2027). Sonst lädt die Ansicht nichts aus dem Netz.
- Systemmeldungen nennen nur die Anzahl neuer Mails. Keine Logs mit Tokens oder Mailinhalt (kein `println`, kein `printStackTrace`).
- Die App läuft je Benutzer nur einmal (Sperrdatei). Nicht entfernen: zwei Instanzen zerstören die Anmeldung (Token-Rotation).
- Zustand und Abläufe in `MailController`, nie in Composables. Reine Logik mit Test.
- Bauen und prüfen: `./gradlew test` (JDK 21). Unter Linux mit `LC_ALL=C.UTF-8`, weil Testnamen Umlaute enthalten.
- Ein fehlschlagender Test wird gefixt, nie abgeschwächt.
- `upgradeUuid` (Windows) und `bundleID` (macOS) in `build.gradle.kts` nie ändern.

## Offene Fragen
- Signatur (02.01.2027): liegt am Server an der JMAP-Identität und gilt für alle OpenMail-Apps des Postfachs. Gegen einen echten Stalwart ungeprüft (`Identity/set`).
- Bilder, „Leeren“ und Farbschema (02.01.2027) sind gebaut und per Test und Bildschirmfoto geprüft, auf macOS und Windows von Hand ungeprüft. Das Laden aus dem Internet ist nur im Code geprüft (kein HTTPS-Testserver).
- Signatur: Der Inhaber beschafft Apple Developer ID und Windows-Zertifikat (zugesagt am 31.12.2026). Schritte und Geheimnisse: `docs/signatur.md`. Bis dahin warnen beide Systeme beim ersten Start.
- Tests und Paketbau laufen im CI auf macOS und Windows. Dort von Hand ungeprüft: Installation, Schlüsselbund, Systemmeldungen, Update-Ablauf. Liste in `docs/sicherheit.md`.
- Gemeinsame Releases: Android sucht in `releases/latest` eine `.apk`, Desktop eine `.dmg` oder `.msi`. Ein Release braucht alle Pakete und eine gemeinsame Versionsnummer.
- macOS mit Intel-Prozessor: der CI-Lauf baut nur für Apple Silicon.
- Gemeinsamer Kern als eigenes Modul statt Dateiliste. Auch `MailController` und `MailViewModel` (Android) sind sich sehr ähnlich.
- Nicht enthalten wie bei Android: Suche, Offline-Cache, Anhänge beim Senden. Zusätzlich offen: Bildschirmfoto-Schutz, Hintergrundbilder und Farben des Absenders in HTML-Mails.
