# Recherche: Bridges, Proxies, Bibliotheken und Lizenzen
- Rahmen: lokale Mail-Bridge (IMAP/SMTP auf localhost), privat, später evtl. kommerzielles Closed-Source-Produkt.
- Keine Rechtsberatung. Lizenzfolgen sind technische Einordnung. Vor Vertrieb juristisch prüfen.
- Alle Quellen: GitHub-Repo-Seiten, abgerufen 2026-12-03, sofern nicht anders vermerkt. Release-Daten waren auf den Seiten nicht sichtbar.

## Kernaussagen
### Lizenz-Faustregel für Closed Source
- MIT, Apache-2.0, MIT/Apache-2.0 dual: als Bibliothek nutzbar, Lizenztext und Copyright-Hinweis beilegen.
- GPL-2/3 (Proton Bridge, DavMail, Tuta-Clients): nicht in ein verteiltes Closed-Source-Produkt einbaubar. Nur als Vorbild.
- AGPL-3 (Stalwart, Bulwark, SnappyMail): Copyleft greift auch bei Netzbetrieb. Als eigener Server beim Kunden nutzbar. Änderungen müssten offengelegt werden.
- Eine Bridge als eigener Prozess, der nur über IMAP/SMTP/JMAP spricht, ist technisch von GPL-Servern getrennt. Juristische Einordnung offen.

### Proton Bridge (Vorbild)
- Lizenz GPL-3.0. Quelle: https://github.com/ProtonMail/proton-bridge und https://github.com/ProtonMail/proton-bridge/blob/master/LICENSE (abgerufen 2026-12-03)
- Startet lokale IMAP- und SMTP-Server und rendert eine GUI. Braucht einen Keychain-Eintrag des Betriebssystems.
- Launcher-Binary mit Signaturprüfung. GUI über gRPC getrennt vom Dienst.
- Übernehmbar ist das Architekturmuster. Nicht übernehmbar sind Bridge-Code (GPL-3) und Proton-API-Anbindung.
- Gluon: MIT, Go, IMAP4rev1-Bibliothek. Als IMAP-Server-Baustein in Closed Source nutzbar. Quelle: https://github.com/ProtonMail/gluon (abgerufen 2026-12-03)

### Weitere Bridges und Proxies
- hydroxide: MIT, Go, Proton-API. Archiviert am 2026-08-02, nach Codeberg migriert. IMAP laut README unfertig. Quelle: https://github.com/emersion/hydroxide (abgerufen 2026-12-03)
- email-oauth2-proxy: Apache-2.0, Python. Lokaler Proxy, ersetzt IMAP/POP/SMTP-Login durch SASL XOAUTH2. Einmalige Browser-Autorisierung. Client zu Proxy unverschlüsselt auf 127.0.0.1. Quelle: https://github.com/simonrob/email-oauth2-proxy (abgerufen 2026-12-03)
- email-oauth2-proxy ist das nächstliegende Vorbild für "lokale Bridge, Browser-Login, Client unverändert".
- DavMail: GPL-2.0, Java, Gateway Exchange/O365. Nur Vorbild. Quelle: https://github.com/mguessan/davmail (abgerufen 2026-12-03)
- Tuta: kein IMAP, keine Bridge. Begründung laut Tuta: IMAP würde E2E brechen. Client-Code GPLv3. Quelle: https://tuta.com/open-source (Suchtreffer, abgerufen 2026-12-03)

### Bibliotheken Go
- emersion/go-imap: MIT. v2 hat imapserver-Paket, README: "still in development". Quelle: https://github.com/emersion/go-imap (abgerufen 2026-12-03)
- emersion/go-smtp: MIT, ESMTP Client und Server (RFC 5321). Quelle: https://github.com/emersion/go-smtp (abgerufen 2026-12-03)

### Bibliotheken Rust
- imap-codec: Apache-2.0 oder MIT. Parser/Serializer IMAP4rev1, fuzz-getestet, NLnet-gefördert. Quelle: https://github.com/duesee/imap-codec (abgerufen 2026-12-03)
- imap-next: Apache-2.0 oder MIT, sans-I/O-Schicht über imap-codec. Quelle: https://github.com/duesee/imap-next (abgerufen 2026-12-03)
- Keine fertige Rust-IMAP-Server-Bibliothek mit Storage gefunden. Stalwart-IMAP ist AGPL.

