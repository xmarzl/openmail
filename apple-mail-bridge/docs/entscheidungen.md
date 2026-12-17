# Entscheidungen für den Auftraggeber
- Stand: 2026-12-05
- Der Auftraggeber hat am 05.12.2026 E1 bis E5, E7 und E8 entschieden. E6 und E9 sind offen.
- Die Analyse darunter bleibt stehen. Sie begründet die Empfehlungen. Wo der Auftraggeber abweicht, steht "Abweichung von der Empfehlung" mit der belegten Folge.
- Grundlage: `docs/recherche/`, `docs/bedrohungsmodell.md`, `docs/adr/`, `docs/roadmap.md`, `docs/pruefergebnisse.md`.
- Übersicht:
  | Nr | Thema | Stand | Wahl |
  |---|---|---|---|
  | E1 | Weg | entschieden | Weg B, Bridge plus Apps (Abweichung) |
  | E2 | Mail-Server | entschieden | Stalwart |
  | E3 | Protokoll | entschieden | JMAP |
  | E4 | Login | entschieden | OAuth über Stalwart, externe Login-Dienste anbindbar (Erweiterung) |
  | E5 | Sprache | entschieden | Rust (Abweichung) |
  | E6 | Recovery Passkey | offen | - |
  | E7 | Verteilung und Updates | entschieden | GitHub Releases, Open Source (Abweichung) |
  | E8 | Webmail | entschieden | kein eigenes Webmail (Abweichung) |
  | E9 | Open-Source-Lizenz | offen | - |
- Bei Widerspruch in der Recherche gilt `docs/recherche/klaerungen.md`.
- Arbeitstage sind immer eine Einschätzung. Keine Messung, keine Quelle.
- Kein Rechtsrat.

## Bedenken
Aus `docs/auftrag.md` Abschnitt "Ehrliche Ausgangslage".

### B1: "Ohne IMAP funktioniert kein fremdes Mail-Programm auf dem iPhone."
- Ergebnis: im Kern bestätigt. So auch `plattformen-verteilung.md`.
- Beleg: Mail-Profile für iOS kennen als Auth nur None, Password, CRAMMD5, NTLM, HTTPMD5. Kein OAuth, kein Client-Zertifikat. Quelle: `plattformen-verteilung.md`.
- Beleg: Apple Mail kann OAuth nur für fest hinterlegte Anbieter. Quelle: `login-verfahren.md` (Entwickler-Forum, Thread ohne Antwort, schwacher Beleg).
- Beleg: Eine lokale Bridge scheidet auf iOS aus (B1a). Es bliebe nur ein Endpunkt am Server. Quelle: `plattformen-verteilung.md` (Folgerung).
- Beleg: Thunderbird iOS hat JMAP nur in Exploration. Quelle: `mail-server.md` (Suchtreffer).
- Ungeprüft: JMAP-Apps von Drittanbietern für iOS. Grund: native JMAP-Apps nicht geprüft (`bridges-lizenzen.md`). Gäbe es eine, wäre sie ein fremdes Mail-Programm ohne IMAP.
- Ungeprüft: Apple Mail ohne JMAP. Grund: keine Primärquelle abgerufen (`mail-server.md`).
- Einschränkung: Teile der iOS-Belege sind Suchtreffer-Auszüge. Grund: Apple-Doku per Abruf nicht lesbar (`plattformen-verteilung.md`).

### B1a: "iOS erlaubt keine lokale Bridge im Hintergrund wie am Desktop."
- Ergebnis: bestätigt.
- Beleg: Ein suspendierter iOS-Prozess nimmt keine Verbindungen an, auch nicht auf Loopback. Quelle: `plattformen-verteilung.md` (TN2277, Suchtreffer-Auszug; Mailingliste 2011).
- Beleg: App Review Guideline 2.5.4 erlaubt Hintergrunddienste nur für den vorgesehenen Zweck. Quelle: `plattformen-verteilung.md` (abgerufen).
- Beleg: Ein Background Task verlängert nur Sekunden bis wenige Minuten. Quelle: `plattformen-verteilung.md`.
- Einschränkung: Network Extension als IMAP-Server für Mail.app ist ungeprüft. Grund: Apple-Doku nicht lesbar.

### B2: "5 Clients sind Arbeit für ein Team. Der Auftraggeber ist eine Person."
- Ergebnis: ungeprüft.
- Grund: Keine Quelle misst den Aufwand. Die Arbeitstage in diesem Dokument sind Einschätzung.
- Hinweis: Jede Plattform hat eigene Signatur- und Store-Regeln mit Kosten und Wartezeit (ADR 0005, `plattformen-verteilung.md`).
- Hinweis: Eigene API für 5 Clients ist hohe Wartungslast für eine Person. Quelle: `mail-server.md` (Bewertung).
- Hinweis: Einschätzung für alle 5 Clients plus Server: 103 bis 160 Arbeitstage, dazu 6 bis 10 Arbeitstage Pflege pro Monat (`docs/roadmap.md`).
- Stand 05.12.2026: Der Auftraggeber hat Weg B gewählt, jetzt mit 2 eigenen Desktop-Mail-Programmen und ohne Webmail. Neue Einschätzung 158 bis 240 Arbeitstage, Pflege 8 bis 14 pro Monat (`docs/roadmap.md`). Das Bedenken bleibt ungeprüft.

### B3: "Ein großer Teil der Sicherheit ist vielleicht mit Standard-Mitteln erreichbar. Beispiel: Webmail mit Passkey plus App-Passwort je Gerät."
Ergebnis je Teilaussage:
| Teilaussage | Ergebnis | Beleg oder Grund |
|---|---|---|
| Webmail mit Passkey schützt den Web-Login gegen Phishing und Credential Stuffing | bestätigt | `bedrohungen.md`. Passkey-Pflicht in Stalwart ungeprüft (P6) |
| Kontopasswort allein reicht an IMAP/POP3/SMTP nicht, wenn 2FA aktiv ist | bestätigt | Stalwart, `mail-server.md` |
| App-Passwort je Gerät ist einzeln sperrbar | bestätigt | `klaerungen.md` Abschnitt 5 |
| App-Passwort erfüllt "kein Postfach-Passwort im Mail-Programm" | widerlegt | Statisches Geheimnis im Mail-Programm, `login-verfahren.md`, `bedrohungen.md` |
| IMAP/POP3 nach außen zu mit Standard-Mitteln | widerlegt für Laien | Nur per VPN oder IP-Filter. VPN-Setup je Gerät, mobile IPs wechseln, `bedrohungen.md` (Ableitung) |
| "Großer Teil" als Menge | ungeprüft | Keine Quelle beziffert den Anteil |
- Gesamt: Geprüft gegen 5 Ziele. Das sind die 4 Punkte aus "Was sicherer Login mindestens heißt" und "IMAP/POP3 nach außen zu" (`docs/auftrag.md`).
- Standard-Mittel erfüllen 3 davon: gestohlenes Passwort reicht nicht (bei aktivem 2FA; Durchsetzbarkeit ungeprüft, P6), Gerät einzeln sperren, wenige Schritte (Passwort kopieren und einfügen).
- Es fehlen "kein Passwort im Mail-Programm" und "IMAP/POP3 nach außen zu".
- Gegen die häufigsten Angriffe laut Recherche (Phishing, Credential Stuffing) schützen Standard-Mittel so gut wie eine Bridge, wenn Passkey oder TOTP Pflicht ist. Herleitung: "Weg A gegen Weg C je Angreifer".

