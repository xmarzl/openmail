# Recherche: Login-Verfahren ohne gespeichertes Postfach-Passwort
- Quelle der Verdichtung: Fach-Recherche vom 2026-12-03. Kein Rechtsrat.
- Alle Quellen: abgerufen 2026-12-03, sofern nicht anders vermerkt.

## Kernaussagen
### Standards
- WebAuthn Level 3 ist seit 2026-08-25 W3C Recommendation. Quelle: https://www.w3.org/TR/2026/REC-webauthn-3-20260825/ (abgerufen 2026-12-03)
- Level 3 kennt die Flags BE (backup eligible) und BS (backup state). Synced Passkeys sind Multi-device Credentials. Quelle: gleiche Seite.
- Ein Passkey ist ein client-side discoverable credential. Quelle: gleiche Seite.
- NIST: Synced Passkeys erreichen AAL2, device-bound AAL3. Quelle: https://fidoalliance.org/nist-cites-phishing-resistance-of-synced-passkeys-in-digital-identity-guidelines-update/ (abgerufen 2026-12-03, Sekundärdarstellung)
- RFC 9700: Public clients MÜSSEN PKCE nutzen (§2.1.1). Refresh tokens bei Public clients MÜSSEN sender-constrained oder rotiert sein (§2.2.2). Quelle: https://www.rfc-editor.org/rfc/rfc9700.html (abgerufen 2026-12-03)
- RFC 9700: Redirect-URI wird als exakter String verglichen. Der Loopback-Port darf variieren. Quelle: gleiche Seite.
- RFC 8628 (Device Authorization Grant) ist für Geräte ohne Browser. Quelle: https://www.rfc-editor.org/rfc/rfc8628.html (abgerufen 2026-12-03)
- RFC 8628 §5.4: Remote Phishing. Der Angreifer startet den Flow, das Opfer gibt den Code ein. Gegenmittel: Gerät anzeigen, Rate-Limit auf den user code (§5.1).
- RFC 7628 (SASL OAUTHBEARER): TLS ist Pflicht. Das Token hat begrenzte Rechte und ist ohne Passwortwechsel widerrufbar. Quelle: https://www.rfc-editor.org/rfc/rfc7628.html (abgerufen 2026-12-03)
- XOAUTH2 ist nicht standardisiert, aber verbreitet. Quelle: https://source-docs.thunderbird.net/en/latest/backend/oauth.html (abgerufen 2026-12-03)
- draft-ietf-mailmaint-oauth-public-06 (Informational, 2026-09-16) beschreibt ein OAuth-Profil für native Mail-Clients. Quelle: https://www.ietf.org/archive/id/draft-ietf-mailmaint-oauth-public-06.html (abgerufen 2026-12-03)
- Das Profil nutzt Dynamic Registration (RFC 7591), Auth Code mit PKCE S256, Loopback-Redirects, Refresh-Rotation und Discovery (RFC 8414/9728).
- Es ist nur ein Draft, kein Standard.

### Mail-Programme gegen einen eigenen Server
- Thunderbird Desktop: Custom OAuth für IMAP/SMTP seit 155, für POP3 seit 156 (2026-09-15). Mozilla nennt es neu. Quelle: https://bugzilla.mozilla.org/show_bug.cgi?id=2053191 und https://linuxiac.com/thunderbird-156-released-with-custom-oauth-for-pop3-imap-improvements/ (abgerufen 2026-12-03)
- Nötig sind Application ID, Token-Endpoint, Authorization-Endpoint und Scopes.
- Apple Mail: OAuth nur für fest hinterlegte Anbieter laut Entwickler-Forum (Okt 2025, Thread ohne Antwort). Quelle: https://developer.apple.com/forums/thread/805692 (abgerufen 2026-12-03)
- Apple Mail-Payload: Das Beispielprofil nutzt EmailAuthPassword. Quelle: https://developer.apple.com/documentation/devicemanagement/mail.md (abgerufen 2026-12-03)
- Outlook: IMAP-XOAUTH2 mit Microsoft Entra ist für Exchange Online dokumentiert. Quelle: https://learn.microsoft.com/en-us/exchange/client-developer/legacy-protocols/how-to-authenticate-an-imap-pop-smtp-application-by-using-oauth (abgerufen 2026-12-03)
- Ableitung: Außer Thunderbird Desktop ist kein gängiges Fremd-Mail-Programm belegt, das OAuth gegen einen eigenen Server kann.

### Server-Bausteine
- Stalwart hat einen eigenen OAuth-Server mit Authorization Code und Device Authorization Grant. Quelle: https://stalw.art/docs/auth/oauth/flows/ und https://stalw.art/docs/auth/oauth/mail-clients (abgerufen 2026-12-03)
- Stalwart akzeptiert OAUTHBEARER und XOAUTH2.
- Stalwart-Lizenz: Community AGPL-3.0, Enterprise proprietär. Quelle: https://stalw.art/docs/server/enterprise/ (abgerufen 2026-12-03)
- Dovecot 2.4: OAuth2-Token-Auth braucht keine passdb mehr. Quelle: https://doc.dovecot.org/main/core/config/auth/databases/oauth2.html (Suchauszug, 2026-12-03)
- Dovecot-Lizenz: src/lib, src/auth, src/lib-sql MIT, Rest LGPLv2.1. Doku CC BY-NC-SA 4.0. Quelle: https://sources.debian.org/src/dovecot/1%3A2.4.1%2Bdfsg1-6/COPYING (abgerufen 2026-12-03)
- Keycloak: Apache-2.0. Zitadel: ab v3 AGPL-3.0. Authentik: Kern MIT. Ory Hydra: Apache-2.0. Quelle: Vergleichsseiten, z. B. https://wz-it.com/en/blog/keycloak-alternatives/ (abgerufen 2026-12-03, Sekundärquelle)

