# CLAUDE.md — openmail

## Zweck
- Monorepo für OpenMail: Mail-Server (Stalwart im Docker) plus eigene Clients.
- Einstieg: `README.md`, danach `docs/projektwissen.md`.

## Regeln
- Jeder Ordner bekommt eine `CLAUDE.md` mit Zweck / Regeln / offenen Fragen.
- Keine echten Server, Postfächer oder Zugangsdaten. Nur Testdaten.
- Keine Secrets ins Repo. `.env` ist ignoriert, nur `.env.example` wird eingecheckt.
- Kein Git-Submodule. Ein Baustein = ein Unterordner.
- Commits klein halten. Ein Commit = ein abgeschlossener Schritt.
- Sprache der Dokumentation: Deutsch. Code, Bezeichner und Commit-Titel: Deutsch oder Englisch, je Baustein einheitlich.
- Server (`mailserver/`) hat Priorität 1, Android (`android-app/`) Priorität 2.
- Desktop (`desktop-app/`): ein Quelltext für macOS und Windows. Er holt den Protokoll-Kern beim Bauen aus `android-app/`. Kern-Dateien dort ohne Android-Importe halten.
- `apple-mail-bridge/` ist pausiert. Dort nichts ändern, außer ausdrücklich verlangt.
- Remote: `xmarzl/openmail` auf GitHub, öffentlich. GitHub-Zugriff und Push laufen über ein lokales Werkzeug des Inhabers, Anleitung nicht im Repo. Kein `gh auth login`, kein SSH.