### B4: "Der Lauf zeigt mindestens 2 Wege mit Aufwand und Sicherheitsgewinn."
- Ergebnis: erledigt. Drei Wege im Abschnitt "Wege im Vergleich".

## Wege im Vergleich
Basis für den Sicherheitsgewinn: Passwort-Login an offenem IMAP/POP3. Ob das dem Zustand bestehender Server entspricht: ungeprüft, Grund: in `docs/auftrag.md` nicht beschrieben.

### Weg A: Standard-Mittel
- Stalwart Community als Server (ADR 0003).
- Webmail und Kontoseite mit Passkey. Passkey-Pflicht ungeprüft (P6). Rückfall: TOTP-Pflicht.
- Ob der Betreiber TOTP je Konto erzwingen kann: ungeprüft (P6). Grund: Recherche belegt nur, dass Stalwart TOTP kann.
- 2FA aktiv. Belegt: Das Kontopasswort scheitert dann an IMAP/POP3/SMTP (`mail-server.md`).
- Je Gerät ein App-Passwort im vorhandenen Mail-Programm. Mit Label, IP-Beschränkung, Ablauf (`klaerungen.md` Abschnitt 1).
- IMAPS und Submission bleiben nach außen offen. POP3 zu, wenn kein Kunde es braucht.
- Alle Mail-Programme gehen weiter, auch auf dem iPhone.

### Weg B: Eigene Bridge und Apps (volles Zielbild)
- Gewählt am 05.12.2026 (E1). Gegenüber der ursprünglichen Beschreibung geändert: keine Weboberfläche (E8), dafür 2 eigene Desktop-Mail-Programme.
- Stalwart als Server. IMAP, POP3, Submission und ManageSieve nach außen zu. AUTH auf Port 25 aus (P2).
- Bridge für macOS und Windows. Fremde Mail-Programme sprechen lokal mit der Bridge, nur auf 127.0.0.1, mit lokalem Zufalls-Passwort (ADR 0001).
- Eigene Desktop-Mail-Programme für macOS und Windows. Sie sprechen JMAP direkt, ohne Bridge.
- Eigene Apps für iOS und Android.
- Alle Clients nutzen JMAP. Gerät per OAuth-Token (P1) oder App-Passwort in der Bridge (P7) (ADR 0002).
- Ursprüngliche Beschreibung (Stand 04.12.2026): Bridge, 2 Apps, Weboberfläche. Die Zahlen in der Tabelle "Vergleich" gelten für diese ursprüngliche Fassung.

### Weg C: Mittelweg
- Wie Weg B für Server und Desktop-Bridges.
- Smartphone und Browser nutzen Webmail mit Passkey. Keine eigenen Apps.
- Auf dem iPhone geht die Mail-App von Apple dann nicht mehr. Nur Webmail im Browser.
- Akzeptanz bei Laien: ungeprüft. Grund: keine Daten zu Kunden.
- Benachrichtigungen per Webmail auf dem Smartphone: ungeprüft. Grund: nicht recherchiert.

### Vergleich
| Kriterium | Weg A Standard | Weg C Mittelweg | Weg B Bridge und Apps |
|---|---|---|---|
| Arbeitstage Aufbau (Einschätzung) | 14 bis 25 | 43 bis 70 | 103 bis 160 |
| Pflege und Betrieb (Einschätzung, Arbeitstage pro Monat) | 1 bis 2 | 3 bis 5 | 6 bis 10 |
| Eigener Code | keiner | Bridge mit lokalem IMAP- und SMTP-Server | Bridge und 2 Apps |
| Kein Postfach-Passwort im Mail-Programm | nein, App-Passwort ist Postfach-Zugang | ja. Im Mail-Programm liegt ein lokales Bridge-Passwort, nur an der Bridge gültig | wie C am Desktop |
| Gestohlenes Passwort allein reicht nicht | ja bei Passkey- oder TOTP-Pflicht. Durchsetzbarkeit beider ungeprüft (P6) | ja, gleich | ja, gleich |
| Gerät einzeln sperren | ja, belegt | ungeprüft (P1 oder P7), Restlaufzeit möglich | wie C |
| IMAP/POP3 nach außen zu | nein | ja | ja |
| SMTP-Submission nach außen zu, AUTH auf 25 aus | nein | ja, wenn P2 besteht | wie C |
| Wenige Schritte für Laien | Passwort kopieren und einfügen je Gerät | Bridge installieren, Browser-Login mit Passkey je Gerät | wie C, dazu App |
| iPhone mit Mail-App von Apple | ja | nein, nur Webmail | nein, eigene App |
| Neue Angriffsfläche | Webmail | Webmail, Bridge, Update-Weg, lokale Ports | dazu Apps |

Weg B nach der Entscheidung vom 05.12.2026 (Einschätzung, `docs/roadmap.md`):
- Arbeitstage Aufbau: 158 bis 240. Davon 3 bis 5 (M2a) sind schon erbracht.
- Pflege und Betrieb: 8 bis 14 Arbeitstage pro Monat.
- Die 2 Desktop-Mail-Programme sind in der Recherche nicht geschätzt. Ihre Zahlen sind Einschätzung ohne Quelle.
- Die Webmail (5 bis 10 Arbeitstage) entfällt.
- iPhone mit Mail-App von Apple: nein. Zugang nur über die eigene App (B1).