### Geräte-Schlüssel (mTLS) und App-Passwörter
- Dritt-Apps können Zertifikat-Login im Mail-Client, Apple Mail laut Quelle nicht. Quelle: https://help.hcl-software.com/domino-workspace/1.0/traveler-docs/verse_cert_authentication.html (abgerufen 2026-12-03)
- Ableitung: mTLS taugt für eigene App und eigene Bridge, nicht für Apple Mail oder Outlook.
- Stalwart: Ein App-Passwort oder API-Key kann Rechte einengen. Quelle: https://stalw.art/docs/auth/authorization/overview (abgerufen 2026-12-03)
- Stalwart: Clients ohne OAuth nutzen das Passwort, bei 2FA das App-Passwort. Quelle: https://stalw.art/docs/auth/oauth/mail-clients (abgerufen 2026-12-03)
- Ableitung: Ein App-Passwort ist ein statisches Geheimnis im Mail-Programm. Es erfüllt "kein gespeichertes Passwort" nicht.
- Ableitung: Ein App-Passwort erfüllt "je Gerät sperrbar".

### Token-Widerruf
- RFC 7628: Tokens sind unabhängig vom Passwort widerrufbar. Quelle: https://www.rfc-editor.org/rfc/rfc7628.html (abgerufen 2026-12-03)
- Der Draft verlangt mindestens 10 min Access-Token-Lebensdauer und empfiehlt 1 h.
- Sofortsperre je Gerät braucht Introspection oder kurze Laufzeit (Dovecot-Introspection-Modi auth/get/post/local).

## Vergleich je Verfahren
| Verfahren | Laie-Schritte | Schutz bei gestohlenem Passwort | Bausteine (Lizenz) |
|---|---|---|---|
| Passkey (Web-Login) | Gerät entsperren, 1 Bestätigung | Hoch, phishing-resistent (Ableitung). Recovery ist Schwachstelle | Keycloak Apache-2.0, Stalwart AGPL-3.0 |
| OAuth Auth Code + PKCE | Browser öffnet, Login, zurück | Hoch, wenn der IdP einen 2. Faktor erzwingt | Keycloak, Ory Hydra, Zitadel AGPL-3.0, Authentik MIT-Kern |
| Device Authorization Grant | Code abtippen oder QR scannen | Wie oben. Risiko Code-Weitergabe (RFC 8628 §5.4) | Stalwart, Keycloak |
| OAUTHBEARER/XOAUTH2 am Mail-Client | Nur Thunderbird Desktop belegt | Wie oben | Dovecot, Stalwart |
| Client-Zertifikat (mTLS) | Profil oder Datei installieren | Hoch, Schlüssel im Gerät | Eigene CA nötig, nicht Apple Mail |
| App-Passwort je Gerät | Passwort kopieren und einfügen | Mittel, statisches Geheimnis im Client | Stalwart, Dovecot |

## Ungeprüft
- FIDO-Zahl "5 Mrd. Passkeys" und Recovery-Hürde: Zahl nur aus Suchtreffer, PDF nicht gelesen.
- FIDO-Empfehlung mehrere Authenticators: nur Suchauszug gelesen.
- Thunderbird, Mechanismus OAUTHBEARER oder XOAUTH2 für Custom OAuth: Quellen nennen ihn nicht.
- Thunderbird, Mozilla-Seite tb-custom-oauth: per Fetch nicht ladbar, Inhalt aus Suchauszug.
- Thunderbird, Dynamic Client Registration (Bug 1602166): Stand unklar, nur Suchauszug.
- Apple Mail, Unterstützung des Public-Clients-Profils: Herstellerquelle von Apple fehlt.
- Apple-Payload: Werteliste für Zertifikat nicht gelesen.
- iOS Mail und Client-Zertifikat für IMAP: nur alter Forenthread (https://discussions.apple.com/thread/1638917).
- Stalwart-Aussage, Outlook/Thunderbird/Apple Mail unterstützten OAUTHBEARER mit Dritt-Providern überwiegend nicht: Seite leitet weiter, Datum offen, durch Thunderbird 155/156 überholt.
- Outlook mit Custom-IMAP-Server und OAuth: kein Primärbeleg.
- Android (K-9/Thunderbird for Android) mit eigenem OAuth-Server: kein Beleg, Quelle von 2022.
- Dovecot-OAuth2-Seite: nur Suchauszug, Seite nicht geöffnet.
- Stalwart App-Passwörter, Passkeys/2FA: Detailseiten nicht gelesen.
- Stalwart mit externem OIDC (nimmt nur fertige Tokens an): nur Suchauszug.
- Lizenzen von Keycloak, Zitadel, Authentik, Ory Hydra: nur Sekundärquellen, LICENSE-Dateien nicht geprüft.
- Lizenz von go-webauthn und SimpleWebAuthn: kein Treffer.
- Gerätesperre per Zertifikatswiderruf mit eigener CA: Ableitung ohne Quelle.
- RFC 7009 (Token Revocation) und RFC 8705 (mTLS-Bindung): nicht abgerufen.
- Widerspruch zu mail-server.md: Stalwart-Enterprise-Lizenz heißt hier SELv1, dort SELv2. Welche stimmt, ist offen.
- Widerspruch zu mail-server.md: hier Draft-06, dort Draft-08 (2026-11-18). Neuerer Stand gilt, nicht geprüft.
