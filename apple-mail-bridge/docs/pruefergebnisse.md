# Prüfergebnisse M2a (Stalwart im Container)
- Stand: 2026-12-04. Server: `stalwartlabs/stalwart:v1.2.3` mit Digest `sha256:73444fbe4c57f17dd63eb0b602c3377d46089fc6887730e8eede34d7108d3191` (Digest entspricht der Angabe in `docs/recherche/stalwart-pruefaufbau.md`).
- Messung: lokal auf einem Mac, Docker 29.8.2, Domain `example.test`, Konten `alice` und `bob`, Passwörter je Lauf zufällig.
- Befehl für alles: `make test` im Projektordner (Datei `pruefaufbau/tests/test_pruefaufbau.py`). Der Lauf endete mit Exit 0, danach lief kein Container des Projekts mehr.
- Die Kriterien sind die "besteht, wenn"-Vorschläge aus `docs/entscheidungen.md`. Der Auftraggeber kann sie ändern.
- Gültigkeit: eine Messung an einer Version. Jeder Messwert gilt für v1.2.3 und diesen Aufbau (JMAP im Klartext auf Loopback, kein TLS).

## Übersicht
| Punkt | Ergebnis | Kern-Messwert |
|---|---|---|
| P1 Gerätesperre per OAuth | bestanden | Access-Token nach Widerruf in unter 1 s abgelehnt (0,2 bis 0,5 s in drei Läufen), Refresh-Token sofort, Gerät 2 unberührt |
| P2 Erreichbarkeit | bestanden | IMAP, POP3, Submission, ManageSieve vom Host und aus dem Docker-Netz nicht erreichbar, AUTH auf 25 weder vor noch nach STARTTLS angeboten, AUTH-Versuch abgelehnt |
| P3 Lesen und Senden per JMAP | bestanden | Mail alice an bob, per Bearer-Token gesendet und gelesen, Betreff und Inhalt gleich |
| P6 Passkey oder TOTP als Pflicht | teilweise bestanden: TOTP aktiv, Passwort allein abgelehnt; Abschalten über `x:Account/set` verboten, andere Wege ungeprüft (Pflicht damit nur teilweise belegt). Passkey nicht prüfbar | Kontopasswort allein: OAuth `mfaRequired`, JMAP HTTP 402, IMAP und SMTP curl-Exit 67 "Login denied"; mit gültigem Code Login `verified` |
| P7 JMAP mit App-Passwort | bestanden | Lesen und Senden gehen, gelöschtes App-Passwort nach 0,2 bis 0,4 s abgelehnt, zweites bleibt gültig |

## P1: Gerätesperre per OAuth
- Ergebnis: bestanden.
- Aufbau: Zwei Geräte von alice, je eigene dynamisch registrierte Client-ID, Anmeldung per Device Flow. Widerruf von Gerät 1 mit `POST /auth/revoke` (Refresh-Token).
- Messwerte:
  - Refresh-Token Gerät 1 beim ersten Versuch nach dem Widerruf: HTTP 400 (abgelehnt).
  - Access-Token Gerät 1 am JMAP-API-Aufruf: abgelehnt nach 0,2 bis 0,5 s (Grenze 300 s). Der Widerruf wirkt also sofort, nicht erst nach Ablauf des Tokens (1 h Laufzeit).
  - Gerät 2: Access-Token gültig, Refresh-Token liefert neues Paar, das neue Access-Token gilt.
  - Zusatz: Zwei Anmeldungen mit derselben Client-ID sind getrennte Grants. Widerruf der ersten: HTTP 200, ihr Refresh-Token danach abgelehnt (400/401), das der zweiten gültig (HTTP 200). Das war in der Recherche "ungeprüft".
- Folge: Die Frage nach der Mindestlaufzeit des Access-Tokens (10 min) ist für P1 nicht nötig. Nicht gemessen, ob die Laufzeit unter 10 min einstellbar ist.
- Befehl: `make test` (`test_03_p1_geraet_sperren_oauth`).

