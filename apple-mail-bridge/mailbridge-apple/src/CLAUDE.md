# CLAUDE.md — mailbridge-apple/src

## Zweck
- `lib.rs`: Befehle, Optionen, Einstellungen, Start der Dienste. `main.rs` und `dienst.rs`: die zwei Programme.
- `system.rs`: alles Systemabhängige (Datenordner, Sperre, Browser, Autostart).
- `imap.rs`: Verbindung und Befehle. `ausgabe.rs`: Kodierung der Antworten. `suche.rs`: SEARCH. `ordner.rs`: Ordnernamen und LIST-Muster. `utf7.rs`: Ordnernamen in modified UTF-7.
- `mime.rs`: Zerlegung einer Mail für BODYSTRUCTURE und BODY[Teil]. `uids.rs`: dauerhafte UIDs.
- `smtp.rs`: lokaler SMTP-Dienst. `protokoll.rs`: Meldungen und Protokolldatei.

## Regeln
- Siehe `mailbridge-apple/CLAUDE.md`.
- Abfragen des Betriebssystems (`cfg`) nur in `system.rs`, `dienst.rs` (Fenster unter Windows) und `kern/src/ablage.rs`.
- Der verbotene Port steht nie als Zahl im Code (Dateisuche K11), er wird berechnet.
- Programme des Systems (`open`, `rundll32`, `reg`, `launchctl`) bekommen Werte als einzelne Argumente, nie über eine Shell.
- `mime.rs` dekodiert nichts und begrenzt Tiefe (12) und Zahl der Teile (2000). Kaputte Mails dürfen nie zum Absturz führen (Test).
- Neue IMAP-Befehle brauchen einen Test in `pruefaufbau/tests/test_bridge_imap.py` mit Gegenprobe per JMAP.

## Offene Fragen
- Siehe `mailbridge-apple/CLAUDE.md`.