### Weg A gegen Weg C je Angreifer
Angreifer-Nummern aus `docs/bedrohungsmodell.md`.
| Angreifer | Weg A | Weg C | Unterschied |
|---|---|---|---|
| A1 Passwortlisten gegen das Kontopasswort | Web: Passkey (P6) oder TOTP. IMAP/SMTP: Kontopasswort scheitert mit 2FA (`mail-server.md`) | Web gleich. Keine Mail-Ports offen | kein belegter Unterschied |
| A1, A2 gegen Passwörter an offenen Ports | App-Passwörter an IMAPS und Submission angreifbar. Kontopasswort scheitert dort mit 2FA (belegt) | OAuth-Pfad (P1): keine Mail-Ports offen (P2), keine App-Passwörter angelegt. Rückfall P7: JMAP über HTTPS nimmt App-Passwörter von außen an. Ob JMAP bei 2FA das Kontopasswort ablehnt: ungeprüft (P2), Grund: nicht in der Recherche | OAuth-Pfad: Gewinn C, Größe ungeprüft, Grund: ob Stalwart App-Passwörter zufällig erzeugt, ist nicht in der Recherche. Rückfall P7: kein Gewinn, der Angriff verlagert sich von IMAP auf JMAP |
| A2 Schwachstellen in IMAP-, POP3-, Submission-Diensten | Dienste von außen erreichbar | Nur HTTPS und Port 25 eingehend | Gewinn C: weniger offene Dienste (Ableitung) |
| A3 Phishing des Kontopassworts | Passkey (P6) oder TOTP | gleich | keiner |
| A3 abgegriffenes Geräte-Geheimnis | App-Passwort von überall nutzbar bis zur Löschung | Lokales Bridge-Passwort nur an der Bridge nutzbar | Gewinn C (Ableitung) |
| A4 AiTM | Geschützt nur mit Passkey (P6). TOTP schützt nicht | gleich | keiner |
| A6 Infostealer | App-Passwort im Mail-Programm, von überall nutzbar | Token oder App-Passwort im Schlüsselbund, von überall nutzbar bis Widerruf | kein belegter Unterschied. Schutz durch Schlüsselbund ungeprüft, Grund: nicht recherchiert |
| A7 Gerät verloren | App-Passwort löschen (belegt) | Grant widerrufen (P1) oder App-Passwort löschen (P7). Restlaufzeit des Access-Tokens möglich | A belegt, C ungeprüft |
| A8 Server-Lücken | Mail-Dienste und Webmail | JMAP/HTTPS und Webmail | unklar (Ableitung) |
| A9, A10, A11 | nicht geschützt | nicht geschützt | keiner |
| A12 Update-Weg | kein eigener Client | Bridge-Updates sind neues Ziel | Nachteil C |
| A13 Lokaler Angreifer | entfällt | Lokale Ports, gesichert mit lokalem Passwort | Nachteil C |

Fazit:
- Der Gewinn von C gegenüber A liegt vor allem darin, zwei Mindestpunkte zu erfüllen: kein Postfach-Zugang im Mail-Programm, keine offenen Mail-Ports.
- Dazu kommen weniger offene Dienste und ein Geräte-Geheimnis, das nur lokal gilt.
- Gegen Passwort-Angriffe von außen gewinnt C nur im OAuth-Pfad (P1). Im Rückfall P7 bleibt ein Login mit App-Passwort am JMAP-Endpunkt. Dann entfällt dieser Gewinn.
- Gegen die häufigsten Angriffe (A1, A3) und gegen A4 und A6 schützt C nicht besser als A.
- C bringt neue Risiken (A12, A13) und eigenen Code, den eine Person dauerhaft pflegt.
- Weg B bringt gegenüber C keinen zusätzlichen Schutz laut Bedrohungsmodell (Ableitung).
- Grenzen aller Wege: `docs/bedrohungsmodell.md` Abschnitt "Die Lösung schützt nicht gegen".

## Prüfpunkte
- Die Kriterien "besteht, wenn" sind ein Vorschlag. Der Auftraggeber kann sie ändern.
- Die Grenze von 5 min ist eine Einschätzung ohne Quelle: kurz genug für ein verlorenes Gerät, messbar im Test.
- Ergebnisse von P1, P2, P3, P6, P7: `docs/pruefergebnisse.md`. Messung am 2026-12-04, Stalwart v1.2.3, ein Rechner, JMAP über HTTP statt HTTPS, Test-Domain.
- Übersicht: P1, P2, P3, P7 bestanden. P6 teilweise. P4 entfällt (E8). P5 und P8 ungeprüft.

- P1: Gerätesperre per OAuth in Stalwart. Status: bestanden (vorher ungeprüft, `klaerungen.md` Abschnitt 5).
  - Ergebnis (`pruefergebnisse.md`): Refresh-Token von Gerät 1 nach Widerruf sofort abgelehnt (HTTP 400). Access-Token von Gerät 1 nach 0,2 bis 0,5 s abgelehnt (Grenze 300 s). Gerät 2 unberührt.
  - Zusatz: Zwei Anmeldungen mit derselben Client-ID sind getrennte Grants.
  - Nicht gemessen: ob die Access-Token-Laufzeit unter 10 min einstellbar ist.
  - Ablauf: Zwei Geräte desselben Kontos melden sich an, je als eigener Client. Gerät 1 wird widerrufen.
  - Besteht, wenn alle drei gelten:
    - Das Refresh-Token von Gerät 1 wird beim ersten Versuch nach dem Widerruf abgelehnt.
    - Das Access-Token von Gerät 1 wird spätestens 5 min nach dem Widerruf abgelehnt.
    - Access- und Refresh-Token von Gerät 2 funktionieren nach dem Widerruf weiter.
  - Hinweis: Der Draft verlangt mindestens 10 min Access-Token-Laufzeit (`login-verfahren.md`). Prüft Stalwart den Widerruf nicht bei jedem Request, fällt P1 durch, außer die Laufzeit wird unter den Draft-Wert gesenkt (Ableitung).
- P2: Von außen erreichbar ist nur, was der Weg braucht. Status: bestanden mit Grenzen (vorher ungeprüft für Submission, AUTH auf 25 und JMAP-Login).
  - Ergebnis (`pruefergebnisse.md`): Ports 143, 993, 110, 995, 465, 587, 4190 vom Host und aus dem Docker-Netz zu. Port 25 bietet AUTH nicht an und antwortet auf einen AUTH-Versuch mit 503. HTTP-Listener liegt auf 18480. JMAP lehnt das Kontopasswort bei aktivem 2FA ab (HTTP 402).
  - Grenzen: POP3 und ManageSieve haben im Test-Server keinen Listener. Nicht geprüft: anderer Rechner im LAN, JMAP über HTTPS, Standard-Listener von Stalwart.
  - Festgehalten, nicht Kriterium: JMAP nimmt das Kontopasswort ohne 2FA und App-Passwörter an (HTTP Basic, volle Adresse als Benutzername).
  - Besteht, wenn alle gelten:
    - IMAP und POP3 (143, 993, 110, 995) nicht erreichbar.
    - Submission-Listener nicht erreichbar. Welche Ports Stalwart dafür öffnet: ungeprüft, Grund: nicht in der Recherche.
    - ManageSieve nicht erreichbar.
    - Port 25 nimmt Mail an, lehnt AUTH aber ab. Ob Stalwart das kann: ungeprüft, Grund: nicht in der Recherche.
    - HTTP-Listener nicht auf 8080.
    - JMAP über HTTPS lehnt das Kontopasswort bei aktivem 2FA ab. Ungeprüft, Grund: Recherche belegt die 2FA-Regel nur für IMAP, POP3, SMTP (`mail-server.md`).
  - Festhalten, nicht Kriterium: Ob JMAP ein App-Passwort von außen annimmt. Das Ergebnis bestimmt den Gewinn von C gegen A1/A2 (siehe "Weg A gegen Weg C je Angreifer").
