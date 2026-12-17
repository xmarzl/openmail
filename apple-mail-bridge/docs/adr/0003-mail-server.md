# ADR 0003: Wahl des Mail-Servers
- Status: Entschieden am 05.12.2026. Wahl: Option A, Stalwart Community. Entspricht der Empfehlung.
- Stand: 2026-12-05
- Der Text unten ist die Analyse vom 04.12.2026.
- Prüfergebnis P2 (`docs/pruefergebnisse.md`, Stalwart v1.2.3, Testaufbau): bestanden mit Grenzen. IMAP, POP3, Submission, ManageSieve nicht erreichbar, AUTH auf Port 25 abgelehnt (503), JMAP lehnt das Kontopasswort bei aktivem 2FA ab. Nicht geprüft: Standard-Listener, anderer Rechner im LAN, JMAP über HTTPS.
- Weg B ist gewählt. Es gilt die Listener-Empfehlung für Wege mit Bridge. Ein eigenes Webmail gibt es nicht (E8). Roundcube entfällt.
- Der Ordner für den Baustein: `mailserver` (noch nicht angelegt).
- Quellen: `docs/recherche/mail-server.md`, `docs/recherche/klaerungen.md` Abschnitte 1, 2 und 6, `docs/recherche/bridges-lizenzen.md`, `docs/recherche/login-verfahren.md`.

## Kontext
- Ein Mail-Server je Kunde im Hoster-Konto des Kunden. Wenige Postfächer. Ein Betreiber. Quelle: `docs/auftrag.md`.
- Heutiger Stack: Postfix / Dovecot / OpenDKIM / rspamd / Roundcube. Quelle: `docs/auftrag.md`.
- ADR 0001 empfiehlt JMAP. ADR 0002 empfiehlt OAuth mit Passkey.

## Optionen
### A: Stalwart (Community, AGPL-3.0)
- Eine Binary mit JMAP, IMAP, POP3, SMTP, ManageSieve, CalDAV/CardDAV. Quelle: `bridges-lizenzen.md`.
- In Community enthalten: OIDC, Passkeys, App-Passwörter, OAuth 2.0 (Device Flow, PKCE), JMAP. Quelle: `klaerungen.md` Abschnitt 1.
- Nur Enterprise: u. a. Multi-Tenancy, SCIM, Wiederherstellung gelöschter Konten, Sharding. Quelle: `klaerungen.md` Abschnitt 1.
- Zusage: Kein Open-Source-Feature wandert in Enterprise. Quelle: `klaerungen.md` Abschnitt 1.
- Enterprise-Lizenz ist SELv2. Quelle: `klaerungen.md` Abschnitt 1.
- IMAP/POP3 abschalten: Listener löschen oder `bind` auf 127.0.0.1, wirkt nach Neustart. Quelle: `mail-server.md`.
- Listener gibt es für smtp, lmtp, http, imap, pop3, manageSieve, je mit Feld `bind`. Quelle: `mail-server.md`. Submission und ManageSieve lassen sich damit ebenso löschen oder auf 127.0.0.1 binden (Ableitung).
- Welche Submission-Ports Stalwart im Standard öffnet: ungeprüft. Grund: Recherche nennt im Standardsatz nur IMAPS 993 und POP3S 995 (`mail-server.md`).
- Ob Stalwart AUTH auf dem SMTP-Listener für Port 25 abschalten kann: ungeprüft (P2). Grund: nicht in der Recherche.
- JMAP nach außen nur über HTTPS (RFC 8620 §1.7, `mail-server.md`). Wie Stalwart TLS am HTTP-Listener einschaltet: ungeprüft. Grund: nicht in der Recherche.
- Standard-Listener `http` liegt auf `[::]:8080`. Umlegen über Feld `bind`. Quelle: `klaerungen.md` Abschnitt 6. Projektregel: 8080 nie belegen.
- Betrieb: DKIM automatisch, Spamfilter eingebaut, DNS-Verwaltung. Quelle: `mail-server.md`.
- RAM: Default-Limits etwa 2,4 GiB, anpassbar. Quelle: `mail-server.md`. Reale Nutzung auf kleinem VPS: ungeprüft, Grund: keine Messung.
- Releases etwa wöchentlich. v1.0.0 am 2026-10-26. Passkeys seit v1.1.0. Quelle: `mail-server.md`.
- Breaking Changes: v0.16 entfernte die REST-API. Upgrade auf v1 nur per Migrationswerkzeug. Quelle: `mail-server.md`.
- AGPL bei unverändertem Betrieb: Pflicht aus Abschnitt 13 knüpft laut Wortlaut an Änderung. Quelle: `klaerungen.md` Abschnitt 2. Eigene Lesart, keine Rechtsberatung. Juristisch ungeprüft.
- Eigene Clients über JMAP/HTTP sind Netzwerk-Kommunikation. Stalwart-Code im Client einbinden wäre anders und ist nicht geprüft. Quelle: `klaerungen.md` Abschnitt 2.

