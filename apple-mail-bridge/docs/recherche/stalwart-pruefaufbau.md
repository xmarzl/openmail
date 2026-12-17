# Stalwart-Prüfaufbau im Container (R7)
- Stand: 2026-12-04
- Versionsbezug: Stalwart v1.2.3 (Release 2026-12-03). Alles aus der Doku unter https://stalw.art/docs/ (ohne Versionspfad = aktuelle v1-Doku). Aussagen aus 0.x wurden nicht übernommen.
- Quellkürzel: D = stalw.art/docs-Seite, G = GitHub-Quelltext v1.2.3. Alle Abrufe 2026-12-04 (abgerufen 2026-12-04).
- Wichtig: Seit v1 liegt fast alle Konfiguration im Datenspeicher, nicht in Dateien. Es gibt keine TOML-Schlüssel mehr. Konfiguration läuft über Objekte (JMAP `x:<Objekt>/set` oder `stalwart-cli`).
- Zielgruppe: Worker, der docker-compose und automatische Tests für M2a schreibt (P1, P2, P3, P6, P7 in `docs/entscheidungen.md`).

## 1 Docker-Image, Tag, Volumes, Ports, erster Start
- Image: `stalwartlabs/stalwart` (Docker Hub). Doku empfiehlt Major-Tag `v1`, nicht `latest` (https://stalw.art/docs/install/platform/docker/, abgerufen 2026-12-04)
- Stabiler Tag am 2026-12-04: `v1.2.3`, Digest `sha256:73444fbe4c57f17dd63eb0b602c3377d46089fc6887730e8eede34d7108d3191` (https://hub.docker.com/v2/repositories/stalwartlabs/stalwart/tags, abgerufen 2026-12-04)
- Release v1.2.3 ist als "Latest" markiert, Datum 2026-12-03 (https://github.com/stalwartlabs/stalwart/releases, abgerufen 2026-12-04)
- Vorgänger `v1.2.2` (2026-11-30), Digest `sha256:7e81ee9912eb3b45eee2e5b75c3c85b316162fdb88257c22a891506d19e4ffa2` (Docker Hub, abgerufen 2026-12-04). Empfehlung: `v1.2.3@sha256:7344...` pinnen (Ableitung: Tag + Digest ist unveränderlich).
- Variante `-alpine` existiert (z. B. `v1.2.3-alpine`) (Docker Hub, abgerufen 2026-12-04)
- Volumes: `/etc/stalwart` (enthält `config.json`) und `/var/lib/stalwart` (Daten). Beide müssen bleiben, sonst startet der Wizard erneut (D docker, abgerufen 2026-12-04)
- Standard-Ports (erst nach Wizard/Plan angelegt): 25 smtp (STARTTLS), 465 submissions, 993 imaps, 995 pop3s, 4190 sieve, 443 https, 8080 http (Klartext), alle auf `[::]` (https://stalw.art/docs/server/listener/, abgerufen 2026-12-04)
- 587, 143, 110 sind nicht im Standard und müssen manuell angelegt werden (gleiche Quelle)
- Beispiel der Doku für `docker run`: `-p 127.0.0.1:8080:8080 -v stalwart-etc:/etc/stalwart -v stalwart-data:/var/lib/stalwart stalwartlabs/stalwart:v1`, mit `--init` (D docker, abgerufen 2026-12-04)
- Erster Start ohne `config.json`: Bootstrap-Modus. Nur Wizard auf Klartext-HTTP Port 8080, keine Mail-Dienste (https://stalw.art/docs/configuration/bootstrap-mode, abgerufen 2026-12-04)
- Temporärer Admin: Benutzer `admin`, zufälliges 16-Zeichen-Passwort, einmalig auf stderr ausgegeben, bei jedem Bootstrap-Start neu (gleiche Quelle)
- Lesen des Passworts (D docker, abgerufen 2026-12-04):

```bash
docker logs stalwart 2>&1 | grep -A8 'bootstrap mode'
```

- Festes Start-Passwort statt Zufall: `STALWART_RECOVERY_ADMIN=admin:<passwort>`. Dann wird keines erzeugt oder gedruckt (D bootstrap-mode, abgerufen 2026-12-04)
- `STALWART_RECOVERY_ADMIN` gilt laut Doku auch im Normalbetrieb für Passwort-Anmeldung, solange die Variable gesetzt ist; hat alle Rechte (https://stalw.art/docs/configuration/recovery-mode/, abgerufen 2026-12-04)
- Bootstrap/Recovery-Listener: `STALWART_RECOVERY_MODE_PORT` (Standard 8080), `STALWART_RECOVERY_MODE_BIND` (Standard alle Schnittstellen) (https://stalw.art/docs/configuration/environment-variables, abgerufen 2026-12-04)
- Healthcheck des Images: `STALWART_HEALTHCHECK_URL`, Standard `https://127.0.0.1:443/healthz/live`, Rückfall `http://127.0.0.1:8080/healthz/live`. Bei Wegfall von 8080 anpassen (D docker, abgerufen 2026-12-04)
- Umgebungsvariablen gelten nur bei Container-Erstellung (neu erzeugen mit `docker compose up -d`) (D docker, abgerufen 2026-12-04)
- Sonstige Variablen: `CONFIG_PATH`, `STALWART_PUBLIC_URL`, `STALWART_HOSTNAME` (D environment-variables, abgerufen 2026-12-04)
- Der Server lädt beim ersten Start WebUI und Spam-Regeln von GitHub herunter, braucht also ausgehendes HTTPS (D docker, abgerufen 2026-12-04)
- Offene Frage: Läuft der Container ohne Internet für den Test? Nicht belegt (ungeprüft: Doku nennt Offline-Betrieb nicht)

## 2 Konfiguration ohne Klicken
- Es gibt keine Datei-Schlüssel für Listener. `config.json` enthält nur das `DataStore`-Objekt, Beispiel `{"@type":"RocksDb","path":"/var/lib/stalwart/"}` (D bootstrap-mode, abgerufen 2026-12-04)
- Dokumentierter Weg für Automatisierung (https://stalw.art/docs/configuration/declarative-deployments/, abgerufen 2026-12-04):
  - 1. `config.json` mit nur dem DataStore schreiben.
  - 2. Server mit `STALWART_RECOVERY_MODE=1` und `STALWART_RECOVERY_ADMIN=admin:<pw>` starten (nur Management-HTTP auf 8080, keine Mail-Dienste).
  - 3. Plan per `stalwart-cli --url http://127.0.0.1:8080 --user admin --password <pw> apply --file plan.ndjson` anwenden.
  - 4. Ohne Recovery-Variablen neu starten. Sind im Plan keine Listener definiert, entstehen die Standard-Listener.
- Alternative: In Bootstrap-Modus nimmt die Konfig-API nur das Objekt `Bootstrap` an (Felder wie Wizard). Ein Werkzeug darf es statt des Wizards senden (D bootstrap-mode, abgerufen 2026-12-04)
- Felder `Bootstrap`: `defaultHostname` (Pflicht), `defaultDomain` (Pflicht), `requestTlsCertificate` (Standard true, im Test false setzen, sonst ACME), `generateDkimKeys` (true), `dataStore`, `blobStore`, `searchStore`, `inMemoryStore`, `directory` (Standard Internal), `tracer` (Standard Log nach /var/log/stalwart/, im Container `Console` wählen), `dnsServer` (Manual), `publishMx` (false) (https://stalw.art/docs/ref/object/bootstrap, abgerufen 2026-12-04)
- Ob `Bootstrap` per `x:Bootstrap/set` `update` auf `singleton` gesendet wird: Doku-Beispiel zeigt nur das für den Normalbetrieb (ungeprüft für Bootstrap-Modus: kein Beispiel dort). Sicherer Weg ist der Recovery-Plan oben.
- Listener-Objekt `NetworkListener`, Felder `name` (schreibgeschützt), `bind` (Menge, min. 1), `protocol` (`smtp`, `lmtp`, `http`, `imap`, `pop3`, `manageSieve`), `useTls`, `implicitTls` (https://stalw.art/docs/ref/object/network-listener, abgerufen 2026-12-04)
- `bind` als Map Adresse auf true: `{"127.0.0.1:8080": true}` (https://stalw.art/docs/server/listener/, abgerufen 2026-12-04)
- Standard-Listener werden nur angelegt, wenn gar keiner existiert. Alle zu löschen bringt sie beim Start zurück (D listener, abgerufen 2026-12-04). Folge: Listener ändern (bind), nicht löschen; oder eigene Listener im Plan anlegen.
- Listener-Änderungen wirken erst nach Neustart des Servers (D listener, abgerufen 2026-12-04)
- Listener-ID finden und ändern (JMAP, Muster aus der Referenz):

```bash
curl -s -X POST "$URL/jmap/" -u "admin:$PW" -H 'Content-Type: application/json' -d '{
  "using":["urn:ietf:params:jmap:core","urn:stalwart:jmap"],
  "methodCalls":[
    ["x:NetworkListener/query",{"filter":{"name":"imaps"}},"q"],
    ["x:NetworkListener/set",{"update":{"<id>":{"bind":{"127.0.0.1:993":true}}}},"u"]
  ]}'
```

- CLI-Entsprechung: `stalwart-cli query NetworkListener --where name=imaps`, `stalwart-cli update NetworkListener <id> --field 'bind={"127.0.0.1:993":true}'` (D network-listener, abgerufen 2026-12-04; bind-Wert in `--field` als JSON: ungeprüft)
- Der Request `x:NetworkListener/query` mit Bind-Wert ist aus der Referenz abgeleitet. Das Beispiel oben ist nicht 1:1 in der Doku (ungeprüft: Backreference `<id>` müsste vorher abgefragt werden)
- Ein Plan-Beispiel für NetworkListener gibt die Doku nicht (https://stalw.art/docs/management/cli/plan-format/, abgerufen 2026-12-04). Für Listener fehlt ein dokumentierter Natural Key für `upsert` (Referenzseite). Nutzung: `create` (nicht wiederholbar) oder `update` per ID.
- Zielzustand für P2 (Vorschlag, Ableitung): `imaps` 993, `pop3s` 995, `submissions` 465, `sieve` 4190 auf `127.0.0.1` binden oder im Compose nicht veröffentlichen; `http` auf anderen Port als 8080; `smtp` 25 offen lassen.
- Falle im Container: Bindet man `http` im Container auf `127.0.0.1`, erreicht ein Host-Port-Mapping ihn nicht (Ableitung aus Docker-Verhalten, nicht aus Stalwart-Doku). Besser im Container `0.0.0.0:<port>` und im Compose `127.0.0.1:<hostport>:<port>` veröffentlichen.
- Wizard-Listener-Doku: Offener Port wird nicht automatisch in SRV/Autoconfig beworben, dafür `SystemSettings.services` `cleartext` (D listener, abgerufen 2026-12-04). Für den Test irrelevant.
- Domain-Endung: Interne Testdomain muss auf öffentlichem Suffix oder `test`, `local`, `lan` enden, sonst `Invalid domain name` (https://stalw.art/docs/email/domains/, abgerufen 2026-12-04). Vorschlag: `example.test`.

## 3 Domain und Konten automatisch anlegen
- Management-Endpunkt: `POST /jmap/` mit `using: ["urn:ietf:params:jmap:core","urn:stalwart:jmap"]`; Methoden heißen `x:<Objekt>/set|get|query` (https://stalw.art/docs/management/ , abgerufen 2026-12-04)
- Auth am Management-Endpunkt: `Authorization: Bearer <token>` laut Doku-Beispielen (https://stalw.art/docs/auth/accounts/manage/, abgerufen 2026-12-04). Basic mit Recovery-Admin ist laut Recovery-Seite erlaubt (Passwort-Authentifizierung)
- CLI: Domain

```bash
stalwart-cli create domain --field name=example.test --field enable=true
```

(https://stalw.art/docs/management/cli/create/, abgerufen 2026-12-04)
- CLI: Konto. `domainId` ist die echte ID der Domain. Passwort mindestens 8 Zeichen in der Standard-Richtlinie

```bash
stalwart-cli create Account/User --field name=alice --field domainId=<id> \
  --field 'credentials={"0":{"@type":"Password","secret":"Test-Passwort-1"}}'
```

(D cli/create, abgerufen 2026-12-04; Passwortlänge aus D docker)
- JMAP: Konto

```json
["x:Account/set", {"create": {"u1": {"@type":"User","name":"alice","domainId":"<id>",
  "credentials":{"0":{"@type":"Password","secret":"Test-Passwort-1"}}}}}, "0"]
```

(gekürzt aus https://stalw.art/docs/auth/accounts/manage/, abgerufen 2026-12-04). Listen und Mengen sind JSON-Objekte, keine Arrays (gleiche Quelle).
- Domain-IDs: Doku sagt nicht, woher. Weg: `x:Domain/query` bzw. `stalwart-cli query domain` (ungeprüft: Beispiel fehlt). Alternativ Plan mit Referenz `#dom-a`:

```
{"@type":"upsert","object":"Domain","matchOn":["name"],"value":{"dom-a":{"name":"example.test"}}}
{"@type":"upsert","object":"Account","matchOn":["name"],"value":{"u-a":{"@type":"User","name":"alice","domainId":"#dom-a","credentials":{"0":{"@type":"Password","secret":"Test-Passwort-1"}}}}}
{"@type":"update","object":"SystemSettings","value":{"defaultDomainId":"#dom-a"}}
```

(Struktur aus https://stalw.art/docs/management/cli/plan-format/, abgerufen 2026-12-04; Account-Zeile mit `@type:"User"` und Credentials im Plan ungeprüft, die Doku-Zeile zeigt eine Group)
- Plan-Regeln: NDJSON, Eltern zuerst, `upsert` wiederholbar, `create` nicht, Singletons (`SystemSettings`) nur per `update` ans Ende (D plan-format und cli/apply, abgerufen 2026-12-04). `--dry-run` prüft offline.
- CLI-Image: `ghcr.io/stalwartlabs/cli` (auch Docker Hub `stalwartlabs/cli`), Tag `2.0.1` (2026-11-29, Digest `sha256:4380a49b2bcd46094b8e2aa022d9ed94dc36b9dee004d74e9fb94d0668d7360b`) (D cli und Docker Hub, abgerufen 2026-12-04). Zugangsdaten per `STALWART_URL`, `STALWART_USER`/`STALWART_PASSWORD` oder `STALWART_TOKEN`.
- Zulassen von Basic-Login durch CLI: `--user/--password` ist dokumentiert (D cli, abgerufen 2026-12-04)

## 4 OAuth
- Endpunkte (https://stalw.art/docs/auth/oauth/endpoints/, abgerufen 2026-12-04):
  - Gerätecode anfordern: `POST /auth/device` (Form: `client_id`, `scope`)
  - Token: `POST /auth/token` (Grants `authorization_code`, `refresh_token`, `urn:ietf:params:oauth:grant-type:device_code`)
  - Widerruf: `POST /auth/revoke` (RFC 7009)
  - Introspektion: `POST /auth/introspect` (Auth nötig)
  - Registrierung: `POST /auth/register` (RFC 7591)
  - Discovery: `/.well-known/oauth-authorization-server`, `/.well-known/openid-configuration`
- Client-Registrierung ist nötig. Unbekannte Client-IDs werden mit `invalid_client` abgelehnt. Arten: dynamisch (`swc1.`-ID, ohne Zugangsdaten, nichts gespeichert), `OAuthClient`-Objekt, installierte Web-App, Metadaten-Dokument (https://stalw.art/docs/auth/oauth/ , abgerufen 2026-12-04)
- Device-Flow braucht Grant `urn:ietf:params:oauth:grant-type:device_code` in der Registrierung. `grant_types` muss dabei `authorization_code` und `refresh_token` enthalten (https://stalw.art/docs/auth/oauth/register-client/, abgerufen 2026-12-04)
- Registrierungsbeispiel (aus register-client, Redirect-URI mit Pfad nötig):

```bash
curl -X POST "$URL/auth/register" -H 'Content-Type: application/json' -d '{
  "client_name":"pruef-geraet-1",
  "redirect_uris":["http://127.0.0.1/callback"],
  "token_endpoint_auth_method":"none",
  "grant_types":["authorization_code","refresh_token","urn:ietf:params:oauth:grant-type:device_code"],
  "response_types":["code"],
  "scope":"urn:ietf:params:oauth:scope:mail"}'
```

- Antwort `201` mit `client_id` `swc1....` (D register-client, abgerufen 2026-12-04)
- Geräteanforderung und Abfrage (Parameter aus https://stalw.art/docs/auth/oauth/authorization/, abgerufen 2026-12-04; Doku nennt das Polling-Beispiel selbst als Ableitung):

```bash
curl -X POST "$URL/auth/device" -d client_id=$CID -d scope=urn:ietf:params:oauth:scope:mail
curl -X POST "$URL/auth/token" -d grant_type=urn:ietf:params:oauth:grant-type:device_code -d device_code=$DC -d client_id=$CID
```

- Antwort Gerät: `device_code`, `user_code`, `verification_uri`, `verification_uri_complete`, `expires_in`, `interval` = 5 (G `crates/http/src/auth/oauth/auth.rs`, abgerufen 2026-12-04)
- Fehler beim Polling: `authorization_pending`, `access_denied`, `expired_token`; `slow_down` nicht erwähnt (D authorization, abgerufen 2026-12-04)
- Token-Antwort: `access_token`, `token_type`, `expires_in`, `scope`, `username`, `refresh_token` (D authorization, abgerufen 2026-12-04)
- Browserloser Test des Device-Flows: Die Freigabe der Seite `/device` ruft intern `POST /api/auth` mit JSON auf. Dokumentiert ist das nicht als Schnittstelle, die Doku sagt nur "used only by the sign-in and device pages" (D endpoints, abgerufen 2026-12-04). Im Quelltext (G auth.rs, abgerufen 2026-12-04) gilt:
  - Request-Typ `LoginRequest`, `#[serde(tag="type")]`, Varianten camelCase, darunter `authDevice` mit `account_name`, `account_secret`, optional `mfa_token`, `code` (User-Code, Format mit `-` in der Mitte), optional `consent`.
  - Bei `consent: true` und gültigen Zugangsdaten antwortet der Server `{"type":"verified"}`. Bei `consent: false` `{"type":"denied"}`.
  - Weitere Antworten: `mfaRequired`, `failure`, `expired`, `invalid`.
  - Feldnamen innerhalb der Varianten sind im Quelltext snake_case (z. B. `account_name`); ob `rename_all` auch Felder umbenennt: ungeprüft (nur Zusammenfassung des Quelltexts gelesen)
  - App-Passwörter und API-Keys werden an dieser Anmeldung mit `failure` abgelehnt.
  - Hinweis: Das ist eine interne Schnittstelle. Sie kann sich ohne Ankündigung ändern. Im Test fest an v1.2.3 binden.
- Beispiel (aus dem Quelltext abgeleitet, ungeprüft gegen laufenden Server):

```bash
curl -X POST "$URL/api/auth" -H 'Content-Type: application/json' \
  -d '{"type":"authDevice","account_name":"alice@example.test","account_secret":"Test-Passwort-1","code":"<USER-CODE>","consent":true}'
```

- Access-Token Laufzeit: `OidcProvider.accessTokenExpiry`, Standard 1 Stunde, Minimum 10 Minuten, in Millisekunden (https://stalw.auth/... siehe nächste Zeile)
- Quelle der Laufzeiten: https://stalw.art/docs/auth/oauth/tokens/ (abgerufen 2026-12-04). Alle Werte auf dem Singleton `OidcProvider`:
  - `accessTokenExpiry` 1 h (Minimum 10 min)
  - `refreshTokenExpiry` 30 Tage (Minimum 1 Tag, ab letzter Erneuerung)
  - `userCodeExpiry` 30 min, `authCodeExpiry` 10 min (Minimum 10 min), `idTokenExpiry` 15 min
- Änderung: `{"accessTokenExpiry": 600000}` per `x:OidcProvider/set` `update` `singleton`, danach Aktion ReloadSettings (D tokens, abgerufen 2026-12-04). Aufruf `stalwart-cli update OidcProvider --field accessTokenExpiry=600000` (Muster, ungeprüft)
- Folge für P1: Die in `docs/entscheidungen.md` genannte Grenze 5 min Access-Token ist mit Laufzeit-Minimum 10 min nicht über die Laufzeit erreichbar. Entscheidend ist, ob Widerruf sofort wirkt (nächster Punkt). Ob das Minimum hart geprüft wird oder nur Empfehlung ist: ungeprüft (Tabellenspalte "Minimum", keine Fehlermeldung genannt)
- Widerruf: `POST /auth/revoke` mit `token` und `client_id` (öffentliche Clients). Löscht den ganzen Grant. Access- und Refresh-Token des Grants stoppen. Antwort 200 leer (D tokens, abgerufen 2026-12-04)

```bash
curl -X POST "$URL/auth/revoke" -d token=$REFRESH -d client_id=$CID
```

- Wirkung auf Access-Token: Doku sagt "all of its access and refresh tokens stop working" (D tokens). Release v1.2.3 nennt: "open sessions end when OAuth grants are revoked or credentials expire" (https://github.com/stalwartlabs/stalwart/releases/tag/v1.2.3, abgerufen 2026-12-04). Sofortigkeit am JMAP-Endpunkt: ungeprüft, Test nötig (P1)
- Refresh: Rotation. Altes Refresh-Token wird ersetzt. Wiederverwendung eines ersetzten Tokens löscht den ganzen Grant (`invalid_grant`). Nochmaliges Senden desselben Tokens liefert dasselbe neue Token (D tokens, abgerufen 2026-12-04)
- Weitere Widerrufsgründe: Passwortänderung, Löschen der App unter Connected Applications, Konto löschen. Änderung von 2FA, App-Passwörtern, API-Keys lässt Tokens gültig (D tokens)
- Gerätegenauer Widerruf (P1): Ein Grant je Anmeldung. Zwei Anmeldungen mit je eigener dynamischer Client-ID sind zwei Grants. Ob zwei Anmeldungen mit derselben Client-ID getrennte Grants ergeben: ungeprüft
- Mail-Protokolle verlangen Scope `urn:ietf:params:oauth:scope:mail`. Für JMAP/HTTP: Scope-Prüfung nicht beschrieben (ungeprüft)

## 5 App-Passwörter
- Format `app_<zufall>`. Secret nur einmal in der Antwort sichtbar (https://stalw.art/docs/auth/authentication/app-password/, abgerufen 2026-12-04)
- Limit `maxAppPasswords`, ohne Angabe 5 (gleiche Quelle)
- Anlegen für anderes Konto (Admin): `x:AppPassword/set` mit `accountId`, braucht `impersonate` und `sysAppPasswordCreate` (gleiche Quelle):

```bash
curl -X POST "$URL/jmap/" -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{
  "using":["urn:ietf:params:jmap:core","urn:stalwart:jmap"],
  "methodCalls":[["x:AppPassword/set",{"accountId":"<kontoId>",
    "create":{"p1":{"description":"Test-Geraet","permissions":{"@type":"Inherit"},"allowedIps":{}}}},"0"]]}'
```

(https://stalw.art/docs/auth/accounts/manage/, abgerufen 2026-12-04)
- Antwort: Secret steht im `created`-Eintrag (gleiche Quelle)
- Löschen: `x:AppPassword/query` und `x:AppPassword/set` mit `accountId` (D app-password, abgerufen 2026-12-04). Beispiel-Request für `destroy` zeigt die Doku nicht. Nach JMAP-Standard: `{"accountId":"<id>","destroy":["<appPasswordId>"]}` (ungeprüft: Stalwart-Beispiel fehlt)
- CLI für das eigene Konto: `stalwart-cli create AppPassword --field description=... --field expiresAt=2027-12-31T23:59:59Z` (D app-password, abgerufen 2026-12-04)
- Nimmt JMAP ein App-Passwort über HTTP Basic an? Ja laut Doku: "HTTP Basic authentication for JMAP, CalDAV, CardDAV, WebDAV, and the Exchange protocols" (D app-password, abgerufen 2026-12-04). Benutzername ist der Kontoname, Passwort das App-Passwort (gleiche Quelle). Praxis-Test steht aus (P7).
- Basic mit App-Passwort wirkt auch bei aktivem 2FA. Das Kontopasswort allein scheitert dann an HTTP Basic (https://stalw.art/docs/auth/authentication/, abgerufen 2026-12-04)
- App-Passwörter können eingeschränkt werden (`Inherit`, `Disable`, `Replace`), nie erweitert. Jede Berechtigung braucht `authenticate`, Submission `emailSend` (D app-password)
- Sperrung wirkt nicht auf OAuth-Tokens (D tokens)
- Release v1.2.3 enthält Fix zur Durchsetzung von App-Passwort-Berechtigungen im Exchange-Bereich (Release-Seite, abgerufen 2026-12-04; nicht JMAP)

## 6 2FA, TOTP und Passkey
- TOTP per API für Testkonto: Admin setzt `otpUrl` am Passwort-Credential: Patch `{"credentials/0/otpUrl":"otpauth://totp/Example:<konto>?secret=<base32>&issuer=Example"}` über `x:Account/set` `update` (https://stalw.art/docs/auth/authentication/2fa/, abgerufen 2026-12-04). Die Doku zeigt nur den Patch, keinen kompletten Request (ungeprüft: Request-Hülle aus Account-update-Muster)
- Regeln der URL: `otpauth://totp/`, `secret` Base32 mindestens 26 Zeichen, `algorithm` SHA1/256/512, `digits` 6 bis 8, `period` Sekunden; Label `<issuer>:<Kontoname>`; Codes der vorigen, aktuellen und nächsten Periode gelten (D 2fa, abgerufen 2026-12-04)
- Abschalten: `credentials/0/otpUrl` auf `null` (D 2fa)
- Mit aktivem 2FA scheitert das Kontopasswort an IMAP, POP3, SMTP, ManageSieve und HTTP Basic. Nur das OAuth-Anmeldeformular hat ein Codefeld (https://stalw.art/docs/auth/authentication/, abgerufen 2026-12-04)
- OAuth-Anmeldung per API mit 2FA: Antwort `mfaRequired`, Feld `mfa_token` nimmt den Code (G auth.rs, abgerufen 2026-12-04). Genaues Format von `mfa_token` (nur 6-stelliger Code?): ungeprüft
- 2FA gilt nur für Konten im internen Verzeichnis (D 2fa)
- Erzwingen durch Betreiber: Doku nennt keine Einstellung. 2FA wird "account by account" gesetzt, keine Pflicht für Server, Domain oder Mandant (D 2fa, abgerufen 2026-12-04). P6-Kriterium "TOTP-Pflicht" ist damit per Einstellung nicht erfüllbar. Der Admin kann `otpUrl` je Konto setzen, ob der Kunde es selbst entfernen kann: Doku sagt, Ändern/Entfernen braucht einen aktuellen Code (D 2fa, Abschnitt "Users enabling it themselves"). Das gilt für den Nutzer. Ob der Nutzer ohne Code ausschalten kann: ungeprüft
- Passkey: Nur der Kontoinhaber registriert (Fehler "Passkeys can only be registered by the account owner."). Admin kann nicht. API: `x:Passkey/registrationOptions` und `x:Passkey/set`, Payloads nicht dokumentiert (https://stalw.art/docs/auth/authentication/passkeys/, abgerufen 2026-12-04)
- Passkey braucht WebAuthn im Browser (discoverable credential, ES256/Ed25519/RS256) und die Public URL als Origin (`Origin not allowed` sonst). Im Recovery-Modus ohne nutzbare Public URL nicht verfügbar (D passkeys, abgerufen 2026-12-04). Folge: im automatischen Test nur mit virtuellem Authenticator im Browser denkbar (ungeprüft)
- Passkey erzwingen: Doku nennt keine Einstellung. Passkeys sind ein zusätzlicher Weg für WebUI und OAuth, gelten nicht für IMAP/POP3/SMTP/Basic (D passkeys, abgerufen 2026-12-04)
- Ob ein Konto nur mit Passkey (ohne 2FA) das Kontopasswort an IMAP/SMTP sperrt: Doku verlangt für Passkey ein Passwort am Konto und sagt nichts zur Sperre. Nur `otpUrl` löst die Sperre aus (ungeprüft für Passkey-only)
- Admin kann Passkeys auflisten und löschen (`x:Passkey/query`, `x:Passkey/set`, braucht `impersonate`), sieht Namen und Datum (D passkeys)
- Passwort-Login an der OAuth-Seite abschalten: keine Einstellung dokumentiert (D 2fa und passkeys, abgerufen 2026-12-04)

## 7 JMAP
- Session: `/.well-known/jmap` leitet auf `/jmap/session` (https://stalw.art/docs/email/jmap/, abgerufen 2026-12-04)
- Weitere Pfade: `/jmap/` (API), `/jmap/upload/<accountId>/`, `/jmap/download/<accountId>/<blobId>/<name>`, `/jmap/eventsource`, `/jmap/ws` (gleiche Quelle)
- JMAP läuft auf jedem HTTP-Listener, "no setting enables it" (gleiche Quelle)
- Session-URLs entstehen aus der Public URL (gleiche Quelle). Im Test `STALWART_PUBLIC_URL` auf die erreichbare Adresse setzen (D environment-variables), sonst zeigen die URLs auf Container-Namen (Ableitung)
- Bearer für JMAP: Header `Authorization: Bearer <Token>` (https://stalw.art/docs/auth/oauth/mail-clients/, abgerufen 2026-12-04). Ein JMAP-Codebeispiel führt die Doku nicht.
- Mail-Methoden (Doku in Prosa, https://stalw.art/docs/email/jmap/mail/, abgerufen 2026-12-04):
  - `EmailSubmission/set` nennt einen vorhandenen Entwurf und eine Identität; Absender muss zur Identität passen, sonst `forbiddenFrom`.
  - Fehlt der Umschlag, kommen Empfänger aus To, Cc, Bcc, sonst `noRecipients`.
  - Je Kontoadresse gibt es automatisch eine Identität.
  - `Email/set` `destroy` löscht endgültig, kein Papierkorb.
  - Ein Import ohne Mailbox scheitert mit `invalidProperties`.
- Die Requests unten sind JMAP-Standard (RFC 8621), nicht aus der Stalwart-Doku. Stalwart-spezifische Abweichungen: ungeprüft

```bash
# Session
curl -s -H "Authorization: Bearer $AT" "$URL/jmap/session"
# Postfach-IDs und Identität
curl -s -X POST "$URL/jmap/" -H "Authorization: Bearer $AT" -H 'Content-Type: application/json' -d '{
 "using":["urn:ietf:params:jmap:core","urn:ietf:params:jmap:mail","urn:ietf:params:jmap:submission"],
 "methodCalls":[["Mailbox/get",{"accountId":"<id>"},"m"],["Identity/get",{"accountId":"<id>"},"i"]]}'
# Senden: Entwurf anlegen und einreichen
curl -s -X POST "$URL/jmap/" -H "Authorization: Bearer $AT" -H 'Content-Type: application/json' -d '{
 "using":["urn:ietf:params:jmap:core","urn:ietf:params:jmap:mail","urn:ietf:params:jmap:submission"],
 "methodCalls":[
  ["Email/set",{"accountId":"<id>","create":{"d1":{"mailboxIds":{"<draftsId>":true},"keywords":{"$draft":true},
     "from":[{"email":"alice@example.test"}],"to":[{"email":"bob@example.test"}],"subject":"Pruefung P3",
     "textBody":[{"partId":"p","type":"text/plain"}],"bodyValues":{"p":{"value":"Hallo Bob"}}}}},"e"],
  ["EmailSubmission/set",{"accountId":"<id>","create":{"s1":{"emailId":"#d1","identityId":"<identId>"}}},"s"]]}'
# Lesen (Konto bob)
curl -s -X POST "$URL/jmap/" -H "Authorization: Bearer $BT" -H 'Content-Type: application/json' -d '{
 "using":["urn:ietf:params:jmap:core","urn:ietf:params:jmap:mail"],
 "methodCalls":[
  ["Email/query",{"accountId":"<idBob>","filter":{"inMailbox":"<inboxId>"},"sort":[{"property":"receivedAt","isAscending":false}],"limit":5},"q"],
  ["Email/get",{"accountId":"<idBob>","#ids":{"resultOf":"q","name":"Email/query","path":"/ids"},
     "properties":["subject","from","receivedAt","bodyValues","textBody"],"fetchTextBodyValues":true},"g"]]}'
```

- Lokale Zustellung zwischen zwei Testkonten ohne DNS: Die Doku sagt, ein neues System hat eine lokale Route `local` und die Standard-Routenwahl nimmt sie für auf dem Server gehostete Domains (https://stalw.art/docs/mta/outbound/routing/, abgerufen 2026-12-04). MX-Abfragen nennt die Doku nur für die Route `Mx`. Ausdrücklich "ohne DNS" steht dort nicht (Ableitung). Test nötig (ungeprüft)
- Test-Domain mit Endung `.test` ist zulässig (siehe Abschnitt 2). Bootstrap-Wizard in v1.2.3 hat eine Option, Mail ohne MX/SPF/DMARC/MTA-STS-Veröffentlichung zu empfangen (Release v1.2.3, abgerufen 2026-12-04). Das Bootstrap-Feld `publishMx` ist standardmäßig false.
- `Bootstrap.generateDkimKeys` auf false stellen spart Aufwand im Test (Ableitung); `requestTlsCertificate` false vermeidet ACME (D bootstrap-Referenz, abgerufen 2026-12-04)

## 8 SMTP AUTH auf Port 25
- Standard: AUTH wird nur auf TLS-Verbindungen und nicht auf Port 25 angeboten ("no authentication otherwise"). Port 25 bietet also von Haus aus kein AUTH (https://stalw.art/docs/auth/authentication/, abgerufen 2026-12-04)
- Objekt `MtaStageAuth` (Singleton), Feld `saslMechanisms`, Standard: `[plain, login, oauthbearer, xoauth2]` nur bei TLS und lokalem Port ungleich 25. Leere Liste schaltet AUTH aus. Feld `require`, Standard `{"else":"local_port != 25"}` (https://stalw.art/docs/ref/object/mta-stage-auth, abgerufen 2026-12-04)
- Auslesen: `stalwart-cli get MtaStageAuth` oder `x:MtaStageAuth/get` mit `ids:["singleton"]` (gleiche Quelle). Setzen: `x:MtaStageAuth/set` `update` `singleton`, Recht `sysMtaStageAuthUpdate`
- Exakte JSON-Form der Ausdrücke mit `match`-Regeln ist in der Doku nicht ausgeschrieben. Nur das `else`-Muster ist belegt: `{"else":"3"}`. Eine Regel zum Abschalten für Port 25 selbst formulieren: ungeprüft. Der Standard genügt für P2. Test: `AUTH`-Zeile in der EHLO-Antwort von Port 25 prüfen.
- Hinweis: OAUTHBEARER und XOAUTH2 werden ohne TLS nie angeboten, unabhängig vom Ausdruck (gleiche Quelle). Bootstrap/Recovery-Modus überspringt die TLS-Prüfung (D authentication)

## Weitere Fakten für das Compose
- Ports im Compose: nur das Nötige veröffentlichen und auf `127.0.0.1` binden. Veröffentlichte Ports sind getrennt von Stalwart-Listenern (Ableitung)
- P2-Test "von außen nicht erreichbar" braucht eine Gegenstelle außerhalb von Loopback: zweiter Container im selben Docker-Netz oder Host-LAN-IP (Ableitung)
- Container nach dem Test stoppen: `docker compose down -v` löscht Volumes (Ableitung aus Docker, Vorgabe in `docs/entscheidungen.md`)
- Lizenz: Community unter AGPL, Funktionen für P1 bis P7 in Community laut `klaerungen.md` Abschnitt 1

## Offen
- [ ] Sofortigkeit des Access-Token-Widerrufs am JMAP-Endpunkt (P1): Test
- [ ] Ob `accessTokenExpiry` unter 10 min abgelehnt wird (P1-Grenze 5 min)
- [ ] Exakte Form von `x:Bootstrap/set` im Bootstrap-Modus. Sonst Recovery-Plan
- [ ] Listener per Plan anlegen: kein dokumentiertes Beispiel
- [ ] Lokale Zustellung ohne DNS: Test
- [ ] JMAP-Bearer-Scope-Prüfung: Test
- [ ] Passkey-Only-Konto und Sperre des Kontopassworts an IMAP/SMTP: nicht dokumentiert
- [ ] `mfa_token`-Format an `/api/auth`

## Quellen (alle abgerufen 2026-12-04)
- https://stalw.art/docs/install/platform/docker/, https://stalw.art/docs/configuration/bootstrap-mode, https://stalw.art/docs/configuration/recovery-mode/, https://stalw.art/docs/configuration/environment-variables, https://stalw.art/docs/configuration/declarative-deployments/
- https://stalw.art/docs/server/listener/, https://stalw.art/docs/ref/object/network-listener, https://stalw.art/docs/ref/object/bootstrap, https://stalw.art/docs/ref/object/mta-stage-auth
- https://stalw.art/docs/management/, https://stalw.art/docs/management/cli/, https://stalw.art/docs/management/cli/create/, https://stalw.art/docs/management/cli/apply/, https://stalw.art/docs/management/cli/plan-format/
- https://stalw.art/docs/auth/accounts/manage/, https://stalw.art/docs/auth/accounts/user/, https://stalw.art/docs/email/domains/
- https://stalw.art/docs/auth/authentication/, https://stalw.art/docs/auth/authentication/app-password/, https://stalw.art/docs/auth/authentication/2fa/, https://stalw.art/docs/auth/authentication/passkeys/
- https://stalw.art/docs/auth/oauth/, .../oauth/endpoints/, .../oauth/tokens/, .../oauth/register-client/, .../oauth/authorization/, .../oauth/mail-clients/
- https://stalw.art/docs/email/jmap/, https://stalw.art/docs/email/jmap/mail/, https://stalw.art/docs/mta/outbound/routing/
- https://raw.githubusercontent.com/stalwartlabs/stalwart/v1.2.3/crates/http/src/auth/oauth/auth.rs
- https://github.com/stalwartlabs/stalwart/releases, https://github.com/stalwartlabs/stalwart/releases/tag/v1.2.3
- https://hub.docker.com/v2/repositories/stalwartlabs/stalwart/tags, https://hub.docker.com/v2/repositories/stalwartlabs/cli/tags
- Hinweis: Abrufwerkzeug lieferte Zusammenfassungen, keine Rohtexte. Wörtliche Zitate sind daher kurz und aus den Zusammenfassungen übernommen.
