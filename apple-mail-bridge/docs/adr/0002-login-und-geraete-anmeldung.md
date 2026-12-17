# ADR 0002: Login und Geräte-Anmeldung
- Status: Entschieden am 05.12.2026. Wahl: OAuth über Stalwart. Zusätzlich sollen Authelia und Authentik als externe Login-Dienste anbindbar sein.
- Stand: 2026-12-05
- Der Text unten ist die Analyse vom 04.12.2026. Prüfergebnisse stehen im Abschnitt "Prüfergebnisse M2a".

## Entscheidung und Abweichung von der Empfehlung
- Der Kern entspricht der Empfehlung: OAuth gegen den OAuth-Server von Stalwart.
- Abweichung: Externe Login-Dienste (Authelia, Authentik) sollen anbindbar sein. Die Empfehlung kannte nur Stalwart als OAuth-Server und nannte einen externen IdP als Möglichkeit unter "Folgen".
- Folge: Ob Stalwart Community den Login an einen externen OIDC-Dienst abgeben kann und dabei Geräte-Sperre und JMAP-Tokens behält: ungeprüft. Neuer Prüfpunkt P8 (`docs/entscheidungen.md`).
- Folge: Ein externer Dienst muss das Public-Clients-Profil voll können, sonst fallen Apple Mail u. a. aus (`mail-server.md`).
- Folge: Authentik-Lizenz ungeprüft (siehe "Folgen"). Authelia nicht in der Recherche.
- Vermerkt: Benutzer plus Passwort allein bleibt ein Verstoß gegen den Mindestpunkt "gestohlenes Passwort reicht nicht".
- Passkey-Pflicht und Recovery: P6 teilweise, E6 offen.

## Prüfergebnisse M2a
Messung am 2026-12-04, Stalwart v1.2.3, ein Rechner, JMAP über HTTP statt HTTPS, Test-Domain (`docs/pruefergebnisse.md`).
- P1 Gerätesperre per OAuth: bestanden. Refresh-Token von Gerät 1 nach Widerruf sofort abgelehnt, Access-Token nach 0,2 bis 0,5 s (Grenze 300 s), Gerät 2 unberührt. Zwei Anmeldungen mit derselben Client-ID sind getrennte Grants.
  - Damit sind die Aussagen "ungeprüft (P1)" in der Analyse unten überholt. Die Restlaufzeit-Sorge gilt für v1.2.3 nicht.
  - Nicht gemessen: ob die Access-Token-Laufzeit unter 10 min einstellbar ist.
- P7 App-Passwort über JMAP: bestanden. Lesen und Senden gehen. Gelöschtes App-Passwort nach 0,2 bis 0,4 s abgelehnt. Zweites bleibt gültig.
  - Folge: JMAP nimmt App-Passwörter von außen an. Der Rückfall 2 ist damit möglich, hat aber den genannten Preis.
- P6 Passkey oder TOTP als Pflicht: teilweise bestanden. TOTP aktiv: Kontopasswort allein wird an OAuth-Seite, JMAP und IMAP/SMTP abgelehnt. Abschalten über `x:Account/set` verboten. Andere Wege ungeprüft. Passkey nicht prüfbar ohne Browser.
- P3 Lesen und Senden per JMAP mit Bearer-Token: bestanden.
- Zu den Stufen der Empfehlung: Stufe 1 (OAuth) und Stufe 2 (App-Passwort in der Bridge) sind beide belegt. Stufe 3 (eigener Server-Teil) ist nicht nötig.
- Quellen: `docs/recherche/login-verfahren.md`, `docs/recherche/mail-server.md` (Stalwart), `docs/recherche/klaerungen.md` Abschnitte 1, 3 und 5, `docs/recherche/bedrohungen.md`, `docs/recherche/bridges-lizenzen.md`.
- Prüfpunkte P1 bis P7: `docs/entscheidungen.md` Abschnitt "Prüfpunkte".

## Kontext
Mindestanforderungen aus `docs/auftrag.md`:
- Kein Postfach-Passwort gespeichert im Mail-Programm.
- Ein gestohlenes Passwort allein reicht nicht.
- Jedes Gerät einzeln anmelden und einzeln sperren.
- Höchstens wenige Schritte für Laien.

