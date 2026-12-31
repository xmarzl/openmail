# Stand mail-bridge

- Stand: 31.12.2026 (Bridge). Die Abschnitte ab „Entschieden am 05.12.2026“ sind der Stand vom 08.12.2026.
- Repo: `xmarzl/openmail`, Ordner `apple-mail-bridge/`. Die Bridge war seit dem 14.12.2026 pausiert. Der Inhaber hat die Arbeit am 31.12.2026 wieder verlangt.

## Bridge für macOS und Windows (31.12.2026)
- Ein Quelltext für beide Systeme. Systemabhängig sind nur `mailbridge-apple/src/system.rs` und `kern/src/ablage.rs`.
- Zwei Programme: `mailbridge` (Kommandozeile) und `mailbridge-dienst` (Autostart, unter Windows ohne Fenster).
- Befehle: `anmelden` (Code, Browser), `start`, `status`, `einrichtung`, `abmelden`, `passwort-neu`, `autostart an|aus|status`, `selbsttest`.
- IMAP für echte Mail-Programme: alle Ordner mit SPECIAL-USE, dauerhafte UIDs und UIDVALIDITY, FETCH mit BODYSTRUCTURE und Teilen, STORE, EXPUNGE, COPY, MOVE, APPEND, SEARCH, NOOP und IDLE mit Meldung neuer Mails. Liste: `mailbridge-apple/CLAUDE.md`.
- SMTP lokal mit AUTH PLAIN und AUTH LOGIN. Senden per JMAP, Kopie in „Gesendet“ ohne Doppel.
- Tokens im Schlüsselbund des Systems (Crate `keyring`). Nur eine Instanz je Benutzer. Gerätesperre löscht lokal.
- Geprüft:
  - 59 Unit-Tests (16 Kern, 43 Bridge), Clippy ohne Warnung für Linux und für das Ziel Windows.
  - End-zu-End gegen Stalwart v1.2.3: 5 Tests `test_bridge`, 9 Tests `test_bridge_imap` (imaplib, smtplib), 2 Tests `test_bridge_programme` (mbsync, curl). Alle 16 grün.
  - CI auf macOS und Windows: Bauen, Unit-Tests, Clippy, Schlüsselbund (`selbsttest`), Autostart anlegen und entfernen. macOS zusätzlich für Intel gebaut.
  - Messwerte und Läufe: `docs/pruefergebnisse.md`. Prüfliste: `docs/sicherheit-bridge.md`.
- Ungeprüft:
  - Apple Mail, Outlook, Thunderbird. Kein echtes Mail-Programm lief bisher an der Bridge.
  - Die Bridge selbst gegen einen Server unter macOS oder Windows (der Prüfaufbau läuft nur unter Linux).
  - Schlüsselbund und Autostart auf echten Geräten (nur im CI).
  - HTTPS zu einem echten Server. Große Postfächer. Lange Laufzeit.
- Bewusst nicht umgesetzt: lokales TLS (Begründung in `docs/sicherheit-bridge.md`).
- Anleitung für Nutzer: `docs/mail-programm-einrichten.md`.

## Entschieden am 05.12.2026
- E1: Weg B. Bridge plus Apps, volles Zielbild. Abweichung von der Empfehlung (Stufenplan A dann C).
- E2: Stalwart. Wie empfohlen.
- E3: JMAP. Wie empfohlen.
- E4: OAuth über Stalwart. Zusätzlich sollen Authelia und Authentik als externe Login-Dienste anbindbar sein. Neu: Prüfpunkt P8, ungeprüft.
- E5: Rust. Begründung des Auftraggebers: Performance. Abweichung von der Empfehlung (Go). Der lokale IMAP-Server ist Eigenbau, Reife von `imap-codec` und `imap-next` ungeprüft (P5).
- E7: Updates über GitHub Releases, das Projekt ist Open Source. Abweichung von der Empfehlung (Sparkle). Lizenzfragen neu zu bewerten.
- E8: Kein eigenes Webmail. Browser-Zugriff nur über extern angebundene Software. Abweichung von der Empfehlung (Bulwark).
- Bausteine in einem Repo als Unterordner, keine Git-Submodule: `mailserver`, `appmail-ios`, `appmail-android`, `desktopmail-apple`, `desktopmail-windows`, `mailbridge-apple`, `mailbridge-windows`. Noch nicht angelegt.
- Vorschlag für den gemeinsamen Rust-Kern: Ordner `kern` (Name nicht entschieden).
- Folgen und Begründungen: `docs/entscheidungen.md`, `docs/adr/`.

## Fertig
- Meilenstein 1: Entscheidungsgrundlage.
  - Recherche mit Quellen: `docs/recherche/` (7 Dateien).
  - Bedrohungsmodell: `docs/bedrohungsmodell.md`.
  - 5 ADRs, am 05.12.2026 entschieden: `docs/adr/`.
  - Roadmap mit Arbeitstagen: `docs/roadmap.md`.
  - Entscheidungen für den Auftraggeber: `docs/entscheidungen.md`.
- Meilenstein 2a: Prüfaufbau mit Stalwart im Container.
  - Start mit `make test` im Projektordner.
  - 8 automatische Tests. Alle 8 sind grün.
  - Der Lauf stoppt und entfernt seine Container selbst.
  - Ergebnisse je Prüfpunkt: `docs/pruefergebnisse.md`.
