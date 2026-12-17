# CLAUDE.md — mailserver

## Zweck
- Stalwart Mail-Server als fertiges Docker-Setup. Priorität 1.
- Ziel: `docker compose up -d` auf dem Server startet den Mail-Server vollständig eingerichtet.
- Grundlage: `../apple-mail-bridge/pruefaufbau/` (Stalwart v1.2.3, Test-Setup).

## Regeln
- Image mit festem Tag und Digest.
- Keine Secrets im Repo. Passwörter kommen aus `.env` (nur `.env.example` eingecheckt).
- IMAP, POP3, ManageSieve nach außen geschlossen. JMAP über HTTPS.
- Container, Volumes und Netze mit Label `projekt=openmail`.

## Offene Fragen
- Stehen in `../docs/projektwissen.md`.
