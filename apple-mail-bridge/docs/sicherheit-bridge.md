# Sicherheits-Prüfliste Bridge (macOS und Windows)

Stand: 31.12.2026. Ergebnis je Punkt mit Beleg. „Geprüft“ heißt: gesehen oder getestet, nicht angenommen.
Entwickelt und End-zu-End geprüft unter Linux gegen Stalwart v1.2.3. Bauen, Unit-Tests, Clippy, Schlüsselbund und Autostart liefen zusätzlich auf macOS und Windows im CI (GitHub Actions). „Ungeprüft (Gerät)“ heißt: braucht einen echten Mac oder Windows-Rechner mit einem echten Mail-Programm.
Das Bedrohungsmodell steht in `bedrohungsmodell.md` (lokaler Angreifer: A13).

| # | Punkt | Ergebnis | Beleg |
|---|---|---|---|
| 1 | Dienste nur auf Loopback | Geprüft | `binden` in `lib.rs` nimmt fest 127.0.0.1, die Adresse ist nicht einstellbar. Gegenstellen außerhalb von Loopback weist `annehmen` zusätzlich ab. Test `test_bridge.test_04`: laut `lsof` lauschen nur 127.0.0.1:18143 und 127.0.0.1:18125, die LAN-Adresse ist zu. Auf `::1` lauscht die Bridge nicht. |
| 2 | Lokales Passwort statt Postfach-Passwort | Geprüft | 24 Byte aus dem CSPRNG von aws-lc-rs je Installation. Test `test_bridge_imap.test_09`: das Postfach-Passwort wird an der Bridge abgelehnt. Die Bridge kennt das Postfach-Passwort nie (Device Flow). |
| 3 | Vergleich in konstanter Zeit | Geprüft (Code) | `Zugang::pruefen`: SHA-256 beider Werte, Vergleich mit `verify_slices_are_equal` (aws-lc-rs). Unit-Test. Laufzeit nicht gemessen. |
| 4 | Fehlversuche werden gebremst | Geprüft | Pause 1 bis 5 s je Fehlversuch, wächst über alle Verbindungen (`Bremse`, Unit-Test). Nach 3 Fehlversuchen endet die Verbindung (Test `test_09`: 3 Versuche dauern mindestens 3 s, dann BYE). Das richtige Passwort wird nie ausgesperrt. |
| 5 | Tokens nur im Schlüsselbund | Geprüft (CI), Ungeprüft (Gerät) | Crate `keyring` 3.6.3: macOS Keychain, Windows Credential Manager. `mailbridge selbsttest` schreibt, liest und löscht dort einen Testeintrag (kurz und 2560 Zeichen): im CI auf macOS und Windows grün. Eine Datei als Ablage gibt es nicht. Ungeprüft: Nachfrage des macOS-Schlüsselbunds bei einem unsignierten Programm auf einem echten Mac, Verhalten nach einem Update des Programms. |
| 6 | Keine Geheimnisse in Dateien | Geprüft | Test `test_bridge_imap.test_02`: alle Dateien im Datenordner ohne lokales Passwort, Token, Betreff. Unit-Tests: `einstellungen.json` und `uids.json` enthalten nur Server, Ports, IDs und Zahlen. |
| 7 | Keine Geheimnisse in Logs | Geprüft (Code) | `Geheim` zeigt in Debug `***`. Fehlertexte nennen Statuscodes und Fehlerarten. Meldungen der Bridge nennen Ereignisse. Das lokale Passwort geht nur nach stdout (`anmelden`, `einrichtung`, `passwort-neu`), nie in `bridge.log`. Kein automatischer Test durchsucht die Protokolldatei. |
| 8 | Refresh-Token-Rotation unter Sperre | Geprüft (Code) | `Verbindung::token` erneuert unter einem Mutex und legt das neue Token sofort ab. Kein eigener Test mit zwei gleichzeitigen Erneuerungen. |
| 9 | Nur eine Instanz je Benutzer | Geprüft | Sperrdatei `bridge.lock` mit Dateisperre des Systems (Unit-Test `sperre_nur_einmal`, läuft im CI auf macOS und Windows). Auch `anmelden`, `abmelden`, `passwort-neu` nehmen sie. Ungeprüft: zweiter Start von Hand auf einem Gerät. |
| 10 | Gerätesperre am Server | Geprüft | Test `test_bridge.test_05`: Admin löscht die Anmeldung. IMAP SELECT antwortet NO nach unter 1 s, SMTP DATA 554, `uids.json` ist gelöscht, eine andere Anmeldung desselben Kontos bleibt gültig. Der Kern löscht Refresh-Token, Client-ID, Konto und lokales Passwort aus der Ablage (Unit-Test `alles_loeschen`; im End-zu-End-Test liegt die Ablage im Arbeitsspeicher). |
| 11 | Abmelden widerruft und löscht | Geprüft (Code) | `abmelden` ruft `/auth/revoke` und löscht lokal in jedem Fall. Kein End-zu-End-Test für den Befehl (der Widerruf selbst ist P1 im Prüfaufbau). |
| 12 | Eingaben begrenzt | Geprüft | Test `test_09`: 40 000 Byte vor der Anmeldung enden mit BYE, ein Literal von 99 999 999 Byte wird mit BAD abgelehnt und die Verbindung bleibt nutzbar, von 48 gleichzeitigen Verbindungen werden die über 40 abgewiesen. `test_bridge.test_03`: Literal über 1 KB vor LOGIN, SMTP-Zeile über 1000 Byte. Grenzen: `mailbridge-apple/CLAUDE.md`. |
| 13 | Kaputte Mails und Befehle | Geprüft (Umfang begrenzt) | Unit-Tests: kaputte MIME-Strukturen, 200-fach verschachtelte Mail (Tiefe auf 12 begrenzt), unlesbare Befehle (BAD, nach 20 in Folge BYE). Kein Fuzzing des eigenen Codes. `imap-codec` ist laut Projekt fuzz-getestet (`recherche/bridges-lizenzen.md`). |
| 14 | Keine eigene Krypto | Geprüft (Code) | Zufall, SHA-256, Vergleich und TLS aus aws-lc-rs und rustls. `mime.rs` und `utf7.rs` sind Formate, keine Krypto. |
| 15 | Nur HTTPS zum Server | Geprüft | Unit-Tests in `netz.rs`: HTTP nur mit `--erlaube-http` und nur zu Loopback, fremder Host oder Port abgelehnt, Weiterleitung zu fremdem Host abgelehnt. Der Schalter wird nie gespeichert. Ungeprüft: Verbindung zu einem echten Server über HTTPS (der Prüfaufbau läuft über HTTP). |
| 16 | Browser öffnet nur die Adresse des Servers | Geprüft (Code) | `anmelden` prüft die Adresse gegen den Ursprung von `--server`. `browser_oeffnen` nimmt nur http(s) ohne Steuerzeichen und übergibt sie als einzelnes Argument (Unit-Test). Ungeprüft: Öffnen des Browsers auf macOS und Windows. |
| 17 | Löschen nur auf Befehl des Mail-Programms | Geprüft | EXPUNGE, UID EXPUNGE und CLOSE löschen nur Mails mit `\Deleted` im offenen Ordner. EXAMINE löscht nie (Test `test_05`). DELETE löscht keine Systemordner und keine Ordner mit Unterordnern (Test `test_01`). |
| 18 | Abhängigkeiten | Geprüft (Umfang begrenzt) | 31.12.2026: alle 131 fremden Pakete aus `Cargo.lock` gegen OSV abgefragt (`api.osv.dev`, Ökosystem crates.io). 1 Treffer: `chrono` 0.4.45, RUSTSEC-2026-0543 („unmaintained“, alle Versionen, keine Sicherheitslücke genannt). `chrono` kommt nur über `imap-codec`; die Bridge nutzt daraus das Datum in APPEND und SEARCH. Kontrollabfrage `time` 0.1.43: 2 Treffer. Lizenzen: `lizenzen-abhaengigkeiten.md`. Nicht abgedeckt: Lücken ohne OSV-Eintrag. |
| 19 | Lokales TLS (STARTTLS) | Nicht vorhanden, bewusst | Begründung unten. |
| 20 | Programme signiert | Nicht vorhanden | Keine Apple Developer ID, kein Windows-Zertifikat. Beide Systeme warnen beim ersten Start. Offen wie bei der Desktop-App. |

