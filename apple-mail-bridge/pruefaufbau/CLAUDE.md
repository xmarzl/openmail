# CLAUDE.md — pruefaufbau

## Zweck
- Prüfaufbau M2a: Stalwart als Test-Mail-Server im Container, mit automatischen Tests für die Prüfpunkte P1, P2, P3, P6, P7.
- Start: `make test` im Projektordner. Ergebnisse stehen in `docs/pruefergebnisse.md`.
- Bridge-Tests gegen denselben Server: `make test-bridge` (imaplib, smtplib) und `make test-bridge-programme` (mbsync, curl).
- Läuft lokal mit Docker und im CI (`.github/workflows/bridge.yml`, Ubuntu).
- Dateien: `compose.yml` (Container), `lauf.sh` (Ablauf, Abbau immer), `einrichten.py` (Domain, Listener, Konten), `tests/` (Tests).

## Regeln
- Port 8080 nie belegen. HTTP-Listener liegt auf `PA_HTTP_PORT` (Standard 18480). Alle Host-Ports nur auf 127.0.0.1 im Bereich 18000-18999.
- Image mit festem Tag und Digest. Alle Container, Volumes und das Netz mit Label `projekt=mail-bridge`.
- Nur Testdaten (Domain `example.test`). Passwörter entstehen je Lauf in `lauf.sh` und stehen nur in der Prozess-Umgebung. Nichts davon in Dateien.
- Container und Volumes werden nach jedem Lauf entfernt (`trap` in `lauf.sh`). Notfalls `make aufraeumen`.
- Kein Programm mit Fenster, kein Browser. Device Flow läuft über die Schnittstelle der Freigabeseite (`/api/auth`, intern, an v1.2.3 gebunden).
- Krypto nie selbst bauen. Alle Anmelde- und Token-Vorgänge macht Stalwart. Einzige Ausnahme: Die TOTP-Rechnung nach RFC 6238 in `tests/hilfe.py` (Standardbibliothek `hmac`, nur Testwerkzeug, kein Produktcode).
- Fachliche Prüfpunkte nur protokollieren (`hilfe.ergebnis`), nicht zurechtbiegen.
- `PA_TESTS` nennt ein oder mehrere Testmodule (durch Leerzeichen getrennt). Jedes Bridge-Modul startet seine eigene Bridge nacheinander auf denselben Ports.

## Offene Fragen
- Die Bridge-Tests laufen nur unter Linux und macOS (Docker, `lsof`). Unter Windows läuft die Bridge nie gegen den Test-Server.
- `make test` und `make test-bridge` brauchen `lsof`, `make test-bridge-programme` braucht `mbsync` (Paket isync) und `curl` mit IMAP.
- Läuft der Container ohne Internet? Der erste Start lädt WebUI und Spam-Regeln von GitHub (nicht geprüft ohne Netz).
- Passkey (P6) ist ohne Browser und WebAuthn nicht automatisierbar.
- Port-Prüfung im Docker-Netz nutzt einen zweiten Container. Ein echter Zugriff von einem anderen Rechner im LAN ist nicht abgedeckt.
