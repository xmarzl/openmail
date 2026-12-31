# Bedrohungsmodell mail-bridge
- Stand: 2026-12-05
- Entschiedener Stand: Weg B (E1). Das Modell gilt für Bridges, eigene Desktop-Mail-Programme und Apps. Kein eigenes Webmail (E8). Quelle: `docs/entscheidungen.md`.
- Grundlage: `docs/recherche/` (Abrufdatum je Quelle dort). Bei Widerspruch gilt `docs/recherche/klaerungen.md`.
- Kein Rechtsrat. Rechtliches nur als Hinweis.
- Markierung: "Beleg" = Quelle in `docs/recherche/`. "Ableitung" = Schluss aus Belegen. "ungeprüft" = ohne Beleg, mit Grund.
- Prüfpunkte P1 bis P8: `docs/entscheidungen.md` Abschnitt "Prüfpunkte". Ergebnisse: `docs/pruefergebnisse.md`.

## Entschiedener Stand (05.12.2026)
Änderungen am Modell durch die Entscheidungen des Auftraggebers. Die Analyse darunter bleibt gültig.
- Geprüft in M2a (Stalwart v1.2.3, Testaufbau, HTTP statt HTTPS): P1, P2, P3, P7 bestanden, P6 teilweise (`docs/pruefergebnisse.md`).
  - A7: Gerätesperre per OAuth und per App-Passwort wirkt in unter 1 s. Vorher ungeprüft.
  - A2: IMAP, POP3, Submission, ManageSieve nicht erreichbar, AUTH auf 25 abgelehnt. Grenzen: Standard-Listener und JMAP über HTTPS nicht geprüft.
  - A1, A3: TOTP macht das Kontopasswort allein wertlos (OAuth, JMAP, IMAP, SMTP). Der Kunde kann es über `x:Account/set` nicht abschalten. Andere Wege ungeprüft. Passkey nicht prüfbar.
  - Festgehalten: JMAP nimmt App-Passwörter und, ohne 2FA, das Kontopasswort von außen an. Passwort-Angriffe verlagern sich von IMAP auf JMAP.
- Kein eigenes Webmail (E8): Die Angriffsfläche eines eigenen Webmail (A8) entfällt. Extern angebundene Software bringt ihre eigene mit. A4 (AiTM) betrifft den OAuth-Login im Browser von Stalwart oder eines externen Dienstes.
- Externer Login-Dienst (E4, Authelia oder Authentik): zusätzliche Schicht mit eigener Angriffsfläche (Ableitung, A8). Ob Geräte-Sperre und JMAP-Tokens dabei bleiben: ungeprüft (P8).
- Benutzer plus Passwort allein bleibt ein Verstoß gegen "gestohlenes Passwort reicht nicht" (A1, A3).
- Open Source und GitHub Releases (E7): Der Quellcode ist für Angreifer lesbar. Die Sicherheit darf nicht an Geheimhaltung hängen (Ableitung). Ein übernommenes GitHub-Konto oder eine manipulierte Release-Datei ist ein Angriffsweg auf den Update-Weg (A12, Ableitung). Das Verfahren der Update-Prüfung ist ungeprüft.
- Eigene Desktop-Mail-Programme: Tokens liegen im Programm auf dem Endgerät. A6 gilt wie für die Bridge. Kein lokaler IMAP-Port für diese Programme, also kein A13 durch sie (Ableitung). Die Bridge hat A13 weiter.
- Rust (E5): Der lokale IMAP-Server der Bridge ist Eigenbau. Fehler im Parser sind Angriffsfläche für A13 und Netzzugriff (Ableitung). `imap-codec` ist fuzz-getestet (`bridges-lizenzen.md`). Reife von `imap-next`: ungeprüft (P5).

## Rahmen
- Ein Mail-Server je Kunde. Wenige Postfächer je Server. Quelle: `docs/auftrag.md`.
- Nutzer sind Laien. Quelle: `docs/auftrag.md`.
- Ein Betreiber für alle Server. Quelle: `docs/auftrag.md`.
- Ziel: IMAP und POP3 nach außen zu. Zugriff nur über sicheren Login. Quelle: `docs/auftrag.md`.

