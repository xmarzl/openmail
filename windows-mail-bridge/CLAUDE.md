# CLAUDE.md — windows-mail-bridge

## Zweck
- Bridge für Windows: lokaler IMAP/SMTP-Dienst auf JMAP für fremde Mail-Programme (Outlook, Thunderbird).
- Der Quelltext liegt in `../apple-mail-bridge/`. macOS und Windows teilen sich einen Quelltext (Rust).
- Dieser Ordner bleibt als Verweis und für Dinge, die nur Windows betreffen.

## Regeln
- Code nur in `../apple-mail-bridge/`. Hier kein zweiter Quelltext.
- Bauen: `cargo build --release` in `../apple-mail-bridge/` unter Windows, oder der CI-Lauf `.github/workflows/bridge.yml` (Artefakt `mailbridge-windows-x64`).
- Zwei Programme: `mailbridge.exe` (Kommandozeile) und `mailbridge-dienst.exe` (Autostart ohne Fenster). Beide gehören in denselben Ordner.
- Tokens liegen im Windows Credential Manager (Anmeldeinformationsverwaltung, Einträge „OpenMail Bridge“).
- Datenordner: `%LOCALAPPDATA%\OpenMail\Bridge` (Einstellungen, UID-Zuordnung, Protokoll; keine Geheimnisse).
- Autostart: `mailbridge autostart an` schreibt einen Eintrag unter `HKCU\Software\Microsoft\Windows\CurrentVersion\Run` (nur für den Benutzer, ohne Adminrechte).
- Einrichtung von Outlook und Thunderbird: `../apple-mail-bridge/docs/mail-programm-einrichten.md`.

## Offene Fragen
- Windows-Signatur für ein Einzelunternehmen (ADR 0005). Ohne Signatur warnt SmartScreen beim ersten Start.
- Installationspaket (MSI) fehlt. Heute: zwei `.exe` aus dem CI-Lauf.
- Auf einem echten Windows-Rechner ungeprüft: Outlook, Start bei der Anmeldung, Verhalten der Windows-Firewall (die Bridge lauscht nur auf 127.0.0.1).
- Im CI auf Windows geprüft: Bauen, Unit-Tests, Clippy, Credential Manager (`selbsttest`), Autostart-Eintrag anlegen und entfernen.
- Der Prüfaufbau mit Stalwart läuft nur unter Linux. Die Bridge selbst lief unter Windows nie gegen einen Server.