- P3: Lesen und Senden per JMAP mit Bearer-Token aus OAuth gegen Stalwart. Status: bestanden (`pruefergebnisse.md`). Mail alice an bob gesendet und gelesen, Betreff und Inhalt gleich. Nicht geprüft: ob JMAP den Scope des Tokens prüft.
  - Besteht, wenn: Eine Test-Mail wird per JMAP gesendet und kommt im Test-Postfach an. Sie wird per JMAP gelesen, Betreff und Inhalt stimmen.
- P4: Webmail-Login über Stalwart-OIDC per Passkey. Status: entfällt am 05.12.2026 (E8: kein eigenes Webmail). Ungeprüft bleibt, ob eine extern angebundene Webmail das kann (`bridges-lizenzen.md`). Das prüft der, der sie anbindet.
- P5: Reife von `imap-codec` und `imap-next` als Grundlage für den lokalen IMAP-Server der Bridge in Rust (E5). Status: ungeprüft. Grund: Recherche nennt nur Parser und Protokollschicht von den Repo-Seiten. Ob `imap-next` die Server-Rolle trägt, ist nicht belegt (`bridges-lizenzen.md`). Vorher bezog sich P5 auf Gluon und `go-imap` v2.
  - Besteht, wenn alle gelten:
    - Ein Prototyp mit JMAP-Backend steht in höchstens 3 Arbeitstagen (Einschätzung ohne Quelle).
    - Ein Kommandozeilen-Test-Client führt LOGIN, LIST, SELECT, FETCH, STORE und IDLE gegen die Bridge erfolgreich aus.
    - Die LICENSE-Dateien von `imap-codec` und `imap-next` nennen Apache-2.0 oder MIT. Bisher nur von der Repo-Seite belegt (`bridges-lizenzen.md`).
    - Beide Bibliotheken haben eine Änderung in den letzten 12 Monaten.
  - Die Server-Seite (Befehle annehmen, Zustand je Verbindung, Storage) ist in Rust Eigenbau, weil kein fertiger IMAP-Server-Baustein gefunden wurde (`bridges-lizenzen.md`).
  - Fällt P5 durch: E5 neu bewerten (Go mit Gluon oder `go-imap` v2 als Gegenoption, ungeprüft) oder den lokalen IMAP-Server mit mehr Eigenbau planen.
- P6: Stalwart erzwingt Passkey oder schaltet den Passwort-Login auf der OAuth-Seite ab. Status: teilweise bestanden (`pruefergebnisse.md`). Vorher ungeprüft, Grund: Recherche belegt nur, dass Passkey Passwort und TOTP ersetzen kann (`mail-server.md`).
  - Ergebnis TOTP: Der Admin setzt TOTP je Konto. Das Kontopasswort allein wird abgelehnt: OAuth `mfaRequired`, JMAP HTTP 402, IMAP und SMTP curl-Exit 67. Mit gültigem Code klappt der Login.
  - Abschalten durch den Kunden über `x:Account/set`: Methodenfehler `forbidden`. Andere Wege (WebUI-Kontoseite, eigene Credential-Endpunkte): ungeprüft. Pflicht ist damit nur teilweise belegt.
  - Nicht prüfbar im Aufbau: Passkey (braucht Browser und öffentliche URL). TOTP als Pflicht für alle Konten per Einstellung: Doku nennt keine, der Admin setzt es je Konto.
  - Nicht getestet: TOTP-Code im IMAP/SMTP-Login.
  - Mit prüfen: Ob ein Konto mit Passkey als "2FA aktiv" gilt, sodass das Kontopasswort an IMAP/SMTP scheitert.
  - Rückfall: TOTP-Pflicht je Konto. Stalwart kann TOTP (`bridges-lizenzen.md`).
  - Mit prüfen: Ob der Betreiber TOTP je Konto erzwingen kann, sodass der Kunde es nicht abschalten kann. Ungeprüft, Grund: Recherche belegt nur, dass Stalwart TOTP kann.
  - Besteht, wenn: Passkey oder TOTP ist für das Testkonto Pflicht, und das Kontopasswort allein wird an OAuth-Seite, IMAP und SMTP abgelehnt.
- P7: JMAP mit App-Passwort. Status: bestanden (`pruefergebnisse.md`). Vorher ungeprüft, Grund: Recherche belegt App-Passwörter nur für IMAP, POP3, SMTP (`mail-server.md`).
  - Ergebnis: Lesen und Senden gehen. Gelöschtes App-Passwort nach 0,2 bis 0,4 s abgelehnt (Grenze 300 s). Zweites App-Passwort bleibt gültig.
  - Besteht, wenn alle gelten:
    - Lesen und Senden per JMAP mit App-Passwort gelingen.
    - Ein gelöschtes App-Passwort wird spätestens 5 min nach dem Löschen abgelehnt.
    - Ein zweites App-Passwort desselben Kontos funktioniert danach weiter.
  - Folge bei Bestehen: JMAP nimmt App-Passwörter auch von außen an. Passwort-Angriffe verlagern sich von IMAP auf JMAP (Ableitung).
- P8: Stalwart Community gibt den Login an einen externen OIDC-Dienst (Authelia, Authentik) ab und behält dabei Geräte-Sperre und JMAP-Tokens. Status: ungeprüft (neu am 05.12.2026, E4).
  - Grund: Recherche hat nur einen Suchauszug "Stalwart mit externem OIDC (nimmt nur fertige Tokens an)" (`login-verfahren.md`). Externe Provider müssen das Public-Clients-Profil voll können, sonst fallen Apple Mail u. a. aus (`mail-server.md`). Zu Authelia gibt es nichts in der Recherche. Die Lizenz von Authentik ist ungeprüft (ADR 0002).
  - Besteht, wenn alle gelten (Vorschlag, der Auftraggeber kann ändern):
    - Ein Testkonto meldet sich über den externen OIDC-Dienst an, ohne Stalwart-Passwort.
    - Gerät 1 wird widerrufen. Sein Token wird spätestens 5 min danach abgelehnt. Gerät 2 funktioniert weiter (Maßstab P1).
    - Lesen und Senden per JMAP mit dem Token gelingen (Maßstab P3).
    - Benutzer und Passwort allein werden am externen Dienst abgelehnt (Maßstab P6).
  - Fällt P8 durch: Login nur über Stalwart. Externe Dienste gehen dann nicht.