## P2: Von außen erreichbar ist nur, was der Weg braucht
- Ergebnis: bestanden (mit den Grenzen unten).
- Messwerte:
  - Host, Adressen 127.0.0.1 und die LAN-Adresse des Rechners: Ports 143, 993, 110, 995, 465, 587, 4190 alle zu.
  - Zweiter Container im selben Docker-Netz: dieselben Ports alle zu. Kontrolle, dass die Gegenstelle funktioniert: Port 25 und der HTTP-Testport sind dort offen.
  - Die Testports (HTTP 18480, SMTP 18425) sind auf der LAN-Adresse nicht offen. Veröffentlicht wird nur auf 127.0.0.1.
  - Port 25 (veröffentlicht auf 127.0.0.1:18425): EHLO ohne AUTH. Nach STARTTLS (selbstsigniert, Zertifikat nicht geprüft) erneutes EHLO: STARTTLS wird angeboten, AUTH weiterhin nicht. AUTH-Versuch mit gültigem Kontopasswort, roh gesendet (`AUTH PLAIN`, nach STARTTLS): Server antwortet `503 5.5.1 AUTH not allowed.` (5xx, abgelehnt).
  - HTTP-Listener liegt auf 18480. Der verbotene Port ist im Docker-Netz zu und in keiner Port-Veröffentlichung.
  - JMAP lehnt das Kontopasswort bei aktivem 2FA ab: HTTP 402 `MFA code required` (siehe P6).
  - Festgehalten, kein Kriterium: JMAP nimmt das Kontopasswort ohne 2FA per HTTP Basic an (HTTP 200, Benutzername volle Adresse). Ein App-Passwort nimmt es ebenfalls an (siehe P7).
- Grenzen:
  - POP3 und ManageSieve sind im Test-Server nicht eingerichtet (es gibt keinen Listener). Damit ist "nicht erreichbar" dort Folge der Konfiguration, nicht einer Sperre. IMAP (143) und Submission (587) existieren nur auf Loopback im Container (für den Passwort-Test in P6).
  - Nicht geprüft: Zugriff von einem anderen Rechner im LAN (nur Host-LAN-Adresse und zweiter Container). Nicht geprüft: JMAP über HTTPS (der Aufbau hat kein TLS-Zertifikat im Test). Nicht geprüft: Standard-Listener von Stalwart (der Aufbau legt sie nicht an).
- Befehl: `make test` (`test_07_p2_erreichbarkeit`, `test_08_port_8080_nicht_belegt`).

## P3: Lesen und Senden per JMAP mit Bearer-Token
- Ergebnis: bestanden.
- Messwert: alice meldet sich per Device Flow an, sendet per `Email/set` und `EmailSubmission/set` an bob. bob (eigener Device Flow) findet die Mail per `Email/query`, Betreff und Text stimmen. Lokale Zustellung klappt ohne DNS.
- Nicht geprüft: Ob JMAP den Scope des Tokens prüft.
- Befehl: `make test` (`test_02_p3_senden_und_lesen`).

## P6: Passkey oder TOTP als Pflicht
- Ergebnis: teilweise bestanden. TOTP aktiv, Passwort allein abgelehnt. Abschalten durch den Kunden über den geprüften Weg verboten, andere Wege ungeprüft: "Pflicht (nicht abschaltbar)" ist damit nur teilweise belegt. Passkey nicht prüfbar.
- Aufbau: Der Admin setzt `credentials/0/otpUrl` am Konto bob (`x:Account/set`). Vorher Kontrolle: Passwort-Login an IMAP und SMTP-Submission klappt (curl im Container, STARTTLS).
- Messwerte, Kontopasswort allein nach dem Setzen (der Test verlangt genau diese Werte):
  - OAuth-Seite (`/api/auth`): Antwort `mfaRequired`.
  - JMAP Basic: HTTP 402, Titel `MFA code required`.
  - IMAP und SMTP-Submission: curl-Exit 67 `Login denied`.