- Prüfung.
  - Meilenstein 1: 2 Reviews mit 11 Befunden. Alle 11 sind behoben.
  - Meilenstein 2a: 1 Review mit 6 Befunden. Alle 6 sind behoben.
- Entscheidungen vom 05.12.2026 in die Dokumente eingetragen (Paket E-05.12).
- Meilenstein 2b: Bridge-Kern als Kommandozeilen-Programm für macOS in Rust (08.12.2026).
  - Ordner `kern`: JMAP-Client, OAuth Device Flow, Ablage von Geheimnissen.
  - Ordner `mailbridge-apple`: lokaler IMAP- und SMTP-Dienst nur auf 127.0.0.1.
  - Start des Tests mit `make test-bridge`. 5 Tests. Alle 5 sind grün.
  - 21 Unit-Tests. Alle 21 sind grün. Keine Warnung von clippy.
  - Ein Test-Client liest und sendet je eine Mail über die Bridge.
  - Nach der Sperre des Geräts am Server scheitert der Zugriff über die Bridge.
  - Sicherheits-Review mit 3 Befunden. Alle 3 sind behoben.
  - Lizenzen der Abhängigkeiten: `docs/lizenzen-abhaengigkeiten.md`.
  - Rust liegt unter `~/.cargo/bin` und steht nicht im PATH.

## Ergebnis der Prüfpunkte
- P1 Gerät sperren per OAuth-Widerruf: bestanden. Das Token wird nach unter 1 Sekunde abgelehnt.
- P2 IMAP / POP3 / Submission / ManageSieve von außen zu: bestanden. Port 25 lehnt AUTH mit 503 ab.
- P3 Lesen und Senden per JMAP: bestanden.
- P4 Webmail-Login per Passkey: entfällt (E8).
- P5 Reife von `imap-codec` und `imap-next`: ungeprüft.
- P6 TOTP: teilweise bestanden. Passkey ist nicht prüfbar ohne Browser. Abschalten durch den Kunden nur über einen Weg als verboten belegt.
- P7 App-Passwort je Gerät über JMAP: bestanden. Die Sperre wirkt nach unter 1 Sekunde.
- P8 Login-Abgabe an externen OIDC-Dienst: ungeprüft (neu).
- Grenzen des Tests: ein Rechner / HTTP statt HTTPS / Test-Domain.

## Arbeitstage und Pflege (Einschätzung)
- Weg B nach der Entscheidung: 158 bis 240 Arbeitstage, davon 3 bis 5 erbracht.
- Pflege: 8 bis 14 Arbeitstage pro Monat.
- Die Zahlen für die 2 Desktop-Mail-Programme sind Einschätzung ohne Quelle.
- Ein Rust-Aufschlag ist nicht beziffert.

## Offen
- E6: Recovery bei verlorenem Passkey. Der Auftraggeber hat noch nicht entschieden.
- E9: Welche Open-Source-Lizenz. Empfehlung mit Vorbehalt in `docs/entscheidungen.md`. Keine Rechtsberatung.
- P5 und P8 sind ungeprüft.
- Update-Verfahren über GitHub Releases und Zugriff bei privatem Repo: ungeprüft.
- Windows-Signatur für ein Einzelunternehmen: ungeprüft.
- Übergang für iPhone, bis `appmail-ios` fertig ist: offen.
- Alle Arbeitstage sind Einschätzungen ohne Quelle.

## Grenzen der Bridge (31.12.2026)
- Kein lokales TLS zwischen Mail-Programm und Bridge (bewusst, `docs/sicherheit-bridge.md`).
- Kein echtes Mail-Programm geprüft.
- HTTPS zwischen Bridge und Server ist ungeprüft. Der Prüfaufbau läuft über HTTP.
- `imap-codec` ist als Alpha-Version 2.0.0-alpha.10 festgelegt (P5 in `docs/pruefergebnisse.md`). Es zieht `chrono` nach, das OSV als nicht mehr gepflegt führt.
- Nicht umgesetzt: CONDSTORE, QRESYNC, ESEARCH, SORT, THREAD, LITERAL+, BINARY, QUOTA, echtes SUBSCRIBE.
- IDLE fragt den Server alle 5 s, es gibt kein Push.
- SELECT liest IDs und Markierungen aller Mails eines Ordners. Mit sehr großen Ordnern ungemessen.
- Der JMAP-Filter `header` fand im Test keine Message-ID. SEARCH HEADER kann deshalb leer bleiben (nur für Message-ID gesehen, sonst ungeprüft).
- Kein Installationspaket, keine Signatur, keine Updates.
- Ein Postfach je Benutzer des Rechners.
- Behoben seit dem 08.12.2026: UIDs sind dauerhaft, STORE / IDLE / SEARCH und alle Ordner gehen, der Schlüsselbund lief im CI.

## Nächster Schritt
- Bridge auf einem echten Mac mit Apple Mail und auf einem echten Windows-Rechner mit Outlook und Thunderbird einrichten (`docs/mail-programm-einrichten.md`). Abweichungen festhalten und beheben.
- Danach: Installationspaket und Signatur (wie bei der Desktop-App), lokales TLS neu bewerten.
- P8 prüfen: Authelia und Authentik als externe Login-Dienste.
- Der Auftraggeber entscheidet E6 und E9.