### B: Postfix / Dovecot / rspamd / Roundcube (klassischer Stack)
- Bleibt tragfähig ohne JMAP. Quelle: `mail-server.md` (Bewertung).
- Dovecot 2.4: OAuth2 per Introspection oder JWT, `oauthbearer` bevorzugt. Quelle: `mail-server.md`.
- Externer IdP nötig. Passkeys und Geräte-Tokens sind Zusatzbausteine. Quelle: `mail-server.md` (Bewertung).
- Roundcube CVE-2025-49113: RCE, CVSS 9,9. Quelle: `bedrohungen.md`.
- Roundcube-Passkey-Plugin entsperrt nur ein gespeichertes IMAP-Passwort. Quelle: `bridges-lizenzen.md`.

### C: Mailcow
- GPL-3.0. Mindestens 6 GiB RAM plus 1 GiB Swap. Kein JMAP belegt. Quelle: `mail-server.md`.
- Bewertung: 6 GiB je Kunde zu schwer für einen Server je Kunde. Quelle: `mail-server.md`.

### D: Mailu, Maddy
- Mailu: MIT. Webmail mit OAuth und Passkey genannt. JMAP ungeprüft, Grund: nicht auf der Seite. Quelle: `mail-server.md`.
- Maddy: GPL-3.0. IMAP-Storage "beta". Kein JMAP genannt. Quelle: `mail-server.md`.

## Empfehlung
- Option A: Stalwart Community, unverändert betrieben.
- Grund: einziger geprüfter Kandidat mit JMAP, OAuth/OIDC, Passkeys, App-Passwörtern und OAUTHBEARER in einer Binary. Quelle: `mail-server.md` (Bewertung).
- Version fest pinnen. Updates erst nach Test. Grund: schnelle Release-Folge mit Breaking Changes.
- Keinen Stalwart-Code ändern oder in eigene Clients einbinden. Grund: AGPL.
- Enterprise nicht nötig. Ableitung: Multi-Tenancy entfällt bei einem Server je Kunde.
- Listener bei Wegen mit Bridge (C, B): nach außen nur SMTP auf Port 25 für eingehende Mail und HTTPS für JMAP, OAuth und Webmail. IMAP, POP3, Submission und ManageSieve löschen oder auf 127.0.0.1. AUTH auf Port 25 aus (P2).
- Listener bei Weg A: IMAPS und Submission bleiben nach außen offen. POP3 zu, wenn kein Kunde es braucht. Ob Kunden POP3 nutzen: ungeprüft, Grund: Nutzung unbekannt.

## Folgen
- Wechsel weg vom klassischen Stack. Migration bestehender Postfächer: ungeprüft, Grund: nicht recherchiert.
- Roundcube entfällt oder läuft über IMAP auf localhost weiter. Webmail-Wahl siehe `docs/entscheidungen.md`.
- Port 8080 im Test und produktiv umlegen.
- Der Test P2 prüft alle Mail-Ports außer 25 von außen und AUTH auf 25.
- Betrieb hängt an einem Hersteller mit schnellem Takt. Version pinnen und Release-Notes lesen.
- Hetzner-DNS-Anbindung von Stalwart: ungeprüft, Grund: Providerliste nicht gelesen (`mail-server.md`).
