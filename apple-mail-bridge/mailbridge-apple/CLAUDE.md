# CLAUDE.md — mailbridge-apple

## Zweck
- Das Programm der Bridge für macOS und Windows. Ein Quelltext, zwei Programme:
  - `mailbridge`: Kommandozeile.
  - `mailbridge-dienst`: dieselbe Bridge für den Autostart (`start --protokoll`), unter Windows ohne Konsolenfenster.
- Befehle: `anmelden`, `start` (alt: `starten`), `status`, `einrichtung`, `abmelden`, `passwort-neu`, `autostart an|aus|status`, `selbsttest`, `version`, `hilfe`.
- Lokal: IMAP (Standard 127.0.0.1:18143) und SMTP (Standard 127.0.0.1:18125). Zum Server: nur JMAP.
- IMAP: CAPABILITY, NOOP, CHECK, LOGOUT, LOGIN, AUTHENTICATE PLAIN, ID, NAMESPACE, ENABLE (schaltet nichts ein), LIST, LSUB, STATUS, SELECT, EXAMINE, CREATE, DELETE, RENAME, SUBSCRIBE, APPEND, IDLE, CLOSE, UNSELECT, EXPUNGE, UID EXPUNGE, FETCH, STORE, SEARCH, COPY, MOVE (jeweils auch mit UID).
- FETCH: UID, FLAGS, INTERNALDATE, RFC822.SIZE, ENVELOPE, BODY, BODYSTRUCTURE, RFC822, RFC822.HEADER, RFC822.TEXT, BODY[...] und BODY.PEEK[...] mit HEADER, TEXT, HEADER.FIELDS, HEADER.FIELDS.NOT, Teilnummern, MIME und Teilbereich `<Start.Länge>`.
- SMTP: EHLO, HELO, AUTH PLAIN, AUTH LOGIN, MAIL, RCPT, DATA, RSET, NOOP, QUIT.
- Tests: `make pruefen`, `make test-bridge`, `make test-bridge-programme`.

## Regeln
- Dienste binden fest an 127.0.0.1. Gegenstellen außerhalb von Loopback werden zusätzlich abgewiesen. Ports ab 1024, Standard im Bereich 18100 bis 18199. Der verbotene Port wird abgelehnt.
- Lokaler Login: Postfach-Adresse plus Zufalls-Passwort je Installation (24 Byte CSPRNG). Nie das Postfach-Passwort. Vergleich in konstanter Zeit.
- Fehlversuche: Pause 1 bis 5 s je Versuch (wächst über alle Verbindungen, `kern::lokal::Bremse`). Nach 3 Fehlversuchen endet die Verbindung.
- Grenzen: 40 IMAP- und 8 SMTP-Verbindungen. Vor der Anmeldung höchstens 16 KB Eingabe und 1 KB je Literal. Danach 26 MB je Literal, 30 MB je Befehl. SMTP-Zeile 1000 Byte, Mail 25 MB.
- Das lokale Passwort zeigt die Bridge bei der Erzeugung und mit `einrichtung` auf stdout. Nie in Logs oder in der Protokolldatei.
- Meldungen (`melde!`) nennen Ereignisse, nie Tokens, Passwörter oder Mailinhalt.
- Nur eine Instanz je Benutzer: Sperrdatei `bridge.lock` im Datenordner. Auch `anmelden`, `abmelden` und `passwort-neu` nehmen die Sperre.
- Datenordner (`system::datenordner`): `einstellungen.json` (Server, Gerätename, Ports), `uids.json` (JMAP-ID zu UID), `bridge.lock`, `bridge.log`. Darin nie Tokens, Passwörter oder Mailinhalt.
- UIDs werden nie neu vergeben. `uids.json` weg oder unlesbar heißt neue UIDVALIDITY.
- Gerätesperre am Server: Befehle antworten NO (SMTP 554), IDLE endet mit BYE. Der Kern löscht die Anmeldedaten, die Bridge `uids.json`.
- `--erlaube-http` wird nie gespeichert. Es muss bei jedem Aufruf dabeistehen (nur Prüfaufbau).
- Standard-Ablage ist der Schlüsselbund. Tests nutzen immer `--ablage speicher` und `--datenordner`.
- CAPABILITY nennt nur, was umgesetzt ist.
- `imap-codec` liest nur die Befehle. Antworten schreibt `ausgabe.rs` selbst. Antworttexte nur ASCII.

## Offene Fragen
- Kein lokales TLS (bewusste Entscheidung, Begründung in `docs/sicherheit-bridge.md`).
- Mit Apple Mail, Outlook und Thunderbird ungeprüft. Geprüft mit imaplib, smtplib, mbsync und curl.
- Nicht umgesetzt: CONDSTORE, QRESYNC, ESEARCH, SORT, THREAD, LITERAL+, BINARY, QUOTA, ACL, echtes SUBSCRIBE (alle Ordner gelten als abonniert), STARTTLS, UTF8=ACCEPT, SMTP PIPELINING, SMTPUTF8.
- IDLE fragt den Server alle 5 s (kein Push). Je Verbindung im IDLE eine kleine Anfrage alle 5 s.
- Große Ordner: SELECT liest IDs und Markierungen aller Mails (250 je Anfrage). Mit über 10 000 Mails ungemessen.
- BODYSTRUCTURE lädt die ganze Mail. Für lange Listen holen Mail-Programme meist nur HEADER.FIELDS; das geht ohne Download.
- `\Recent` gibt es nicht (immer 0).
- Autostart: im CI eingerichtet und entfernt. Der Start bei einer echten Anmeldung am Rechner ist ungeprüft.