## Entscheidungen

### E1: Welcher Weg?
- **Entschieden am 05.12.2026:** Weg B. Bridge plus Apps, volles Zielbild.
- **Abweichung von der Empfehlung:** Die Empfehlung unten war Stufenplan mit Weg A zuerst, Weg C als Ausbau, Weg B nicht empfohlen. Belegte Folgen der Abweichung:
  - Aufwand: 158 bis 240 Arbeitstage statt 43 bis 70 für Weg C (Einschätzung, `docs/roadmap.md`). Die Desktop-Mail-Programme sind ohne Quelle geschätzt.
  - Pflege: 8 bis 14 Arbeitstage pro Monat statt 3 bis 5 für Weg C (Einschätzung).
  - Schutz: Weg B bringt gegenüber Weg C keinen zusätzlichen Schutz laut Bedrohungsmodell (Ableitung, Fazit "Weg A gegen Weg C je Angreifer"). Neue Angriffsfläche durch die Apps.
  - iPhone: Die Mail-App von Apple geht nicht mehr. Zugang nur über die eigene App (B1).
- **Worum es geht:** Wie viel eigene Software wird gebaut? Daran hängen Aufwand, Pflege und Sicherheitsgewinn.
- **Optionen:** Weg A Standard-Mittel / Weg C Mittelweg / Weg B Bridge und Apps. Siehe "Wege im Vergleich".
- **Folge:** A ist schnell und billig im Betrieb, erfüllt aber 2 Mindestpunkte nicht. C erfüllt alle Mindestpunkte für Desktop und Browser, wenn P1 oder P7 sowie P2 und P3 bestehen. C schützt gegen die häufigsten Angriffe nicht besser als A und kostet dauerhaft Pflege. B kostet mehr als das Doppelte von C ohne zusätzlichen Schutz.
- **Empfehlung:** Stufenplan.
  - Stufe 1: Weg A sofort (M2a, M3, M4). Diese Bausteine braucht C ohnehin. Vorbehalt: P6.
  - Stufe 2: Ausbau zu Weg C nur, wenn der Auftraggeber an "kein Passwort im Mail-Programm" und "IMAP/POP3 nach außen zu" festhält und diese Prüfpunkte nach ihren Kriterien bestehen: P1 oder P7, dazu P2, P3 und P5.
  - Weg B nicht empfohlen.
  - Grund: A kostet 14 bis 25 Arbeitstage. Belegt ist dabei nur: Mit aktivem 2FA scheitert das Kontopasswort an IMAP/POP3/SMTP, und App-Passwörter sind einzeln sperrbar. Passkey-Pflicht und erzwingbares TOTP sind ungeprüft (P6).
  - Grund: Der Mehrwert von C ist vor allem die Erfüllung der zwei Mindestpunkte (siehe Fazit oben).

### E2: Mail-Server
- **Entschieden am 05.12.2026:** Stalwart. Das entspricht der Empfehlung, keine Abweichung.
- **Worum es geht:** Welche Server-Software läuft je Kunde? Siehe ADR 0003.
- **Optionen:** Stalwart Community / klassischer Stack Postfix, Dovecot, rspamd, Roundcube / Mailcow / Mailu oder Maddy.
- **Folge:** Stalwart bringt JMAP, OAuth, Passkeys, TOTP und App-Passwörter mit. Der klassische Stack braucht dafür Zusatzbausteine und kann kein JMAP. Mailcow braucht mindestens 6 GiB RAM.
- **Empfehlung:** Stalwart Community, unverändert betrieben, Version gepinnt. Gilt für alle Wege.
- Vorbehalt: AGPL-Lesart ist keine Rechtsberatung (`klaerungen.md` Abschnitt 2). Migration bestehender Postfächer: ungeprüft, Grund: nicht recherchiert.

### E3: Protokoll zwischen Client und Server
- **Entschieden am 05.12.2026:** JMAP. Das entspricht der Empfehlung, keine Abweichung. Das eigene Desktop-Mail-Programm spricht JMAP direkt. Die Bridge übersetzt für fremde Mail-Programme.
- **Worum es geht:** Wie sprechen Bridge, Apps und Web mit dem Server? Nur bei Weg C oder B. Siehe ADR 0001.
- **Optionen:** JMAP über HTTPS / IMAP über Tunnel / IMAP-Proxy mit OAUTHBEARER / eigene HTTPS-API.
- **Folge:** JMAP hält IMAP/POP3 und Submission nach außen zu und passt zu Tokens. Die Bridge muss dafür lokal einen IMAP-Server auf JMAP bauen. Ein gepflegter fertiger Proxy fehlt (`klaerungen.md` Abschnitt 4).
- **Empfehlung:** JMAP über HTTPS. Lokale Ports der Bridge nur auf 127.0.0.1, mit Zufalls-Passwort je Installation im Schlüsselbund.

### E4: Login und Geräte-Anmeldung
- **Entschieden am 05.12.2026:** OAuth über Stalwart. Zusätzlich sollen Authelia und Authentik als externe Login-Dienste anbindbar sein.
- **Abweichung von der Empfehlung:** Der Kern entspricht der Empfehlung (OAuth). Neu ist die Anbindung externer Login-Dienste. Belegte Folge:
  - Ob Stalwart Community den Login an einen externen OIDC-Dienst abgeben kann und dabei Geräte-Sperre und JMAP-Tokens behält: ungeprüft. Neuer Prüfpunkt P8.
  - Externe OIDC-Provider müssen das Public-Clients-Profil voll können, sonst fallen Apple Mail u. a. aus (`mail-server.md`).
  - Lizenz von Authentik ungeprüft (ADR 0002). Authelia nicht in der Recherche.
  - Zusätzlicher Dienst im Betrieb je Kunde oder zentral. Aufwand nicht geschätzt (ungeprüft, nicht recherchiert).
