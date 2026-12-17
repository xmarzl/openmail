# CLAUDE.md — mailbridge-apple

## Zweck
- Kommandozeilen-Programm `mailbridge` für macOS. Baut auf `kern`.
- Befehle: `anmelden`, `starten`, `status`. Hilfe: `mailbridge hilfe`.
- Lokal: IMAP (Standard 127.0.0.1:18143) und SMTP (Standard 127.0.0.1:18125). Zum Server: nur JMAP.
- Test: `make test-bridge` (Prüfaufbau, Test `pruefaufbau/tests/test_bridge.py`).

## Regeln
- Dienste binden fest an 127.0.0.1. Ports frei wählbar ab 1024, Standard im Bereich 18100 bis 18199. Der verbotene Port wird abgelehnt.
- Lokaler Login: Postfach-Adresse plus Zufalls-Passwort je Installation (24 Byte CSPRNG). Vergleich in konstanter Zeit. Nach 3 Fehlversuchen endet die Verbindung, je Fehlversuch 1 s Pause.
- Das lokale Passwort wird genau einmal bei der Erzeugung auf stdout angezeigt. Sonst nie in Logs.
- Logs (stderr) nennen Ereignisse, nie Tokens oder Passwörter.
- IMAP nur lesend (SELECT antwortet READ-ONLY): CAPABILITY, NOOP, LOGOUT, LOGIN, LIST, SELECT/EXAMINE INBOX, FETCH, CLOSE. Sonst NO oder BAD.
- SMTP: EHLO, HELO, AUTH PLAIN, MAIL, RCPT, DATA, RSET, NOOP, QUIT. Senden per JMAP Upload, Email/import (Gesendet), EmailSubmission/set.
- Standard-Ablage ist der Schlüsselbund. Tests nutzen immer `--ablage speicher`.
- HTTP zum Test-Server nur mit `--erlaube-http`.

## Offene Fragen
- Lokales TLS/STARTTLS der Bridge fehlt. IMAP und SMTP laufen auf Loopback im Klartext. Andere Programme desselben Rechners könnten mitlesen (Bedrohungsmodell prüfen).
- UIDs sind nur Positionen. UIDVALIDITY wechselt bei jedem SELECT. Mail-Programme laden dadurch neu. Dauerhafte UIDs brauchen eine Zuordnung zu JMAP-IDs.
- Nicht unterstützt: andere Ordner, IDLE, SEARCH, STORE (Flags setzen), BODYSTRUCTURE, INTERNALDATE, APPEND. Echte Mail-Programme (Apple Mail, Thunderbird) brauchen davon mehrere. Nicht mit echten Programmen getestet.
- Python `imaplib` meldet bei SELECT auf READ-ONLY einen Fehler. Der Test nutzt deshalb EXAMINE.
- Signierung, Notarisierung, Start als Hintergrunddienst (launchd): nicht Teil dieses Pakets.
- Abmelden mit Widerruf (`/auth/revoke`) fehlt als Befehl.