### Stalwart (Server, JMAP)
- Lizenz AGPL-3.0 plus Enterprise License v2. Etwa 85 % der Features AGPL. Quelle: https://github.com/stalwartlabs/stalwart (abgerufen 2026-12-03)
- Rust. Protokolle: JMAP, IMAP4rev1/rev2, POP3, SMTP, ManageSieve, CalDAV/CardDAV/WebDAV. Unterstützt OIDC, OAuth 2.0, Passkeys, TOTP.
- Folge: Als separat betriebener Server einsetzbar. Eigenes Closed-Source-Produkt darf den Code nicht einbinden. Eigene Änderungen wären AGPL-pflichtig.

### JMAP-Bibliotheken und -Clients
- stalwartlabs/jmap-client (Rust): Apache-2.0 oder MIT, RFC 8620/8621/8887. Quelle: https://github.com/stalwartlabs/jmap-client (abgerufen 2026-12-03)
- linagora/jmap-client-ts (TypeScript): MIT, JMAP 1.0. Quelle: https://github.com/linagora/jmap-client-ts (abgerufen 2026-12-03)
- Ltt.rs (Android, JMAP): Apache-2.0, Proof-of-Concept. Quelle: https://codeberg.org/inputmice/lttrs-android (Suchtreffer, abgerufen 2026-12-03)
- Bulwark Webmail: AGPL-3.0 only plus vorläufige Erlaubnis für App-Store-Vertrieb. JMAP zu Stalwart, OAuth2/OIDC dokumentiert. Eine Drittseite nennt MIT, das widerspricht dem Repo. Die Repo-LICENSE gilt. Quelle: https://github.com/bulwarkmail/webmail (abgerufen 2026-12-03)

### Webmailer und Passkey-Login
- Roundcube: GPL-3.0 mit Ausnahme für Skins und Plugins. Teil des klassischen Stacks. Quelle: https://github.com/roundcube/roundcubemail (abgerufen 2026-12-03)
- Roundcube-Plugin mkerstner/passkeys: Passkey entsperrt ein im Browser gespeichertes IMAP-Passwort. Das Passwort bleibt vorhanden. Quelle: https://packagist.org/packages/mkerstner/passkeys (Suchtreffer, abgerufen 2026-12-03)
- Roundcube-Plugin cherubimro/roundcube-fido2: WebAuthn als zweiter Faktor, Stand Mai 2026. Quelle: Packagist (Suchtreffer).
- SnappyMail: AGPL-3.0, PHP 8.2+. Quelle: https://github.com/the-djmaze/snappymail (abgerufen 2026-12-03)

## Ungeprüft
- Wartungsstand und Release-Daten der Repos: Seiten zeigen keine Releases.
- Juristische Einordnung der Protokoll-Grenze (Bridge als eigener Prozess).
- Proton Bridge: Sprache Go aus go.mod geschlossen, Qt-GUI nicht bestätigt. Nutzungsbedingungen für Forks nicht gelesen.
- Gluon: enge Kopplung an Proton-Bedürfnisse nicht geprüft.
- go-imap v1 Reife: nicht geprüft.
- imap-next: höhere Bibliotheken imap-proxy und imap-client nicht geprüft.
- Stalwart Enterprise License v2: Bedingungen im Wortlaut nicht gelesen. Einordnung "Dienstleistung statt Vertrieb" ungeprüft.
- JMAP-zu-IMAP-Proxy: kein ausgereiftes Projekt gefunden, nicht systematisch gesucht, jmap.io/software nicht lesbar. Widerspruch zu mail-server.md, das dort einen MIT-Proxy nennt.
- linagora/jmap-client-ts: Aktivität nicht geprüft. Ltt.rs-Bibliothek (inputmice/jmap): Lizenz nicht geprüft.
- Native JMAP-Apps, Thunderbird/Fastmail-Apps: nicht geprüft.
- Roundcube-Plugins: Reife und Lizenz nicht geprüft. Sicherheitsfolge des Passkey-Plugins nicht geprüft.
- SnappyMail: Passkeys/2FA/OIDC nicht auf der Repo-Seite genannt, Vorhandensein offen.
- Nextcloud Mail: nicht geprüft.
- Passkey-Login über Stalwart für Webmail via OIDC/JMAP: Detail offen.
