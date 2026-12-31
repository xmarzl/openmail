# CLAUDE.md — kern/src

## Zweck
- Quelltext der Bibliothek `kern`. Überblick und Regeln in `kern/CLAUDE.md`.

## Regeln
- Unit-Tests je Modul (`cargo test --workspace --locked`). Kein Test braucht Netz oder Schlüsselbund.
- Clippy ohne Warnungen (`cargo clippy --workspace --all-targets -- -D warnings`), auch für das Ziel Windows.
- JMAP-Aufrufe in Stücken (250 Mails je Email/get und Email/set, 50 je Email/import).

## Offene Fragen
- Keine eigenen. Siehe `kern/CLAUDE.md`.