- Gegenprobe: Mit gültigem TOTP-Code (Feld `mfaToken` an `/api/auth`, 6-stelliger Code nach RFC 6238, im Test mit `hmac` der Standardbibliothek erzeugt) ist der Device-Flow-Login `verified` und das Token funktioniert am JMAP-API-Aufruf.
- Abschalten durch das Konto: Mit dem Token aus der Code-Anmeldung versucht bob `x:Account/set` mit `credentials/0/otpUrl` auf `null`. Antwort: HTTP 200 mit Methodenfehler `forbidden` (vom Test ausdrücklich verlangt, andere Fehlschläge zählen nicht als "nicht abschaltbar") ("not authorized to create, update or destroy objects of this type"). Das Passwort allein bleibt danach abgelehnt (HTTP 402). Nicht geprüft: andere Wege (WebUI-Kontoseite, eigene Credential-Endpunkte).
- Nicht prüfbar:
  - Passkey: braucht Browser (WebAuthn) und öffentliche URL. Kein Fensterprogramm erlaubt.
  - TOTP als Pflicht für alle Konten per Einstellung: die Doku nennt keine. Der Admin muss es je Konto setzen.
- Nicht getestet: TOTP-Code im IMAP/SMTP-Login (Format ungeklärt).
- Befehl: `make test` (`test_06_p6_totp_pflicht`).

## P7: JMAP mit App-Passwort
- Ergebnis: bestanden.
- Messwerte: Zwei App-Passwörter für alice (Admin legt sie per `x:AppPassword/set` an). HTTP Basic mit voller Adresse und App-Passwort: Sitzung, Lesen und Senden gehen (Mail kommt bei bob an). Gelöschtes App-Passwort (`destroy`): abgelehnt nach 0,2 bis 0,4 s (Grenze 300 s). Zweites App-Passwort danach gültig.
- Folge: JMAP nimmt App-Passwörter von außen an (Aussage laut Entscheidungsdokument für den Bestehensfall: Passwort-Angriffe verlagern sich auf JMAP).
- Befehl: `make test` (`test_04_p7_app_passwort_jmap`).

## Weitere Abnahme-Messwerte
- Login: Device Flow ohne Browser klappt für alice und bob. Falsches Passwort gibt die Freigabe nicht frei. JMAP-API ohne Anmeldung: HTTP 401.
- Gerät sperren: über beide Wege belegt (P1 und P7). Der Test verlangt mindestens einen.
- Port 8080: während des Laufs von keinem Projekt-Container veröffentlicht (Prüfung per `docker inspect`, Host-Ports nur 127.0.0.1 und 18000 bis 18999).

## P5: Reife der Rust-Bausteine für IMAP
- Ergebnis: imap-codec taugt als Baustein und wird genutzt. imap-next wird nicht genutzt.
- Befund imap-codec (crates.io-API, abgerufen 2026-12-08):
  - Neueste Version 2.0.0-alpha.10, veröffentlicht 2026-11-02. Letzte stabile Version 1.0.0 vom 2023-08-22.
  - Lizenz MIT OR Apache-2.0.
  - Etwa 660 000 Downloads in den letzten 90 Tagen (Feld `recent_downloads`).
  - Liefert: Parser für Befehle, Kodierung von Antworten, `Fragmentizer` für Zeilen und Literale mit Größengrenze.
  - Fehlt: Server-Logik, Postfach-Zustand, Speicher. Das baut die Bridge selbst.
- Befund imap-next (crates.io-API, abgerufen 2026-12-08):
  - Neueste Version 0.3.4, veröffentlicht 2026-02-18. Lizenz MIT OR Apache-2.0.
  - Etwa 66 000 Downloads in den letzten 90 Tagen.
  - Hängt an imap-codec `^2.0.0-alpha.7` und bringt eine Zustandsmaschine (sans-I/O) mit, Anbindung an tokio optional.
- Entscheidung: imap-codec direkt, mit blockierendem I/O und einem Thread je Verbindung. Grund: kleiner Befehlsumfang, keine async-Laufzeit nötig, eine Abhängigkeit weniger.
- Risiko: imap-codec 2.x ist Alpha. Die Version ist fest gepinnt (`=2.0.0-alpha.10`). API-Brüche bei Updates möglich.
- Beleg: `Cargo.toml` in `mailbridge-apple/`, Abfrage `https://crates.io/api/v1/crates/imap-codec/versions` und `.../imap-next/versions`.

