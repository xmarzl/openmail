# Recherche: Mail-Server-Wahl und Protokoll Client-Server
- Rahmen: 1 Server je Kunde, wenige Postfächer, 1 Betreiber, EU-VPS.
- Alle Quellen: abgerufen 2026-12-03, sofern nicht anders vermerkt.

## Kernaussagen
### Bewertung (keine Quelle, Ableitung)
- Stalwart ist der einzige geprüfte Kandidat mit JMAP, OAuth/OIDC-Server, Passkeys, App-Passwörtern und OAUTHBEARER in einem Binary.
- Postfix/Dovecot/rspamd/Roundcube bleibt tragfähig ohne JMAP. Passkey-Login und Geräte-Tokens wären dann Eigenbau oder Zusatzbausteine.
- Mailcow und Mailu sind Container-Pakete für klassische IMAP-Clients ohne JMAP.
- Stalwart-Risiko: schnelle Release-Folge mit Breaking Changes. Version pinnen.

### Stalwart
- Lizenz: AGPL-3.0 plus proprietäre Stalwart Enterprise License v2. Quelle: https://github.com/stalwartlabs/stalwart (abgerufen 2026-12-03)
- Etwa 85 % der Funktionen sind AGPL. Multi-Tenancy, SCIM, Masked Emails, shardbarer Speicher sind Enterprise. Quelle: gleiche Seite und https://stalw.art/blog/stalwart-0-16 (abgerufen 2026-12-03)
- Pflege: Vollzeitteam, 1.863 Commits, 16,7k Stars, NGI-Zero-Förderung. Quelle: Repo-Seite.
- Releases: v1.0.0 am 2026-10-26, v1.2.3 am 2026-12-03, etwa wöchentlich. Quelle: https://github.com/stalwartlabs/stalwart/releases (abgerufen 2026-12-03)
- v1.0.0: Upgrade von v0.16.x nur per Migrationswerkzeug stalwart-migrate. Quelle: Releases-Seite.
- v0.16 (2026-04-20): REST-API entfernt, Verwaltung per JMAP-Objekte. Quelle: https://stalw.art/blog/stalwart-0-16
- JMAP: RFC 8621, 9661, 8887, 9404, 9425, 9610, 9670. Calendars und File Storage als Draft. Quelle: Repo-Seite.
- OAuth 2.0 mit Authorization Code und Device Flow (RFC 8628), eingebauter OIDC-Provider. Quelle: https://stalw.art/docs/auth/oauth/mail-clients (abgerufen 2026-12-03)
- Stalwart setzt das "OAuth Profile for Open Public Clients" mit Default-Einstellungen um. Quelle: gleiche Seite.
- OAUTHBEARER für IMAP, POP3, SMTP, ManageSieve. XOAUTH2 wird akzeptiert. Nur über TLS. Quelle: gleiche Seite.
- JMAP, CalDAV, CardDAV nutzen das Token im Header `Authorization: Bearer`.
- Passkeys seit v1.1.0 (2026-11-09). Passwortlos nur auf der OAuth-Anmeldeseite und im WebUI. Quelle: https://stalw.art/docs/auth/authentication/passkeys und https://github.com/stalwartlabs/stalwart/releases/tag/v1.1.0 (abgerufen 2026-12-03)
- Passkey ersetzt Passwort und TOTP. Er muss discoverable sein, mit User Verification. Synced Passkeys sind erlaubt.
- Passkeys gehen nur für Konten im internen Verzeichnis, nur unter der öffentlichen URL.
- IMAP/POP3/SMTP/ManageSieve können keine Passkeys. Dort gilt Passwort oder App-Passwort.
- Mit aktiviertem 2FA scheitert das Passwort auf IMAP/POP3/SMTP. Dort ist ein App-Passwort Pflicht. Quelle: https://stalw.art/docs/auth/oauth/mail-clients
- App-Passwörter und API-Keys: Scopes, Label, Ablaufdatum, IP-Beschränkung (seit v0.16). Ab v1.0.2 am interaktiven Login abgelehnt. Quelle: https://stalw.art/blog/stalwart-0-16 und newreleases.io (v1.0.2)
- Externe OIDC-Provider müssen das Public-Clients-Profil voll können, sonst fallen Apple Mail u. a. aus. Quelle: Releases v1.0.0 und mail-clients-Seite.
- Listener: Objekttyp NetworkListener, Protokolle smtp, lmtp, http, imap, pop3, manageSieve, Feld `bind`. Quelle: https://stalw.art/docs/server/listener (abgerufen 2026-12-03)
- IMAP/POP3 abschalten: Listener löschen oder `bind` auf 127.0.0.1. Wirkt nach Neustart. Sind alle Listener gelöscht, legt der Server den Standardsatz neu an.
- Standardsatz: IMAPS 993 und POP3S 995. Klartext 143 und 110 fehlen im Standard.
- Docker: Image `stalwartlabs/stalwart:v1`, `latest` meiden. Volumes `/etc/stalwart` und `/var/lib/stalwart`. Quelle: https://stalw.art/docs/install/platform/docker (abgerufen 2026-12-03)
- Der Docker-Setup-Assistent liegt auf 127.0.0.1:8080. Projektregel: 8080 nie belegen. Im Test anderen Host-Port mappen.
- RAM: Default-Limits summieren sich auf etwa 2,4 GiB. Anpassbar. Kein Mindestwert genannt. Quelle: https://stalw.art/docs/install/requirements (abgerufen 2026-12-03)
- CPU: 26 bis 34 ms je Passwort-Login auf 16 vCPU. Disk: RocksDB etwa 0,95 GB je GB Mail. Quelle: gleiche Seite.
- Betrieb: eine Binary, DNS-Verwaltung (MX, TXT, SRV, TLSA), DKIM automatisch, Spamfilter eingebaut. Quelle: https://stalw.art/blog/stalwart-0-16

