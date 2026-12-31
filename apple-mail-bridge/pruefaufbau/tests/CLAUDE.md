# CLAUDE.md — pruefaufbau/tests

## Zweck
- Automatische Tests gegen den Test-Stalwart: Login (OAuth Device Flow), Lesen und Senden per JMAP, Gerät sperren, P1, P2, P3, P6, P7, Port 8080.
- `hilfe.py`: HTTP, JMAP, OAuth, Docker, Ergebnisprotokoll. `test_pruefaufbau.py`: die Tests in Reihenfolge ihrer Nummern.
- `bridge_start.py`: startet die Bridge für alle Bridge-Tests (`--ablage speicher`, eigener Datenordner je Lauf, `--kein-browser`).
- `test_bridge.py` (M2b, Aufruf `make test-bridge`): startet die Bridge mit `--ablage speicher`, bestätigt den Device Flow über `/api/auth`, liest über Bridge-IMAP, sendet über Bridge-SMTP, prüft falsches Passwort, Befehle vor LOGIN, Loopback (lsof) und Gerätesperre (`x:OAuthGrant/set destroy`).
- `test_bridge_imap.py` (Aufruf `make test-bridge`): 9 Tests für die IMAP-Befehle echter Mail-Programme mit imaplib und smtplib: Ordner, dauerhafte UIDs, FETCH mit BODYSTRUCTURE und Teilen, STORE, SEARCH, COPY, MOVE, EXPUNGE, APPEND, Senden ohne Doppel, NOOP und IDLE, Anmeldung und Grenzen. Gegenprobe jeweils per JMAP.
- `test_bridge_programme.py` (Aufruf `make test-bridge-programme`): mbsync gleicht ein Maildir in beide Richtungen ab, curl liest.

## Regeln
- Nur Python-Standardbibliothek. Keine neuen Abhängigkeiten. Ausnahme: `test_bridge_programme.py` ruft die Programme `mbsync` und `curl` auf und scheitert, wenn sie fehlen.
- Gegenproben am Server ohne Textsuche (`filter: subject`): der Index des Servers hinkt neuen Mails nach. Mails per `Email/query` ohne Filter holen und im Test vergleichen.
- `$hasattachment` und `$hasnoattachment` setzt Stalwart selbst. Vergleiche von Markierungen lassen sie aus.
- Das lokale Passwort der Bridge steht nur im Speicher des Tests und in der Umgebung von Kindprozessen, nie in einer Datei.
- Aufruf nur über `make test` oder `make test-bridge` (lauf.sh setzt Passwörter und Pfade, `PA_TESTS` wählt das Testmodul).
- Der Bridge-Test schreibt die Prozessnummer nach `PA_BRIDGE_PID`. Der Abbau in lauf.sh beendet die Bridge auch bei Fehlern. Nie den Schlüsselbund nutzen. Keine Bytecode-Ordner anlegen (`PYTHONDONTWRITEBYTECODE=1`).
- Technische Fehler lassen den Test scheitern. Fachliche Ergebnisse (P1, P2, P3, P6, P7) werden mit Messwert und Befehl protokolliert.
- Nichts überspringen. Was nicht prüfbar ist, steht mit Grund in `docs/pruefergebnisse.md`.
- Die verbotene Portnummer wird berechnet, nicht ausgeschrieben (Dateisuche K11).

## Offene Fragen
- Kein Test startet die Bridge neu: mit `--ablage speicher` geht die Anmeldung beim Beenden verloren. Dauerhafte UIDs über einen Neustart prüft nur der Unit-Test `uids.rs`.
- Kein Test mit Apple Mail, Outlook oder Thunderbird.
- TOTP-Code im IMAP- und SMTP-Login (Format) ist nicht getestet. Abschalten von TOTP durch das Konto nur über `x:Account/set` geprüft.