## Bridge-Kern (M2b)
- Stand: 2026-12-08. Befehl: `make test-bridge` (Datei `pruefaufbau/tests/test_bridge.py`). Lauf endete mit Exit 0, danach kein Container und kein Bridge-Prozess.
- Aufbau: Bridge `mailbridge starten --erlaube-http --ablage speicher` gegen den Test-Stalwart, Device Flow ohne Browser über `/api/auth` bestätigt.
- Lesen: Mail bob an alice per JMAP gesendet. Über Bridge-IMAP (EXAMINE INBOX, FETCH ENVELOPE und BODY.PEEK[]) gelesen. Betreff, Absender und Text stimmen.
- Senden: Über Bridge-SMTP (AUTH PLAIN mit lokalem Passwort) an bob. Bei bob per JMAP gefunden. Betreff und Text stimmen.
- Falsches lokales Passwort: IMAP LOGIN und SMTP AUTH abgelehnt. MAIL ohne Anmeldung: 530.
- Loopback: lauschende Sockets laut `lsof` nur 127.0.0.1:18143 und 127.0.0.1:18125. LAN-Adresse des Rechners: beide Ports zu.
- Sperre: Admin löscht die Anmeldung der Bridge am Server (`x:OAuthGrant/set` mit `destroy`). IMAP-SELECT danach abgelehnt nach 0,2 bis 0,3 s (zwei Läufe) mit Text "Server lehnt die Anmeldung ab: Geraet gesperrt oder abgemeldet". SMTP DATA: 554. Eine andere Anmeldung von alice bleibt gültig.
- Unit-Tests: `cargo test --workspace --locked` grün. Clippy mit `-D warnings` ohne Befund.
- Abgelehnt vor LOGIN (roh über Socket): SELECT und FETCH mit BAD, Literal über 1024 Byte mit BAD. Überlange SMTP-Zeile: 500, Verbindung endet.
- Tokens nur zum Ursprung von `--server` (Schema, Host, Port). Unit-Tests: Weiterleitung zu fremdem Host abgelehnt, fremder Host oder Port abgelehnt, Zugangsdaten vor dem Host (`http://localhost:1@evil.example/`) abgelehnt.
- Grenzen (nicht geprüft oder nicht umgesetzt):
  - Nur Python `imaplib` und `smtplib` als Client getestet. Kein echtes Mail-Programm. Echte Mail-Programme laufen mit dem heutigen Umfang vermutlich nicht.
  - Kein lokales TLS. IMAP-LOGIN und SMTP-AUTH mit dem lokalen Passwort laufen im Klartext auf Loopback.
  - Die Standard-Ablage Schlüsselbund lief in keinem Test. Alle Tests nutzen `--ablage speicher`.
  - UIDs sind nicht dauerhaft. UIDVALIDITY wechselt bei jedem SELECT.
  - Nicht umgesetzt: STORE, IDLE, SEARCH, BODYSTRUCTURE, INTERNALDATE, andere Ordner als INBOX. Die FETCH-Makros FAST, ALL und FULL antworten NO.
  - Python `imaplib` wirft bei SELECT mit Antwort READ-ONLY eine Ausnahme. Der Test liest deshalb per EXAMINE.
  - Kein HTTPS zum Server getestet (Test-Server hat kein Zertifikat).
  - Ungeprüft: ob Stalwart den From-Header einer eingereichten Mail gegen die Identität prüft. Geprüft wird von der Bridge nur der Umschlag-Absender (MAIL FROM) gegen die Identitäten.

## Bridge für echte Mail-Programme (31.12.2026)
- Stand: 2026-12-31. Server: derselbe Stalwart v1.2.3 mit Digest wie oben.
- Messung 1 (CI): GitHub Actions, Ablauf „Bridge“ (`.github/workflows/bridge.yml`), Lauf 53010588405, Commit `5c3319c`. Ubuntu 26.04 mit Docker 29.4.2, macOS (Apple Silicon), Windows. Rust 1.101.0. Alle 3 Jobs grün.
- Messung 2 (Entwicklung): Linux ohne Docker. Der Stalwart aus dem Image lief dort direkt als Prozess, eingerichtet wie in `einrichten.py`, aber alle Listener auf 127.0.0.1. Gleiche Tests, gleiche Ergebnisse. Dieser Weg steht nicht im Repo.
- Kein echtes Mail-Programm (Apple Mail, Outlook, Thunderbird) lief an der Bridge. Clients waren Python `imaplib` und `smtplib`, `mbsync` 1.5.1 (isync) und `curl`.

