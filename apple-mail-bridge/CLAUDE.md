# CLAUDE.md — apple-mail-bridge

## Zweck
- Mail-Bridge für macOS und Windows aus einem Quelltext (Rust). Der Ordner heißt aus Gründen der Herkunft `apple-mail-bridge`.
- Fremde Mail-Programme (Apple Mail, Outlook, Thunderbird) sprechen IMAP und SMTP nur auf 127.0.0.1 mit der Bridge. Die Bridge spricht JMAP über HTTPS mit dem Stalwart-Server und meldet sich per OAuth (Device Flow) an.
- Ordner: `kern/` (JMAP, OAuth, Schlüsselbund), `mailbridge-apple/` (Programm `mailbridge` für beide Systeme), `pruefaufbau/` (Test-Stalwart im Container und Tests), `docs/` (Projektdokumente, auch für die anderen Bausteine).
- `../windows-mail-bridge/` verweist hierher.
- Einstieg: `docs/stand.md`. Bedienung: `docs/mail-programm-einrichten.md`. Sicherheit: `docs/sicherheit-bridge.md`.

## Regeln
- Regeln der Wurzel-`CLAUDE.md` gelten. Zusätzlich `docs/auftrag.md`.
- Ein Quelltext für macOS und Windows. Systemabhängiges nur in `mailbridge-apple/src/system.rs` und `kern/src/ablage.rs`.
- Der Code muss für Linux (Tests), macOS und Windows bauen. Prüfen: `make pruefen`, dazu `cargo clippy --target x86_64-pc-windows-gnu` (lokal mit mingw) oder der CI-Lauf.
- Ordner und Crate nicht umbenennen: Dokumente im ganzen Repo zeigen auf `apple-mail-bridge/docs/`.
- Keine echten Server / Postfächer / Zugangsdaten. Nur Testdaten (`example.test`). Keine Secrets ins Repo.
- Tokens nur im Schlüsselbund des Systems. Nie in Dateien, nie in Logs.
- Ein fehlschlagender Test wird gefixt, nie abgeschwächt.
- Tests: `make pruefen` (Unit-Tests, Clippy), `make test` (Prüfpunkte), `make test-bridge`, `make test-bridge-programme`. CI: `.github/workflows/bridge.yml`.

## Offene Fragen
- Echte Mail-Programme sind ungeprüft (Liste in `docs/sicherheit-bridge.md` und `docs/stand.md`).
- Signatur für macOS und Windows, Installationspaket, Updates: nicht Teil dieses Stands.
- Weitere Fragen: `docs/entscheidungen.md`.
