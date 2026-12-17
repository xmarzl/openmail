# CLAUDE.md — pruefaufbau/tests

## Zweck
- Automatische Tests gegen den Test-Stalwart: Login (OAuth Device Flow), Lesen und Senden per JMAP, Gerät sperren, P1, P2, P3, P6, P7, Port 8080.
- `hilfe.py`: HTTP, JMAP, OAuth, Docker, Ergebnisprotokoll. `test_pruefaufbau.py`: die Tests in Reihenfolge ihrer Nummern.
- `test_bridge.py` (M2b, Aufruf `make test-bridge`): startet die Bridge mit `--ablage speicher`, bestätigt den Device Flow über `/api/auth`, liest über Bridge-IMAP, sendet über Bridge-SMTP, prüft falsches Passwort, Befehle vor LOGIN, Loopback (lsof) und Gerätesperre (`x:OAuthGrant/set destroy`).

## Regeln
- Nur Python-Standardbibliothek. Keine neuen Abhängigkeiten.
- Aufruf nur über `make test` oder `make test-bridge` (lauf.sh setzt Passwörter und Pfade, `PA_TESTS` wählt das Testmodul).
- Der Bridge-Test schreibt die Prozessnummer nach `PA_BRIDGE_PID`. Der Abbau in lauf.sh beendet die Bridge auch bei Fehlern. Nie den Schlüsselbund nutzen. Keine Bytecode-Ordner anlegen (`PYTHONDONTWRITEBYTECODE=1`).
- Technische Fehler lassen den Test scheitern. Fachliche Ergebnisse (P1, P2, P3, P6, P7) werden mit Messwert und Befehl protokolliert.
- Nichts überspringen. Was nicht prüfbar ist, steht mit Grund in `docs/pruefergebnisse.md`.
- Die verbotene Portnummer wird berechnet, nicht ausgeschrieben (Dateisuche K11).

## Offene Fragen
- TOTP-Code im IMAP- und SMTP-Login (Format) ist nicht getestet. Abschalten von TOTP durch das Konto nur über `x:Account/set` geprüft.