## Optionen
| Verfahren | Laie-Schritte | Gestohlenes Passwort | Gerät einzeln sperren | Beleg |
|---|---|---|---|---|
| Passkey am Web-Login | Gerät entsperren, 1 Bestätigung | Reicht nicht, phishing-resistent. Passkey-Pflicht ungeprüft (P6) | Nicht zutreffend (Web-Session) | `login-verfahren.md`, `mail-server.md` |
| OAuth Auth Code + PKCE, Loopback-Redirect | Browser öffnet, Login, zurück | Reicht nicht, wenn Passkey oder 2. Faktor Pflicht | ungeprüft (P1) | `login-verfahren.md`, `klaerungen.md` |
| OAuth Device Authorization Grant (RFC 8628) | Code abtippen oder QR scannen | Wie oben. Risiko Code-Phishing (§5.4) | ungeprüft (P1) | `login-verfahren.md` |
| Client-Zertifikat (mTLS) | Profil oder Datei installieren | Reicht nicht, Schlüssel im Gerät | Eigene CA nötig. Sperre per Zertifikatswiderruf ungeprüft, Grund: Ableitung ohne Quelle | `login-verfahren.md` |
| App-Passwort je Gerät im Mail-Programm (Weg A) | Passwort kopieren und einfügen | Kontopasswort reicht nicht mit 2FA. Gestohlenes App-Passwort reicht | Ja, einzeln löschbar | `klaerungen.md` Abschnitt 5 |
| App-Passwort je Gerät in der Bridge (Schlüsselbund) | Einmal anlegen und in die Bridge einfügen | Wie oben. Liegt nicht im Mail-Programm | Ja, einzeln löschbar. JMAP mit App-Passwort ungeprüft (P7) | `klaerungen.md` Abschnitt 5 |

Fakten zu den Optionen:
- Stalwart Community (AGPL) enthält OIDC, Passkeys, App-Passwörter, OAuth 2.0 mit Device Flow und PKCE. Quelle: `klaerungen.md` Abschnitt 1.
- Stalwart kann TOTP. Quelle: `bridges-lizenzen.md`.
- Stalwart: Passwortlos per Passkey nur auf der OAuth-Anmeldeseite und im WebUI. Quelle: `mail-server.md`.
- Stalwart: Passkey ersetzt Passwort und TOTP. Quelle: `mail-server.md`.
- Ob Stalwart Passkey erzwingen oder den Passwort-Login auf der OAuth-Seite abschalten kann: ungeprüft (P6). Grund: nicht in der Recherche.
- Stalwart: Synced Passkeys sind erlaubt. Passkey muss discoverable sein, mit User Verification. Quelle: `mail-server.md`.
- NIST: Synced Passkeys erreichen AAL2. Quelle: `login-verfahren.md` (Sekundärdarstellung).
- RFC 9700: Public Clients MÜSSEN PKCE nutzen. Refresh-Tokens MÜSSEN sender-constrained oder rotiert sein. Quelle: `login-verfahren.md`.
- Draft-Profil für native Mail-Clients: Dynamic Registration, Auth Code mit PKCE S256, Loopback-Redirects, Refresh-Rotation, Discovery. Quelle: `login-verfahren.md`. Aktueller Stand -08. Quelle: `klaerungen.md` Abschnitt 3.
- Stalwart setzt dieses Profil mit Default-Einstellungen um. Quelle: `mail-server.md`.
- Der Draft verlangt mindestens 10 min Access-Token-Laufzeit und empfiehlt 1 h. Quelle: `login-verfahren.md`.
- Sofortsperre je Gerät braucht Introspection oder kurze Laufzeit. Quelle: `login-verfahren.md`.
- Stalwart OAuth-Widerruf löscht den ganzen Grant. Nutzer können unter "Connected Applications" eine App beenden. Quelle: `klaerungen.md` Abschnitt 5.
- Gerätegenauer Token-Widerruf ist nicht ausdrücklich dokumentiert. Quelle: `klaerungen.md` Abschnitt 5.
- Eine Passwortänderung macht alle Tokens ungültig. Löschen eines App-Passworts lässt Tokens gültig. Quelle: `klaerungen.md` Abschnitt 5.
- App-Passwörter: einzeln anlegen und löschen, Widerruf berührt keine anderen Geräte. Quelle: `klaerungen.md` Abschnitt 5.
- App-Passwörter: Label, IP-Beschränkung, Ablaufdatum. Quelle: `klaerungen.md` Abschnitt 1.
- App-Passwörter: Standard-Limit 5 je Konto (`maxAppPasswords`). Quelle: `klaerungen.md` Abschnitt 5.
- App-Passwörter werden ab v1.0.2 am interaktiven Login abgelehnt. Quelle: `mail-server.md`.
- Ob ein App-Passwort an JMAP gilt: ungeprüft (P7). Grund: Recherche belegt App-Passwörter nur für IMAP, POP3 und SMTP (`login-verfahren.md`, `mail-server.md`).
- Ob Stalwart App-Passwörter zufällig erzeugt: ungeprüft. Grund: nicht in der Recherche.
- mTLS geht für eigene App und Bridge, nicht für Apple Mail. Quelle: `login-verfahren.md` (Ableitung).
- Recovery ist eine Schwachstelle. E-Mail ist als Out-of-Band-Kanal verboten (NIST). Quelle: `bedrohungen.md`.