- **Vermerkt:** Benutzer plus Passwort allein bleibt ein Verstoß gegen den Mindestpunkt "gestohlenes Passwort reicht nicht" (`docs/auftrag.md`).
- **Worum es geht:** Wie meldet sich ein Gerät an, und wie wird es gesperrt? Siehe ADR 0002.
- **Optionen:** OAuth Auth Code + PKCE mit Passkey / Device Flow / Client-Zertifikat (mTLS) / App-Passwort je Gerät im Mail-Programm (Weg A) / App-Passwort je Gerät in der Bridge / eigener Server-Teil mit Geräteliste.
- **Folge:** OAuth mit Passkey erfüllt "kein Passwort im Mail-Programm" und "gestohlenes Passwort reicht nicht". Die Sperre je Gerät ist für OAuth ungeprüft (P1). Ein App-Passwort in der Bridge ist belegt einzeln sperrbar und braucht keinen Eigenbau, aber JMAP damit ist ungeprüft (P7). Ein eigener Server-Teil kostet 5 bis 10 Arbeitstage (Einschätzung) und dauerhafte Pflege.
- **Empfehlung:** Für Weg C in dieser Reihenfolge: OAuth (wenn P1 besteht), sonst App-Passwort in der Bridge (wenn P7 besteht), sonst eigener Server-Teil als neue Entscheidung. Konto-Login mit Passkey-Pflicht (P6), Rückfall TOTP-Pflicht. Für Weg A: App-Passwort je Gerät plus Passkey oder TOTP.

### E5: Sprache und Framework
- **Entschieden am 05.12.2026:** Rust. Begründung des Auftraggebers: Performance.
- **Abweichung von der Empfehlung:** Die Empfehlung unten war Go. Belegte Folgen der Abweichung (Recherche):
  - Der Kern ist mit iOS und Android teilbar, über UniFFI (Swift und Kotlin, MPL-2.0; `plattformen-verteilung.md`).
  - Rust hat den besseren JMAP-Client: `jmap-client`, Apache-2.0 oder MIT (`bridges-lizenzen.md`).
  - Für den lokalen IMAP-Server der Bridge gibt es keinen fertigen Server-Baustein mit Storage. `imap-codec` und `imap-next` sind nur Parser und Protokollschicht (`bridges-lizenzen.md`). Der Server ist Eigenbau und dauerhaft zu pflegen.
  - Eine Rust-SMTP-Server-Bibliothek ist nicht recherchiert (ADR 0004).
  - Reife von `imap-codec` und `imap-next`: ungeprüft. P5 ist darauf umgestellt.
  - Lernkurve: höchste der Optionen (Einschätzung, `plattformen-verteilung.md`).
  - Performance als Begründung: keine Messung in der Recherche, ungeprüft.
  - Ein Aufschlag auf die Arbeitstage ist nicht geschätzt. P5 liefert den ersten Beleg.
- **Worum es geht:** In welcher Sprache entsteht der Bridge-Kern? Nur bei Weg C oder B. Siehe ADR 0004.
- **Optionen:** Go / Rust mit UniFFI / Kotlin Multiplatform / Flutter / React Native / Tauri 2.
- **Folge:** Go hat MIT-Bausteine für lokalen IMAP- und SMTP-Server. Rust hat den besseren JMAP-Client und teilt besser mit Mobil, aber keinen IMAP-Server-Baustein.
- **Empfehlung:** Go für den Bridge-Kern. Server-Teil ohne eigenen Code (konfiguriertes Stalwart). Vorbehalt P5.

### E6: Recovery bei verlorenem Passkey
- **Stand:** offen. Der Auftraggeber hat am 05.12.2026 nicht entschieden. M3 (Server-Vorlage) braucht diese Entscheidung (`docs/roadmap.md`).
- **Was ist ein Synced Passkey?** Nur soweit die Recherche es stützt:
  - Ein Synced Passkey ist ein Multi-device Credential. Er ist ein client-side discoverable credential (`login-verfahren.md`, W3C-Seite).
  - Er wird zwischen Geräten synchronisiert. Dafür gibt es die Flags BE (backup eligible) und BS (backup state) (`login-verfahren.md`).
  - Nach NIST erreicht er AAL2, aber nicht AAL3 (`login-verfahren.md`, `bedrohungen.md`).
  - Stalwart erlaubt ihn, wenn er discoverable ist und User Verification nutzt (`mail-server.md`).
  - Ungeprüft: dass er dauerhaft im Passwort-Tresor der Plattform liegt, vor einem Geräteverlust auf andere Geräte verteilt wird und seine Sicherheit am Plattform-Konto hängt. Grund: Das ist die Beschreibung des Auftraggebers, die Recherche stützt es nicht im Wortlaut. Die Folge für Recovery (Verlust des Plattform-Kontos) ist Ableitung.
- **Worum es geht:** Wie kommt ein Kunde wieder rein, wenn sein Passkey-Gerät weg ist? Recovery ist eine bekannte Schwachstelle (`bedrohungen.md`).
- **Optionen:** Synced Passkey über das Plattform-Konto / zweiter Passkey bei der Einrichtung / Reset durch den Betreiber nach Identitätsprüfung / Reset per E-Mail.
- **Folge:** Synced Passkeys sind auf AAL2 erlaubt und in Stalwart zugelassen (`login-verfahren.md`, `mail-server.md`). Reset per E-Mail ist nach NIST als Out-of-Band-Kanal verboten (`bedrohungen.md`). Ein Reset durch den Betreiber kostet Zeit des Betreibers (Ableitung).
- **Empfehlung:** Synced Passkey als Standard. Reset nur durch den Betreiber, nie per E-Mail. Das Verfahren der Identitätsprüfung legt der Auftraggeber fest.
- Ungeprüft: FIDO-Empfehlung für mehrere Authenticators. Grund: nur Suchauszug (`login-verfahren.md`).

### E7: Verteilung und Updates
- **Entschieden am 05.12.2026:** Updates über GitHub Releases. Das Projekt ist Open Source. Hinweis des Auftraggebers: Das GitHub-Repo ist derzeit privat.
- **Abweichung von der Empfehlung:** Die Empfehlung unten war macOS Direktvertrieb mit Sparkle 2. Belegte Folgen:
  - Lizenzfragen neu bewerten: Die Faustregel "GPL und AGPL nicht in Closed Source" (`bridges-lizenzen.md`) gilt für ein verteiltes Closed-Source-Produkt. Bei einem offenen Projekt hängt die Verträglichkeit von der gewählten Lizenz ab (E9). Juristisch ungeprüft.
  - ADR 0004 ging von "später evtl. Closed Source" aus. Das entfällt.
  - iOS: Verteilung laut Recherche nur über den App Store (99 USD pro Jahr, DSA-Trader-Status, Kontaktdaten öffentlich; `plattformen-verteilung.md`). Andere Wege sind nicht recherchiert.
  - Bulwark nennt neben AGPL eine eigene vorläufige Erlaubnis für App-Store-Vertrieb (`bridges-lizenzen.md`). Das deutet auf eine Spannung zwischen Copyleft und App Store hin (Ableitung, ungeprüft).
  - macOS: Notarisierung bleibt für Laien-Kunden nötig. Signatur mit Developer ID, Hardened Runtime, Notarisierung, Stapling (`plattformen-verteilung.md`).
  - Windows: Signatur-Frage bleibt (Artifact Signing für ein Einzelunternehmen ungeprüft, ADR 0005).
  - Wie die Programme Updates aus GitHub Releases holen (Sparkle-Appcast, eigener Prüfer, Signaturprüfung): ungeprüft, nicht recherchiert. Signierte Updates bleiben nötig (A12, `docs/bedrohungsmodell.md`).
  - Ob Kunden Releases eines privaten Repos laden können: ungeprüft, nicht recherchiert. Das Repo ist derzeit privat.
  - Das Repo enthält alle Bausteine als Unterordner (siehe "Bausteine und Repo-Aufbau"). Ob GitHub Releases mit einem Repo für 7 Bausteine sauber trennbar ist: ungeprüft.
