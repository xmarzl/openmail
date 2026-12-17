# ADR 0001: Protokoll zwischen Client und Server
- Status: Entschieden am 05.12.2026. Wahl: Option A, JMAP über HTTPS mit Bearer-Token. Entspricht der Empfehlung.
- Stand: 2026-12-05
- Gilt für Weg B (gewählt, E1). Weg A nutzte IMAP und SMTP ohne Bridge und ist nicht gewählt.
- Das eigene Desktop-Mail-Programm spricht JMAP direkt. Die Bridge übersetzt lokal IMAP und SMTP zu JMAP für fremde Mail-Programme.
- Der Text unten ist die Analyse vom 04.12.2026.
- Quellen: `docs/recherche/mail-server.md` (Protokoll Bridge zu Server), `docs/recherche/bridges-lizenzen.md`, `docs/recherche/klaerungen.md` Abschnitte 3 und 4.

## Kontext
- IMAP und POP3 sollen nach außen zu sein. Quelle: `docs/auftrag.md`.
- Clients: Bridge auf dem Desktop, später eventuell Apps und Web. Quelle: `docs/auftrag.md`.
- Die Bridge bietet vorhandenen Mail-Programmen lokal IMAP und SMTP an. Quelle: `docs/auftrag.md` (Zielbild).
- Gesucht ist das Protokoll zwischen Bridge (oder App) und Server.
- Dazu gehört die Absicherung der lokalen Ports der Bridge.

## Optionen
### A: JMAP über HTTPS mit Bearer-Token
- RFC 8620 (Core) und RFC 8621 (Mail, EmailSubmission) sind Standards Track. Quelle: `mail-server.md`.
- Alle Requests laufen über HTTPS und sind authentifiziert (RFC 8620 §1.7). Quelle: `mail-server.md`.
- Push ohne Polling (RFC 8620, RFC 8887). Quelle: `mail-server.md`.
- Token im Header `Authorization: Bearer`. Passt zu OAuth. Quelle: `mail-server.md`.
- Senden über JMAP EmailSubmission. SMTP-Submission nach außen ist dann nicht nötig (Ableitung).
- Ein Protokoll für Bridge, App und Web. Quelle: `mail-server.md` (Bewertung).
- Bibliotheken: Rust `jmap-client` (Apache-2.0 oder MIT), TypeScript `jmap-client-ts` (MIT). Quelle: `bridges-lizenzen.md`.
- Go `go-jmap`: genannt in `mail-server.md`. Lizenz ungeprüft, Grund: nicht in der Recherche.
- Con: Server-Auswahl enger. Dovecot kann kein JMAP. Quelle: `mail-server.md`.
- Con: Die Bridge muss lokal einen IMAP-Server auf JMAP bauen. Ein gepflegter JMAP-zu-IMAP-Proxy fehlt. `imap-to-jmap` ist AGPL-3.0 und seit 2024-10-08 archiviert. Quelle: `klaerungen.md` Abschnitt 4.
- Con: Das OAuth-Profil für Mail-Clients ist ein Draft (draft-ietf-mailmaint-oauth-public-08, 2026-11-18). Quelle: `klaerungen.md` Abschnitt 3.

### B: IMAP und SMTP über Tunnel
- Pro: Jeder IMAP-Server geht, auch der klassische Stack. Quelle: `mail-server.md`.
- Con: Tunnel ist ein zusätzlicher Baustein je Gerät. Geräte-Sperre braucht eine eigene Schicht. Quelle: `mail-server.md` (Bewertung).
- Con: Laien brauchen VPN-Setup je Gerät. Mobile IPs wechseln. Quelle: `bedrohungen.md` (Ableitung).

### C: IMAP-Proxy mit OAUTHBEARER (Muster email-oauth2-proxy)
- Die Bridge nimmt lokal IMAP an und meldet sich am Server per SASL XOAUTH2 an. Vorbild `email-oauth2-proxy`, Apache-2.0. Quelle: `bridges-lizenzen.md`.
- Pro: Kein eigener IMAP-Server auf JMAP nötig (Ableitung).
- Con: Der IMAP-Port des Servers muss für die Bridge erreichbar sein. Das widerspricht "IMAP nach außen zu", außer mit Tunnel (Ableitung).
- Con: Ob Stalwart IMAP auf reinen OAuth-Login beschränken kann: ungeprüft. Grund: Recherche belegt nur, dass mit 2FA App-Passwörter an IMAP weiter gelten (`mail-server.md`).

### D: Eigene HTTPS-API
- Pro: Volle Kontrolle über Login und Gerät. Quelle: `mail-server.md`.
- Con: Eigenbau von Sync, Suche, Anhängen und Push. Hohe Wartungslast für eine Person. Widerspricht "Fertige Bausteine vor Eigenbau". Quelle: `mail-server.md` (Bewertung).

## Lokale Seite der Bridge
- Die Bridge lauscht nur auf 127.0.0.1. Vorbild: email-oauth2-proxy lauscht auf 127.0.0.1 (`bridges-lizenzen.md`).
- Das Mail-Programm meldet sich an der Bridge mit einem Zufalls-Passwort je Installation an.
  - Die Bridge erzeugt es mit dem Zufallsgenerator des Betriebssystems. Keine eigene Krypto.
  - Die Bridge legt es im Schlüsselbund des Betriebssystems ab. Vorbild: Proton Bridge nutzt einen Keychain-Eintrag (`bridges-lizenzen.md`).
  - Wie Proton Bridge das lokale Login genau löst: ungeprüft. Grund: Recherche nennt nur den Keychain-Eintrag.
- Dieses lokale Passwort ist kein Postfach-Passwort. Es gilt nur an der Bridge, nicht am Server (Ableitung).
- Es liegt trotzdem im Mail-Programm. Ein Infostealer oder ein lokaler Angreifer mit diesem Passwort liest über die Bridge mit, solange er auf dem Gerät läuft (Ableitung, A6 und A13 in `docs/bedrohungsmodell.md`).
- Verkehr auf 127.0.0.1 ist beim Vorbild unverschlüsselt (`bridges-lizenzen.md`). TLS auf Loopback: ungeprüft. Grund: nicht recherchiert.
- Ohne lokales Login kann jeder lokale Prozess und jeder andere Nutzer am Rechner das Postfach lesen (Ableitung). Darum ist das lokale Login Pflicht.

## Empfehlung
- Option A: JMAP über HTTPS mit Bearer-Token.
- Lokale Ports der Bridge nur auf 127.0.0.1, mit Zufalls-Passwort je Installation.
- Grund: Standard, ein Protokoll für alle Clients, kein IMAP/POP3 und keine SMTP-Submission nach außen, Token je Gerät statt Postfach-Passwort.
- Größter Preis: lokaler IMAP-Server in der Bridge. Bausteine dafür siehe ADR 0004.

## Folgen
- Der Mail-Server muss JMAP können. Das bindet ADR 0003 an Stalwart, Cyrus oder Apache James. Quelle: `mail-server.md`.
- Die Bridge übersetzt lokal IMAP/SMTP zu JMAP. Das ist der größte Eigenbau und dauerhaft zu pflegen.
- Im Mail-Programm liegt ein lokales Bridge-Passwort, kein Postfach-Passwort.
- Fremde Mail-Programme auf iOS bleiben außen vor. Siehe ADR 0005 und `docs/entscheidungen.md`.
- Login und Gerätesperre hängen am OAuth-Teil. Siehe ADR 0002.