### Mailcow
- Lizenz GPL-3.0. Monatliche Releases, zuletzt 2026-11b (2026-11-19). Quelle: https://github.com/mailcow/mailcow-dockerized und https://github.com/mailcow/mailcow-dockerized/releases (abgerufen 2026-12-03)
- Mindestens 6 GiB RAM plus 1 GiB Swap. Bei 5 bis 10 Nutzern 8 GiB empfohlen. 20 GiB Disk ohne Mail. Quelle: https://docs.mailcow.email/getstarted/prerequisite-system/ (abgerufen 2026-12-03)
- ClamAV und FTS abschaltbar (`SKIP_CLAMD=y`, `SKIP_FTS=y`). Kein LXC/OpenVZ, KVM ok.
- IMAP/POP3 an localhost per `IMAP_PORT=127.0.0.1:143`, `POP_PORT=127.0.0.1:110`. Quelle: https://docs.mailcow.email/post_installation/firststeps-ip_bindings (abgerufen 2026-12-03)
- Generic-OIDC als Identity Provider möglich. Quelle: https://docs.mailcow.email/manual-guides/mailcow-UI/u_e-mailcow_ui-generic-oidc (Suchtreffer 2026-12-03)
- Bewertung: 6 GiB RAM je Kunde sind für 1 Person bei 1 Server je Kunde zu schwer.

### Mailu
- Lizenz MIT für eigene Konfiguration und Code. Releases 2024.06.67 bis .76 (Okt bis Nov 2026), vor allem Security-Fixes. Quelle: https://github.com/Mailu/Mailu und https://github.com/Mailu/Mailu/releases (abgerufen 2026-12-03)
- Webmail Roundcube oder SnappyMail. OAuth 2.0 und Passkey-Login für Webmail/Admin genannt.

### Maddy
- Lizenz GPL-3.0. SMTP und IMAP, IMAP-Storage "beta". Kein JMAP genannt. Quelle: https://github.com/foxcpp/maddy (abgerufen 2026-12-03)

### Postfix / Dovecot / rspamd / Roundcube
- Dovecot 2.4 ist in Distributionen angekommen (2.4.2 bis 2.4.4 in 2026). Quelle: Gentoo-News 2026-01-08, dovecot.org Mailingliste.
- Dovecot oauth2: `oauthbearer` bevorzugt, `xoauth2` möglich. Token-Prüfung per Introspection oder lokal per JWT. Quelle: https://doc.dovecot.org/main/core/config/auth/databases/oauth2.html (abgerufen 2026-12-03)
- Dovecot-JWT: HS, RS, PS, ES. Kein EdDSA. Seit 2.4.0 kein passdb für OAuth-Token-Auth nötig.
- Bewertung: Mit Dovecot ist ein externer IdP nötig. Passkeys und Geräte-Tokens sind Zusatzbausteine.