## Schutzgüter
- Inhalt der Postfächer (Mails, Anhänge, Kontakte).
- Zugangsdaten und Tokens der Geräte.
- Versand im Namen des Kunden (Missbrauch für Betrug).
- Hinweis: Bei Heilberufen und Berufspsychologen kann § 203 StGB greifen. Beleg: `bedrohungen.md`. Welche Berufe der Kunden darunter fallen: ungeprüft, Grund: Rechtsfrage.

## Angreifer
| Nr | Angreifer | Weg | Häufigkeit laut Beleg |
|---|---|---|---|
| A1 | Massen-Angreifer mit Passwortlisten | Credential Stuffing und Password Spray gegen Login | Credential Stuffing median 19 % aller Anmeldeversuche, bei kleinen Organisationen etwa 12 % (`bedrohungen.md`) |
| A2 | Scanner gegen offene Mail-Protokolle | Passwort-Angriffe und Schwachstellen an IMAP, POP3, SMTP | Über 99 % Password Spray und über 97 % Credential Stuffing laufen über Legacy Auth (Microsoft 2020, Websuche-Zusammenfassung, `bedrohungen.md`) |
| A3 | Phisher | Gefälschte Login-Seite, Passwort-Abgriff | Phishing etwa 60 % der Einstiege in der EU (ENISA, `bedrohungen.md`) |
| A4 | AiTM-Phisher | Proxy-Seite stiehlt Session-Cookie nach MFA | Beleg für die Methode, keine Zahl (`bedrohungen.md`) |
| A5 | Code-Phisher beim Device Flow | Startet den Flow selbst, Opfer gibt den Code ein | RFC 8628 §5.4 (`login-verfahren.md`) |
| A6 | Infostealer auf dem Endgerät | Liest Cookies, Tokens, gespeicherte Passwörter | Beleg für die Methode (`bedrohungen.md`). Zahl 46 % ungeprüft, Grund: Sekundärzitat |
| A7 | Dieb oder Finder eines Geräts | Nutzt angemeldetes Gerät | Keine Zahl. Ableitung |
| A8 | Angreifer auf Server-Software | Ausnutzen von Schwachstellen, z. B. Webmail | Schwachstellen-Ausnutzung 21,3 % der EU-Einstiege (ENISA). Beispiel Roundcube CVE-2025-49113, CVSS 9,9 (`bedrohungen.md`) |
| A9 | Netz-Angreifer zwischen Mail-Servern | STARTTLS-Downgrade, DNS-Fälschung | Beleg für die Methode (`bedrohungen.md`) |
| A10 | Übernahme von Hoster- oder DNS-Konto | Gestohlene Zugangsdaten, Umleitung | CISA ED 19-01 (`bedrohungen.md`) |
| A11 | Social Engineering gegen Recovery | Gibt sich als Kunde aus, lässt Zugang zurücksetzen | NIST nennt Recovery als Schwachstelle, E-Mail nicht als Out-of-Band-Kanal (`bedrohungen.md`) |
| A12 | Angreifer auf den Update-Weg | Gefälschtes Update der Bridge | Sparkle verlangt EdDSA-Signatur, Privatschlüssel nicht auf den Update-Server (`plattformen-verteilung.md`) |
| A13 | Lokaler Angreifer am selben Rechner | Anderer Prozess oder anderer Nutzer verbindet sich mit den lokalen IMAP/SMTP-Ports der Bridge | Keine Zahl. Ableitung. Nur bei Wegen mit Bridge |

## Was die Lösung schützt
Gilt für den Weg mit eigener Bridge (Weg B gewählt, Weg C ebenso; siehe `docs/entscheidungen.md`).
- Gegen A1 und A3: Login per Passkey. Ein gestohlenes Passwort allein reicht nicht. Ableitung aus NIST 800-63B-4 und Passkey-Phishing-Resistenz (`bedrohungen.md`, `login-verfahren.md`).
  - Ob Stalwart Passkey erzwingen oder den Passwort-Login auf der OAuth-Seite abschalten kann: ungeprüft (P6). Grund: Recherche belegt nur, dass Passkey Passwort und TOTP ersetzen kann (`mail-server.md`).
  - Rückfall: 2FA mit TOTP je Konto. Stalwart kann TOTP (`bridges-lizenzen.md`). Dann reicht ein gestohlenes Passwort allein weiter nicht. Gegen A4 schützt TOTP nicht, weil AiTM das Cookie nach jeder MFA stiehlt (`bedrohungen.md`).
  - Ob der Betreiber TOTP je Konto erzwingen kann: ungeprüft (P6). Grund: Recherche belegt nur, dass Stalwart TOTP kann, nicht die Durchsetzung.