- **Worum es geht:** Wie kommt die Bridge auf die Geräte und wie bleibt sie aktuell? Nur bei Weg C oder B. Siehe ADR 0005.
- **Optionen:** macOS Direktvertrieb mit Notarisierung oder Mac App Store / Windows mit Artifact Signing, OV-Zertifikat oder Microsoft Store.
- **Folge:** Apple kostet 99 USD pro Jahr. Artifact Signing ab 9,99 USD pro Monat, für Einzelpersonen nur USA oder Kanada. Store-Vertrieb macht Kontaktdaten öffentlich.
- **Empfehlung:** macOS Direktvertrieb mit Developer ID, Notarisierung und Sparkle 2. Windows erst nach Klärung der Signatur für ein Einzelunternehmen.

### E8: Webmail
- **Entschieden am 05.12.2026:** Kein eigenes Webmail. Die offene API (JMAP) erlaubt jedem, ein Webmail oder anderes anzubinden. Der Baustein Webmail entfällt.
- **Abweichung von der Empfehlung:** Die Empfehlung unten war Bulwark Webmail. Belegte Folgen:
  - Zugriff im Browser gibt es nur über extern angebundene Software.
  - Meilenstein M4 (Webmail mit Passkey) entfällt. P4 entfällt. Die Analyse zu Bulwark und Roundcube unten bleibt als Hintergrund.
  - Der Betreiber muss JMAP von außen über HTTPS anbieten. Das ist ohnehin der Weg der eigenen Clients (ADR 0001).
  - Kunden ohne Bridge, Desktop-Programm oder App haben nur Fremdsoftware. Aus der Baustein-Liste abgeleitet: Linux ist nicht abgedeckt.
  - Roundcube aus dem klassischen Stack entfällt mit dem Wechsel auf Stalwart (E2).
  - Die Angriffsfläche eines eigenen Webmail (A8, Beispiel Roundcube CVE-2025-49113) entfällt. Extern angebundene Software bringt ihre eigene mit.
- **Worum es geht:** Welche Webmail nutzen Browser und Smartphones? Gilt für alle Wege.
- **Optionen:** Bulwark Webmail / Roundcube / SnappyMail.
- **Folge:** Bulwark spricht JMAP zu Stalwart und hat OAuth2/OIDC dokumentiert, Lizenz AGPL-3.0 (`bridges-lizenzen.md`). Roundcube-Passkey-Plugin entsperrt nur ein gespeichertes IMAP-Passwort (`bridges-lizenzen.md`). Roundcube hatte CVE-2025-49113 mit CVSS 9,9 (`bedrohungen.md`). SnappyMail: Passkey und OIDC ungeprüft.
- **Empfehlung:** Bulwark Webmail, unverändert betrieben, unter Vorbehalt.
  - Ungeprüft: Wartungsstand und Reife von Bulwark. Grund: Repo-Seiten zeigen keine Releases (`bridges-lizenzen.md`).
  - Ungeprüft: Passkey-Login über Stalwart-OIDC (P4).
  - Vor M4 prüfen. Fällt Bulwark durch, ist E8 neu zu entscheiden.

### E9: Welche Open-Source-Lizenz?
- **Stand:** offen. Neu am 05.12.2026 aus E7 (das Projekt ist Open Source). Kein Rechtsrat. Vor der Veröffentlichung juristisch prüfen.
- **Worum es geht:** Unter welcher Lizenz stehen die 7 Bausteine? Daran hängen Weiterverwendung durch Dritte, App-Store-Vertrieb und die Verträglichkeit mit den Bausteinen.
- **Optionen und Folge** (Quelle `bridges-lizenzen.md`):
  - MIT oder Apache-2.0 (auch dual): Dritte dürfen den Code auch in Closed Source nutzen, mit Lizenztext und Copyright-Hinweis. Die Rust-Bausteine `jmap-client`, `imap-codec` und `imap-next` stehen unter Apache-2.0 oder MIT.
  - GPL-3.0 (Vorbild Proton Bridge): Weitergaben müssen offen bleiben. Verträglichkeit mit App-Store-Vertrieb: ungeprüft, Grund: nicht recherchiert. Siehe Hinweis zu Bulwark unter E7.
  - AGPL-3.0 (wie Stalwart): Copyleft greift auch bei Netzbetrieb. Für Clients ohne Servereinsatz bringt das keinen Vorteil gegenüber GPL (Ableitung).
  - Weitere Lizenzen: nicht recherchiert.
  - Je Baustein eine eigene Lizenz ist möglich. Aufwand und Folgen: ungeprüft.
  - Beiträge Dritter (Contributor-Vereinbarung): ungeprüft, nicht recherchiert.
  - Der Server `mailserver` ist konfiguriertes Stalwart (AGPL-3.0). Eigene Dateien dort (Konfiguration, Skripte) fallen unter die gewählte Lizenz. Ob das Stalwart-Lizenz berührt: ungeprüft.
- **Empfehlung (mit Vorbehalt):** Apache-2.0 oder MIT für alle eigenen Bausteine.
  - Grund: Passt zu den gewählten Bausteinen und hält die Verträglichkeit offen (Ableitung).
  - Grund: Keine Copyleft-Frage beim App Store (ungeprüft).
  - Vorbehalt: Keine Rechtsberatung. Wer so lizenziert, erlaubt Dritten auch Closed-Source-Forks. Das ist eine Entscheidung des Auftraggebers.
  - Vorbehalt: Das Repo ist derzeit privat. Die Lizenz ist vor der Öffentlichmachung festzulegen.

