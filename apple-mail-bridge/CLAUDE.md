# CLAUDE.md — mail-bridge

## Zweck
- Sicherer Zugriff auf Kunden-Mail-Server ohne offenes IMAP und POP3.
- Bausteine (Entscheidung vom 05.12.2026, alle in einem Repo als Unterordner, noch nicht angelegt):
  - `mailserver`: Stalwart.
  - `mailbridge-apple`, `mailbridge-windows`: Bridge für fremde Mail-Programme.
  - `desktopmail-apple`, `desktopmail-windows`: eigenes Mail-Programm, JMAP direkt.
  - `appmail-ios`, `appmail-android`: eigene Mail-Apps.
  - Kein eigenes Webmail.
  - Kern in Rust. Ordner `kern` ist ein Vorschlag.
- Privates Projekt des Auftraggebers, Open Source (Lizenz offen, E9).
- Einstieg: `docs/auftrag.md`. Stand: `docs/stand.md`.

## Regeln
- Erst `docs/auftrag.md` lesen. Die Regeln dort gelten für jede Session.
- Jeder Ordner bekommt eine `CLAUDE.md` mit Zweck / Regeln / offenen Fragen.
- Keine echten Server / Postfächer / Zugangsdaten. Nur Testdaten.
- Keine Secrets ins Repo.
- Remote `xmarzl/mail-bridge` ist privat. GitHub-Zugriff und Push laufen über ein lokales Werkzeug des Inhabers, Anleitung nicht im Repo.

## Offene Fragen
- Stehen in `docs/entscheidungen.md`.
