# CLAUDE.md — docs/recherche

## Zweck
- Verdichtete Recherche zum Stand der Technik. Eine Datei je Fachthema.
- Dateien: `login-verfahren.md`, `mail-server.md`, `bridges-lizenzen.md`, `plattformen-verteilung.md`, `bedrohungen.md`.
- Grundlage für `docs/bedrohungsmodell.md`, `docs/adr/`, `docs/roadmap.md` und `docs/entscheidungen.md`.

## Regeln
- Jede Datei hat Kernaussagen mit Quelle (URL) und Abrufdatum ("abgerufen JJJJ-MM-TT").
- Jede Datei hat einen Abschnitt "Ungeprüft" mit Grund je Lücke.
- Ein Fakt je Zeile. Nichts erfinden. Ableitungen als "Ableitung" oder "Bewertung" markieren.
- Keine Namen von Personen oder Kunden. Keine Firmendaten.
- Keine Rechtsberatung. Rechtliches nur als Hinweis.
- Neue Fakten nur mit Quelle und Datum eintragen.

## Offene Fragen
- Widerspruch Stalwart Enterprise License: SELv1 (login-verfahren) gegen SELv2 (mail-server, bridges-lizenzen).
- Widerspruch JMAP-zu-IMAP-Proxy: vorhanden (mail-server) gegen nicht gefunden (bridges-lizenzen).
- Widerspruch OAuth-Draft-Stand: Draft-06 (login-verfahren) gegen Draft-08 (mail-server).
- Lücken je Datei stehen im Abschnitt "Ungeprüft".