## Bausteine und Repo-Aufbau
Entschieden am 05.12.2026. Alle Bausteine liegen in einem Repo als Unterordner. Keine Git-Submodule. Die Ordner sind noch nicht angelegt.
| Ordner | Inhalt | Spricht mit |
|---|---|---|
| `mailserver` | Stalwart-Konfiguration, Prüfaufbau-Vorlage | Server selbst |
| `mailbridge-apple` | Bridge für macOS | JMAP zum Server, lokal IMAP und SMTP für fremde Mail-Programme |
| `mailbridge-windows` | Bridge für Windows | wie macOS |
| `desktopmail-apple` | Eigenes Mail-Programm für macOS | JMAP direkt |
| `desktopmail-windows` | Eigenes Mail-Programm für Windows | JMAP direkt |
| `appmail-ios` | Eigene Mail-App für iOS | JMAP direkt |
| `appmail-android` | Eigene Mail-App für Android | JMAP direkt |
- Bridge und eigenes Desktop-Mail-Programm werden beide gebaut. Beide sind einzeln herunterladbar.
- Das eigene Mail-Programm spricht JMAP direkt. Die Bridge übersetzt für fremde Mail-Programme.
- Vorschlag (Name nicht entschieden): Ordner `kern` für den gemeinsamen Rust-Kern. Er enthält JMAP-Client, OAuth-Client und Schlüsselbund-Zugriff. Die Bridges und die Apps binden ihn ein, die Apps über UniFFI (E5).
  - Der lokale IMAP- und SMTP-Server der Bridge gehört nur zu den Bridges. Ob er in `kern` oder in `mailbridge-*` liegt: offen.
  - Wie Windows-Programm und Apple-Programm ihre Oberfläche bauen (nativ oder geteilt): offen. ADR 0004 hat die Oberfläche nicht entschieden.
- Der Baustein Webmail entfällt (E8).
- Jeder neue Ordner braucht eine `CLAUDE.md` (Regel des Projekts).

## Meilenstein 2: was ohne Entscheidung baubar ist
Stand 05.12.2026: M2a ist gebaut (Ergebnisse oben bei den Prüfpunkten). M2b ist durch E1, E3, E4 und E5 freigegeben. Nächster Meilenstein: Bridge-Kern als Kommandozeilen-Programm für macOS in Rust gegen den vorhandenen Prüfaufbau (`pruefaufbau/`). Der Abschnitt unten ist der Stand vom 04.12.2026.
Ohne Entscheidung baubar (M2a):
- M2a ist ein Prüfaufbau für Stalwart, den in E2 empfohlenen Kandidaten. Er legt E2 nicht fest.
- Er versorgt E2 mit Belegen über P1, P2, P3, P6 und P7. Die Ergebnisse dienen auch E1 und E4.
- Risiko: Wählt der Auftraggeber in E2 den klassischen Stack oder einen anderen Server, sind die 3 bis 5 Arbeitstage für M2a (Einschätzung) weitgehend verloren.
- Diese Annahme steht auch im Abschnitt "Annahmen".

Inhalt von M2a:
- Test-Mail-Server Stalwart lokal im Container. Version gepinnt. HTTP-Listener nicht auf 8080. Container nach jedem Testlauf stoppen.
- Tests gegen die Kriterien im Abschnitt "Prüfpunkte":
- Test P2: IMAP, POP3, Submission und ManageSieve von außen nicht erreichbar. Port 25 lehnt AUTH ab. JMAP lehnt das Kontopasswort ab. Annahme von App-Passwörtern an JMAP festhalten.
- Test Login: OAuth mit Testkonto gegen Stalwart.
- Test P1 Gerät sperren: Refresh-Token von Gerät 1 sofort abgelehnt, Access-Token spätestens nach 5 min, Gerät 2 bleibt gültig.
- Test P3: Test-Mail per JMAP senden und lesen.
- Test P6: Passkey- oder TOTP-Pflicht. Kontopasswort allein an OAuth-Seite, IMAP und SMTP abgelehnt.
- Test P7: Lesen und Senden per JMAP mit App-Passwort. Gelöschtes App-Passwort spätestens nach 5 min abgelehnt, zweites bleibt gültig.
- Werkzeuge: Standard-Kommandozeilen-Werkzeuge. Kein Produktcode.
- Passkey im automatischen Test: ungeprüft, wie automatisierbar. Grund: Passkeys brauchen Browser und öffentliche URL (`mail-server.md`).

Wartete auf Entscheidung (M2b), seit 05.12.2026 entschieden. Offen bleiben E6, E9 und die Prüfpunkte P5 und P8:
- Bridge-Kern als CLI für macOS. Wartete auf E1 (Weg A hat keine Bridge), E3, E4 und E5.
- Lesen und Senden über die Bridge mit Mail-Programm oder Test-Client. Wartet auf den Bridge-Kern.
- Eigener Server-Teil vor Stalwart. Nur wenn P1 und P7 durchfallen. Dann neue Entscheidung.
- Verteilung, Signatur, Updates (E7). Nicht in Meilenstein 2.

## Annahmen
Annahmen des Laufs:
- Die Arbeit läuft auf dem Branch worktree-mail-bridge-m1. Der Push geht auf einen eigenen Branch im Remote, nie auf main.
- Meilenstein 2 baut nur, was von offenen Entscheidungen des Auftraggebers unabhängig ist. Der Zuschnitt folgt nach Meilenstein 1 aus docs/entscheidungen.md. Alles andere wartet auf den Auftraggeber.
- Eine Zusammenfassung der Recherche mit Quellen liegt im Repo unter docs/recherche/.

Weitere Annahme des Laufs (Vorgabe des Laufs):
- M2a baut ohne Entscheidung E2 einen lokalen Prüfaufbau mit Stalwart, dem in E2 empfohlenen Kandidaten. Er liefert Belege für E2 (P1, P2, P3, P6, P7). Risiko: Wählt der Auftraggeber den klassischen Stack oder einen anderen Server, sind 3 bis 5 Arbeitstage (Einschätzung) weitgehend verloren.

Annahmen dieses Dokuments:
- Arbeitstage und Pflege-Tage sind Einschätzung für eine Person.
- Arbeitstage der beiden eigenen Desktop-Mail-Programme und deren Pflege sind Einschätzung ohne Quelle. Die Recherche schätzt sie nicht.
- Die Abweichungen von der Empfehlung (E1, E5, E7, E8) und die Erweiterung in E4 stehen so, wie der Auftraggeber am 05.12.2026 entschieden hat. Nichts darüber hinaus ist hineingedeutet.
- Weg A setzt auf Stalwart. Mit dem klassischen Stack wären Passkeys und Geräte-Tokens Zusatzbausteine (`mail-server.md`).
- Basis für den Sicherheitsgewinn ist Passwort-Login an offenem IMAP/POP3. Ungeprüft, ob das dem Zustand bestehender Server entspricht.
- Dokumente nennen den Auftraggeber nicht mit Namen. Grund: Regel "Personen nie mit Namen nennen".