- Gegen A2: IMAP und POP3 sind nach außen zu. Stalwart: Listener löschen oder `bind` auf 127.0.0.1 (`mail-server.md`).
- Gegen A2 an SMTP: Submission-Listener löschen oder auf 127.0.0.1 binden. AUTH auf Port 25 aus.
  - Listener-Mechanismus gilt für alle Protokolle inklusive smtp (`mail-server.md`).
  - Ob Stalwart AUTH nur auf Port 25 abschalten kann: ungeprüft (P2). Grund: nicht in der Recherche.
  - Port 25 bleibt für eingehende Mail anderer Server offen (Ableitung).
  - Senden läuft über JMAP EmailSubmission (RFC 8621, `mail-server.md`). SMTP-Submission nach außen ist dann nicht nötig (Ableitung).
- Gegen A2: Mit aktivem 2FA scheitert das Kontopasswort an IMAP, POP3 und SMTP (Stalwart, `mail-server.md`).
- Gegen A4: Passkeys sind laut Microsoft die wirksamste Maßnahme gegen AiTM (`bedrohungen.md`). Gilt nur bei Passkey-Pflicht (P6).
- Gegen A5: Gerät im Flow anzeigen, Rate-Limit auf den User Code (RFC 8628 §5.1, §5.4, `login-verfahren.md`). Auth Code mit PKCE statt Device Flow, wo ein Browser da ist (Ableitung).
- Gegen A7: Jedes Gerät hat eigene Zugangsdaten und lässt sich einzeln sperren.
  - App-Passwörter: einzeln löschbar, andere Geräte bleiben gültig. Beleg: `klaerungen.md` Abschnitt 5.
  - OAuth: Widerruf löscht den ganzen Grant. Beleg: `klaerungen.md` Abschnitt 5.
  - Sperre genau eines Geräts per OAuth: ungeprüft (P1). Grund: Stalwart-Doku nennt kein Gerätekonzept (`klaerungen.md` Abschnitt 5).
  - Grenze: Ein Access-Token kann bis zu seinem Ablauf weiter gelten. Der Draft verlangt mindestens 10 min Laufzeit und empfiehlt 1 h. Sofortsperre braucht Introspection oder kurze Laufzeit (`login-verfahren.md`). Ob Stalwart widerrufene Tokens sofort ablehnt: ungeprüft (P1).
- Gegen A13: Die Bridge lauscht nur auf 127.0.0.1. Das Mail-Programm meldet sich mit einem Zufalls-Passwort je Installation an. Es gilt nur an der Bridge, nicht am Server (Ableitung, ADR 0001).
- Gegen Token-Diebstahl im Netz: Tokens nur über TLS (RFC 7628, `login-verfahren.md`).
- Gegen lange gültige gestohlene Tokens: Refresh-Tokens rotiert oder sender-constrained (RFC 9700 §2.2.2, `login-verfahren.md`).
- Gegen A12: Signierte Updates (Sparkle 2 EdDSA auf macOS, `plattformen-verteilung.md`).
- Notbremse: Eine Passwortänderung macht alle Tokens eines Kontos ungültig (`klaerungen.md` Abschnitt 5).

## Die Lösung schützt nicht gegen
Gilt für jeden Weg, auch für eine eigene Bridge. Beleg: `bedrohungen.md` Abschnitte "Standard-Weg gegen eigene Bridge" und "Restrisiken".
- A6: Kompromittiertes Endgerät. Ein Infostealer liest Tokens der Bridge, App-Passwörter und das lokale Bridge-Passwort wie jedes andere Geheimnis.
  - Ob der Schlüsselbund des Betriebssystems Tokens vor Infostealern schützt: ungeprüft. Grund: nicht recherchiert.