## Empfehlung
Login der Bridge in drei Stufen. Die erste Stufe, die ihre Prüfung besteht, gilt.
1. OAuth Auth Code + PKCE mit Loopback-Redirect gegen den OAuth-Server von Stalwart.
   - Jede Bridge-Installation registriert sich als eigener Client (Dynamic Registration). So wäre jedes Gerät ein eigener Grant.
   - Das ist eine Ableitung und ungeprüft (P1). Grund: Stalwart-Doku nennt kein Gerätekonzept (`klaerungen.md` Abschnitt 5).
   - Device Flow nur für Geräte ohne Browser. Grund: Risiko Code-Phishing (RFC 8628 §5.4).
2. Rückfall: App-Passwort je Gerät, das die Bridge im Schlüsselbund hält.
   - Einzeln sperrbar ist belegt (`klaerungen.md` Abschnitt 5). Es liegt nicht im Mail-Programm.
   - Bedingung: JMAP nimmt App-Passwörter an (P7, ungeprüft).
   - Kein eigener Code am Server nötig. Laie fügt es einmal in die Bridge ein.
   - Preis: JMAP über HTTPS nimmt dann App-Passwörter von außen an. Passwort-Angriffe verlagern sich von IMAP auf JMAP (Ableitung).
   - Ob JMAP bei aktivem 2FA das Kontopasswort ablehnt: ungeprüft (P2). Grund: Recherche belegt die 2FA-Regel nur für IMAP, POP3, SMTP.
3. Letzter Rückfall: eigener Server-Teil mit Geräteliste vor Stalwart. Eigenbau und neue Entscheidung.

Anmeldung am Konto:
- Passkey als Pflicht, wenn Stalwart das kann (P6, ungeprüft).
- Rückfall: 2FA mit TOTP je Konto. Ein gestohlenes Passwort allein reicht dann weiter nicht. Gegen AiTM schützt TOTP nicht (`bedrohungen.md`).
- Ob der Betreiber TOTP je Konto erzwingen kann: ungeprüft (P6). Grund: Recherche belegt nur, dass Stalwart TOTP kann.
- Belegt ist nur: Mit aktivem 2FA scheitert das Kontopasswort an IMAP, POP3 und SMTP (`mail-server.md`).

Weiteres:
- Lokales Login am Mail-Programm: Zufalls-Passwort je Installation, nur auf 127.0.0.1 (ADR 0001).
- Token oder App-Passwort in der Bridge im Schlüsselbund des Betriebssystems ablegen. Vorbild Proton Bridge (`bridges-lizenzen.md`).
- Kein mTLS. Grund: eigene CA ist zusätzlicher Betrieb für eine Person (Ableitung). Sperre per Widerruf ungeprüft.
- Recovery: eigene Entscheidung, siehe `docs/entscheidungen.md` E6.

## Grenzen
- Restlaufzeit: Ein widerrufenes Gerät kann bis zum Ablauf seines Access-Tokens weiter zugreifen, wenn Stalwart Tokens nicht bei jedem Request prüft. Nach Draft sind das mindestens 10 min, empfohlen 1 h (`login-verfahren.md`). Ob Stalwart sofort ablehnt: ungeprüft (P1).
- Ob ein gelöschtes App-Passwort sofort abgelehnt wird: ungeprüft (P7).
- Ein gestohlenes Token oder App-Passwort aus dem Schlüsselbund ist von überall nutzbar bis zum Widerruf (Ableitung). IP-Beschränkung für App-Passwörter ist möglich (`klaerungen.md` Abschnitt 1), passt aber schlecht zu wechselnden IPs (Ableitung).

## Folgen
- Kein Postfach-Passwort im Mail-Programm. Dort liegt nur das lokale Bridge-Passwort.
- Ein gestohlenes Passwort allein reicht nicht, wenn Passkey oder TOTP Pflicht ist. Durchsetzbarkeit beider ungeprüft (P6).
- Gerätesperre je Gerät hängt an P1 oder P7.
- Bindung an Stalwart als OAuth-Server. Externer IdP (Keycloak, Ory Hydra u. a.) bleibt möglich, muss dann das Public-Clients-Profil voll können. Quelle: `mail-server.md`.
- Lizenzen von Keycloak, Zitadel, Authentik, Ory Hydra: ungeprüft. Grund: nur Sekundärquellen (`login-verfahren.md`).