## Entscheidung: kein lokales TLS in diesem Stand
- IMAP und SMTP laufen zwischen Mail-Programm und Bridge im Klartext, nur auf 127.0.0.1.
- Was TLS mit selbst erzeugtem Zertifikat brächte:
  - Schutz gegen Mitlesen auf Loopback. Dafür braucht ein Angreifer auf macOS und Windows nach heutigem Wissen Admin-Rechte (auf Geräten ungeprüft). Wer die hat, liest auch den Schlüsselbund und das Mail-Programm selbst.
  - Schutz gegen ein fremdes Programm, das den Port vor der Bridge belegt und das lokale Passwort einsammelt. Das wirkt nur, wenn das Mail-Programm das Zertifikat der Bridge fest prüft.
- Was es kostet:
  - Apple Mail und Outlook lehnen ein unbekanntes Zertifikat ab oder fragen bei jedem Start. Damit es ohne Nachfrage geht, muss das Zertifikat in den Vertrauensspeicher des Systems (Admin-Rechte, ein lokal vertrauter Schlüssel ist selbst ein Risiko).
  - Der private Schlüssel braucht einen Platz im Schlüsselbund, das Zertifikat eine Erneuerung.
  - Für Laien ein zusätzlicher Schritt mit Warnfenstern.
- Entscheidung dieser Runde: nicht umgesetzt. Das lokale Passwort schützt den Zugang. STARTTLS wird nicht angeboten (CAPABILITY ehrlich).
- Restrisiko, das bleibt:
  - Ein Programm desselben Benutzers kann den Port belegen, bevor die Bridge startet, und das lokale Passwort abgreifen. Die Bridge startet dann nicht (Port belegt) und meldet das. Ein Programm desselben Benutzers kann aber meist auch die Daten des Mail-Programms direkt lesen (A6).
  - Ein anderer Benutzer desselben Rechners kann dasselbe versuchen. Auf Rechnern mit mehreren Benutzern ist das der stärkste Grund für TLS.
- Der Inhaber kann anders entscheiden. Aufwand grob: Zertifikat erzeugen (neues Crate `rcgen`), rustls als Server, Schlüssel im Schlüsselbund, Einrichtung je Mail-Programm. Einschätzung ohne Quelle: 3 bis 5 Arbeitstage plus Prüfung auf Geräten.

## Offene Punkte
- Erster Lauf auf einem echten Mac und einem echten Windows-Rechner mit Apple Mail, Outlook und Thunderbird. Punkte 5, 9, 16 nachholen.
- Anmeldung gegen den eigenen Stalwart-Server über HTTPS.
- Lokales TLS neu bewerten, sobald Rechner mit mehreren Benutzern vorkommen.
- Fuzzing für `mime.rs`, `ausgabe.rs` und den Weg vom Befehl zur Antwort.
- Test für zwei gleichzeitige Token-Erneuerungen und für `abmelden`.
- Signatur und Installationspaket.
- Abhängigkeitsprüfung bei jedem Versionssprung wiederholen. `imap-codec` ist eine Alpha-Version und zieht `chrono` nach.