### Protokoll Bridge zu Server
JMAP über HTTPS
- RFC 8620 (Core) und RFC 8621 (Mail, EmailSubmission) sind Standards Track (2019). Quelle: https://www.rfc-editor.org/rfc/rfc8620.html und https://www.rfc-editor.org/rfc/rfc8621.html (abgerufen 2026-12-03)
- Alle Requests müssen HTTPS und authentifiziert sein (RFC 8620 §1.7). Push ohne Polling (RFC 8620, RFC 8887).
- Pro (Bewertung): Bearer-Token passt zu OAuth/Device Flow. Jedes Gerät hat ein eigenes, einzeln widerrufbares Token.
- Pro: Ein Protokoll für Bridge, mobile App und Web. Libraries: Rust `jmap-client`, Go `go-jmap`, TypeScript `jmap-lib`/`jmap-kit`. Quelle: https://jmap.io/software/index.html (abgerufen 2026-12-03)
- Pro: Kein IMAP/POP3 offen. Die Bridge übersetzt lokal IMAP/SMTP für Altprogramme.
- Con: Server-Auswahl enger (Stalwart, Cyrus, Apache James u. a.), Dovecot nicht. Quelle: jmap.io/software
- Con: Kleine Client-Landschaft, etwa 27 Clients. Thunderbird, Evolution, K-9 Mail, Geary nur "requested".
- Con: Thunderbird iOS: JMAP in Exploration, Priorität IMAP. Quelle: https://roadmaps.thunderbird.net/ios (Stand 2026-07-23, Suchtreffer 2026-12-03) und https://bugzilla.mozilla.org/show_bug.cgi?id=1322991
- Con: Lizenzfalle bei AGPL/GPL-Clients. Lizenz je Client prüfen.
- Con: Das OAuth-Profil für JMAP ist noch Draft (draft-ietf-mailmaint-oauth-public-08, 2026-11-18). Quelle: https://datatracker.ietf.org/doc/html/draft-ietf-mailmaint-oauth-public (abgerufen 2026-12-03)
- Draft-Inhalt: Discovery, Dynamic Client Registration, Auth Code mit PKCE nur über Loopback oder Private-URI, Refresh-Rotation, optional DPoP. Web-Clients ausgeschlossen.

IMAP über Tunnel
- Pro: Jeder Server mit IMAP geht, auch der klassische Stack. Dovecot und Stalwart akzeptieren OAUTHBEARER.
- Con (Bewertung): Tunnel ist ein zusätzlicher Baustein je Gerät. Geräte-Sperre braucht eine eigene Schicht vor dem Tunnel.

Eigene HTTPS-API
- Pro: Volle Kontrolle über Login und Gerät.
- Con (Bewertung): Eigenbau von Sync, Suche, Anhängen und Push für 5 Clients. Hohe Wartungslast für 1 Person. Widerspricht "Fertige Bausteine vor Eigenbau" (docs/auftrag.md).

## Ungeprüft
- AGPL-Pflichten bei Betrieb unveränderter Binaries: keine Lizenzprüfung durch Juristen.
- Stalwart API-Keys gelten nicht für IMAP/POP3/JMAP/SMTP: nur Sekundärzusammenfassung, Primärseite nicht gelesen.
- Reale RAM-Nutzung auf 2-GB-VPS mit wenigen Postfächern: keine Messung.
- Hetzner-DNS-Anbindung von Stalwart: Providerliste nicht gelesen.
- Mailcow, WebAuthn/2FA: keine Primärseite gelesen. JMAP: keine Negativaussage der Doku.
- Mailu: JMAP, IMAP-Abschaltung per Konfiguration, RAM nicht auf der Seite genannt.
- Maddy: Jahr der Releases nicht auf der Seite, aus Kontext angenommen. OIDC, OAUTHBEARER, Passkeys nicht belegt.
- Dovecot ohne JMAP: nur Foren und Mailingliste. Bind auf localhost: Standardwissen, keine Quelle abgerufen.
- Apple Mail und Outlook sprechen kein JMAP: keine Primärquelle abgerufen.
- IMAP-IDLE über Tunnel fehleranfällig: Bewertung ohne Quelle.
- Thunderbird-iOS-Roadmap und Bug 1322991: nur Suchtreffer, nicht direkt gelesen.
- Widerspruch zu bridges-lizenzen.md: dort wurde kein JMAP-zu-IMAP-Proxy gefunden, hier nennt jmap.io/software einen (MIT). Offen.