### Läufe im CI (Lauf 53010588405)
| Job | Was lief | Ergebnis |
|---|---|---|
| pruefaufbau (Ubuntu) | `make pruefen`: 59 Unit-Tests (16 Kern, 43 Bridge), Clippy | grün |
| | `make test`: 8 Tests der Prüfpunkte | grün, P1 / P2 / P3 / P7 bestanden, P6 teilweise wie am 04.12.2026 |
| | `make test-bridge`: 5 Tests `test_bridge`, 9 Tests `test_bridge_imap` | grün (14 Tests in 53 s) |
| | `make test-bridge-programme`: 2 Tests mit mbsync und curl | grün |
| programm (macOS) | `cargo build --release`, 59 Unit-Tests, Clippy, `selbsttest`, `status`, `autostart an` / `aus`, Bau für Intel | grün |
| programm (Windows) | `cargo build --release`, 59 Unit-Tests, Clippy, `selbsttest`, `status`, `autostart an` / `aus` | grün |
- Nach diesem Lauf kam ein Unit-Test dazu (Tokens nur an den Server der Anmeldung): lokal 60 Unit-Tests grün.
- Läufe davor: 53009164251 (Ablaufdatei unlesbar, YAML), 53009222555 und 53009795478 (rot, Gründe unter „Was im CI anzupassen war“).

### Messwerte (CI, `make test-bridge`)
- Ordner: LIST zeigt alle 7 Ordner des Servers, Sonderordner mit `\Drafts`, `\Sent`, `\Trash`, `\Junk`. CREATE, RENAME, DELETE, STATUS mit Umlaut („Prüfung …“) und Unterordner. Gegenprobe per JMAP.
- UIDs: UIDVALIDITY und UIDs gleich über zwei Verbindungen und erneutes SELECT. UIDNEXT in SELECT und STATUS gleich. Dateien im Datenordner (`bridge.lock`, `einstellungen.json`, `uids.json`) ohne lokales Passwort, Token, Betreff.
- FETCH: Mail mit Text, HTML und Anhang (8027 Byte). Kopfzeilen-Abruf mit `BODY.PEEK[HEADER.FIELDS (...)]` in der Form von Thunderbird und von Apple Mail. `BODY.PEEK[]` Byte für Byte gleich der abgelegten Mail, auch in Stücken zu 1000 Byte. BODYSTRUCTURE nennt alle Teile, `BODY.PEEK[1.1]`, `[1.2]`, `[2]`, `[2.MIME]` stimmen, der Anhang ist nach base64 gleich. `BODY[...]` ohne PEEK setzt `\Seen` am Server, mit EXAMINE nicht.
- STORE und SEARCH: `\Seen`, `\Flagged`, `\Answered`, `\Draft`, `$Forwarded` gesetzt, ersetzt und gelöscht, am Server als Keywords gefunden. SEARCH nach Markierung, UID-Bereich, NOT, OR, Datum, Größe (Bridge) und BODY, FROM, SUBJECT (Server).
- COPY, MOVE, EXPUNGE: COPY legt eine zweite Mail an (COPYUID, eigene Markierungen). MOVE in den Papierkorb hängt die Mail um. UID EXPUNGE, EXPUNGE und CLOSE löschen am Server. CLOSE nach EXAMINE löscht nichts.
- APPEND: Entwurf mit `\Draft \Seen` und Datum abgelegt (APPENDUID), INTERNALDATE in UTC zurück, byte-gleich gelesen.
- Senden: SMTP mit AUTH LOGIN und AUTH PLAIN. Kopie in „Gesendet“ genau einmal, egal ob das Mail-Programm vor oder nach dem Senden per APPEND ablegt. Fremder Absender: 550, nichts abgelegt.
- Neue Mail: NOOP meldet EXISTS. IDLE meldet eine neue Mail nach 5,4 s (Takt 5 s), dazu eine geänderte Markierung (FETCH FLAGS) und ein Löschen (EXPUNGE) von einer anderen Verbindung.
- Anmeldung und Grenzen: AUTHENTICATE PLAIN geht. Das Postfach-Passwort wird an der Bridge abgelehnt. 3 Fehlversuche dauern mindestens 3 s, dann BYE. 40 000 Byte vor der Anmeldung: BYE. Literal mit 99 999 999 Byte: BAD, Verbindung bleibt nutzbar. Von 48 gleichzeitigen Verbindungen wurden 10 abgewiesen (Grenze 40, weitere Verbindungen des Tests waren noch offen).
- Sperre: wie in M2b, SELECT abgelehnt nach 0,1 s, SMTP DATA 554. Neu: `uids.json` ist danach gelöscht.
- mbsync: gleicht alle Ordner in ein Maildir ab. Zweiter Lauf lädt nichts neu. Lokal gesetztes „gelesen“ und lokales Löschen kommen am Server an, ein lokal angelegter Entwurf entsteht am Server per APPEND genau einmal, eine am Server gesetzte Markierung kommt lokal an.
- curl: listet Ordner, sucht per `UID SEARCH SUBJECT` und lädt eine Mail.