- Gestohlenes Session-Token: Es umgeht MFA bis zum Ablauf oder Widerruf.
- A13 mit Zugriff auf das lokale Bridge-Passwort: Wer es hat, liest über die Bridge mit, solange er auf dem Gerät läuft (Ableitung).
- Mitlesen auf 127.0.0.1: Der Verkehr zwischen Mail-Programm und Bridge ist unverschlüsselt, wie beim Vorbild email-oauth2-proxy (`bridges-lizenzen.md`). Wer das mitlesen kann: ungeprüft. Grund: nicht recherchiert.
- Stand 31.12.2026: Lokales TLS ist bewusst nicht umgesetzt. Begründung und Restrisiko (auch: fremdes Programm belegt den Port vor der Bridge): `sicherheit-bridge.md`.
- A8: Schwachstellen im Mail-Server, in der Webmail oder in einer Bridge/JMAP-Schicht. Jede Schicht vergrößert die Angriffsfläche (Ableitung).
- A9: Transport zwischen Mail-Servern. Dafür sind MTA-STS (RFC 8461) und DANE (RFC 7672) zuständig, nicht die Bridge.
- Mail im Klartext auf dem Server und bei Gegenstellen. Ohne Ende-zu-Ende-Verschlüsselung sieht der Server-Betreiber die Inhalte (Ableitung).
- A10: Übernahme von Hoster- oder DNS-Konto umgeht jede Bridge (Ableitung).
- A11: Missbrauch der Recovery, solange der Recovery-Weg schwächer ist als der Login.
- Phishing, bei dem der Kunde selbst Mails an Angreifer schickt oder Zahlungen auslöst. Ableitung: Login-Schutz greift hier nicht.
- Rechtliche Pflichten (DSGVO Art. 32, § 203 StGB). Ein sicherer Login ersetzt weder Transportverschlüsselung noch E2E (`bedrohungen.md`).

## Wirkung je Weg (Kurzform)
Herleitung je Angreifer und Aufwand: `docs/entscheidungen.md` Abschnitt "Weg A gegen Weg C je Angreifer".
| Angreifer | Weg A Standard-Mittel | Weg C Mittelweg / Weg B |
|---|---|---|
| A1, A3, A4 am Web-Login | Geschützt bei Passkey-Pflicht (P6). Rückfall TOTP ohne AiTM-Schutz. Durchsetzbarkeit beider ungeprüft (P6) | gleich |
| A2 an IMAP/POP3 | Teilweise: Kontopasswort scheitert mit 2FA, App-Passwörter bleiben angreifbar | Geschützt: Ports nach außen zu |
| A2 an SMTP (Submission, AUTH auf 25) | Teilweise, wie IMAP | Geschützt nur wenn P2 besteht |
| A1, A2 am JMAP-Endpunkt (HTTPS) | Ob JMAP Kontopasswort oder App-Passwort von außen annimmt: ungeprüft (P2) | OAuth-Pfad: keine App-Passwörter angelegt (Ableitung). Rückfall P7: JMAP nimmt App-Passwörter von außen an, der Angriff verlagert sich von IMAP auf JMAP |
| Geheimnis im Mail-Programm | App-Passwort, von überall nutzbar | Lokales Bridge-Passwort, nur an der Bridge nutzbar |
| A6 Infostealer | Nicht geschützt | Nicht geschützt |
| A7 Gerät einzeln sperren | Ja (belegt) | Ja, P1 und P7 bestanden (`pruefergebnisse.md`) |
| A12, A13 | entfällt | Neue Risiken durch eigene Bridge |
| A8, A9, A10, A11 | Nicht geschützt | Nicht geschützt |

## Ungeprüft
- Häufigkeit von Angriffen auf Postfächer von Praxen und Coaches. Grund: keine eigenen Zahlen gefunden (`bedrohungen.md`).
- Brute Force gegen Postfix/Dovecot. Grund: nur Foren, keine Studie (`bedrohungen.md`).
- Hetzner-eigene 2FA für das Hoster-Konto. Grund: Doku nicht geprüft (`bedrohungen.md`).
- NIST 800-63B-4 Abschnitt 4.2 (Recovery). Grund: Text nicht abgerufen (`bedrohungen.md`).
- Ob Stalwart App-Passwörter zufällig erzeugt. Grund: nicht in der Recherche.
- Rechtliche Einordnung. Grund: braucht Fachanwalt, nicht Recherche.
