# Stand mail-bridge

- Stand: 05.12.2026
- Lauf: Stufe L
- Branch lokal und auf GitHub: `worktree-mail-bridge-m1`
- Das GitHub-Repo ist derzeit privat.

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

## Grenzen des Bridge-Kerns
- Kein lokales TLS zwischen Mail-Programm und Bridge.
- UIDs sind nicht dauerhaft.
- Es fehlen IMAP-Befehle wie STORE / IDLE / SEARCH und weitere Ordner.
- Getestet ist nur mit einem Python-Client. Ein echtes Mail-Programm ist ungeprüft.
- HTTPS zwischen Bridge und Server ist ungeprüft. Der Prüfaufbau läuft über HTTP.
- Der macOS-Schlüsselbund lief in keinem Test.
- `imap-codec` ist als Alpha-Version 2.0.0-alpha.10 festgelegt (P5 in `docs/pruefergebnisse.md`).
- Der Test zur überlangen SMTP-Zeile kann laut Review gelegentlich scheitern. Grund: Die Bridge schließt direkt nach der Antwort 500.

## Nächster Schritt
- Bridge für ein echtes Mail-Programm ausbauen: fehlende IMAP-Befehle / dauerhafte UIDs / lokales TLS.
- P8 prüfen: Authelia und Authentik als externe Login-Dienste.
- Der Auftraggeber entscheidet E6 und E9.