### Messwerte (CI, macOS und Windows)
- Schlüsselbund: `mailbridge selbsttest` schreibt, liest und löscht einen Testeintrag (kurzer Wert und 2560 Zeichen, also gestückelt) im macOS-Schlüsselbund und im Windows Credential Manager. Beide grün, ohne Nachfrage des Systems auf den CI-Rechnern.
- `mailbridge status` liest den echten Schlüsselbund und meldet „Angemeldet: nein“.
- Autostart: `autostart an` legt unter macOS die LaunchAgent-Datei an und unter Windows den Run-Eintrag, `autostart status` meldet „an“, `autostart aus` entfernt ihn wieder.
- Sperrdatei, Datenordner, Dateirechte: über die Unit-Tests auf beiden Systemen.
- Nicht gemessen: die Bridge gegen einen Server unter macOS oder Windows. Der Start bei einer echten Anmeldung am Rechner.

### Befunde am Server (Stalwart v1.2.3)
- Der JMAP-Filter `header` (`["Message-ID", Wert]`, mit und ohne spitze Klammern, auch nur der Name) fand keine Mail und meldete keinen Fehler. Die Bridge sucht die Kopie in „Gesendet“ deshalb unter den 50 neuesten Mails und vergleicht `messageId` selbst. IMAP `SEARCH HEADER` kann aus demselben Grund leer bleiben.
- Die Textsuche (`subject`, `body`) findet eine neue Mail erst nach kurzer Zeit (Index). Die Tests warten bis zu 30 s. Gemessen wurde die Verzögerung nicht.
- Stalwart setzt die Keywords `$hasattachment` und `$hasnoattachment` selbst. Sie bleiben auch nach `STORE FLAGS ()`. Die Bridge zeigt sie als Markierungen an.
- `header:Name:asRaw:all` in `Email/get` geht (Grundlage für den schnellen Abruf von HEADER.FIELDS).
- `Email/import` aus dem Blob einer vorhandenen Mail legt eine eigene Mail an (Grundlage für COPY).

### Was im CI anzupassen war
- `test_08_port_8080_nicht_belegt`: Docker 29.4.2 zeigt in `docker ps` auch Ports, die das Image nur nennt (EXPOSE, ohne Veröffentlichung). Der Test wertet jetzt nur Einträge mit Pfeil (veröffentlicht) und fragt zusätzlich vom Host, ob der Test-Server auf dem verbotenen Port antwortet. Die genaue Prüfung über `docker inspect` war schon vorher grün.
- mbsync unter Ubuntu 26.04: ein AppArmor-Profil erlaubt die Konfiguration nur im Benutzerordner. Der CI-Lauf entlädt das Profil, weil der Test einen Wegwerf-Ordner nutzt.
- Die Ablaufdatei hatte einen YAML-Fehler (Doppelpunkt in einem einzeiligen Befehl).

### P5: Nachtrag
- `imap-codec` 2.0.0-alpha.10 liest alle Befehle, die die Tests brauchen, und 23 Befehle in der Form, wie Apple Mail, Thunderbird und Outlook sie nach bisherigem Wissen senden (Unit-Test `befehle_der_mail_programme_sind_lesbar`; nicht an echten Programmen mitgeschnitten). Genutzt wird nur der Parser mit `Fragmentizer`. Die Antworten schreibt die Bridge selbst.
- Zusätzliche Features: `ext_id`, `ext_namespace`.
- Risiko unverändert: Alpha-Version, fest gepinnt. Neu: zieht `chrono` 0.4.45 nach, das OSV als nicht mehr gepflegt führt (RUSTSEC-2026-0543).
- `imap-next` weiter ungenutzt und ungeprüft.

### Grenzen dieser Prüfung
- Kein echtes Mail-Programm. imaplib, mbsync und curl sind strenge, aber andere Clients.
- Alles über HTTP auf Loopback, kein TLS zum Server.
- Kleine Postfächer (unter 20 Mails). Keine Last, keine Laufzeit über Minuten, kein Abbruch der Verbindung zum Server.
- Kein Neustart der Bridge im End-zu-End-Test (die Ablage im Arbeitsspeicher verliert die Anmeldung). Dauerhafte UIDs über einen Neustart: nur Unit-Test.
- `abmelden`, `passwort-neu`, `anmelden` mit Browser: nicht End-zu-End geprüft.

## Abweichungen von `docs/recherche/stalwart-pruefaufbau.md`
- Gemessen in M2b: Admin kann OAuth-Anmeldungen eines Kontos per `x:OAuthGrant/query`, `x:OAuthGrant/get` (Feld `clientName`) und `x:OAuthGrant/set` (`destroy`) auflisten und löschen. Ein Filter auf `clientName` wird mit `unsupportedFilter` abgelehnt.
- Gemessen in M2b: `Email/get` lehnt die Eigenschaft `header:Date:asText` mit `invalidArguments` ab. `header:Date:asRaw` geht.
- `/api/auth` (Freigabe des Device Flow): Feldnamen sind camelCase (`accountName`, `accountSecret`), nicht snake_case. Mit snake_case antwortet der Server `failure`.
- `/jmap/session` ist ohne Anmeldung lesbar (HTTP 200). Als Prüfung für "Token gilt noch" taugt nur ein API-Aufruf an `/jmap/`.
- HTTP Basic an JMAP braucht die volle Adresse als Benutzername. Der Kurzname `alice` wird mit 401 abgelehnt.
- Bei aktivem 2FA antwortet JMAP mit HTTP 402 (nicht 401).
- Dokumentierter Weg bestätigt: Recovery-Modus mit `STALWART_RECOVERY_ADMIN` und `STALWART_RECOVERY_MODE_PORT`, dann Einrichtung per JMAP. `x:Domain/set`, `x:NetworkListener/set` (create), `x:Account/set` (create, update mit `credentials/0/otpUrl`) und `x:AppPassword/set` (create, destroy) laufen mit Admin per HTTP Basic. Die CLI wurde nicht gebraucht.
- Im Normalbetrieb bleibt `STALWART_RECOVERY_ADMIN` gesetzt. Der Server warnt: dieses Konto hat Vollzugriff und umgeht 2FA. Nur im Test so gelassen.
- IMAP-Passwort-Login klappt nur nach STARTTLS (ohne TLS: `Login denied`). Das Zertifikat ist selbstsigniert (curl `-k`).
- Das EHLO an Port 25 verlangt einen gültigen Domainnamen (`t` wird mit 550 abgelehnt).
- Bestätigt: Der Server lädt beim ersten Start WebUI und Spam-Regeln aus dem Netz. Ob er ohne Internet startet: nicht geprüft.
- `/api/auth` nimmt den TOTP-Code im Feld `mfaToken` (camelCase), 6 Stellen.
- Noch offen aus der Liste: Passkey-Only-Konto, Mindestlaufzeit des Access-Tokens.
