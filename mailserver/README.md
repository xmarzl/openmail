# OpenMail Mailserver

Ein eigener Mail-Server pro Kunde: Stalwart im Docker-Container, fertig eingerichtet mit einem Befehl.

- Von außen offen sind drei Ports: HTTPS (443) und HTTP (80) am Reverse Proxy sowie SMTP (25) direkt an Stalwart.
- Port 80 nimmt nur die Zertifikatsprüfung für SMTP an und leitet sonst nach HTTPS um.
- IMAP, POP3, ManageSieve und Submission sind abgeschaltet.
- Clients sprechen JMAP über HTTPS und melden sich per OAuth an (jedes Gerät einzeln sperrbar).
- Zertifikate holt der Server selbst (Let's Encrypt).
- HTTP Basic (Anmeldung mit Passwort ohne OAuth) lehnt der Proxy immer ab. Skripte sprechen direkt mit Stalwart in einem internen Werkzeug-Netz.
- Alles ist automatisch getestet (`make test`, 41 Tests, siehe Abschnitt Tests).

Inhalt: [Schnellstart](#schnellstart) · [DNS-Einträge](#dns-einträge) · [Betrieb](#betrieb) · [Backup und Restore](#backup-und-restore) · [Update](#update) · [Sicherheit](#sicherheit) · [TLS-Entscheidung](#tls-entscheidung) · [Tests](#tests) · [Dev-Instanz](#dev-instanz-für-die-android-app) · [Grenzen](#grenzen-und-offenes)

## Schnellstart

Voraussetzungen:

- Ein Linux-Server (zum Beispiel Hetzner Cloud, Debian oder Ubuntu) mit fester IPv4-Adresse.
- Docker mit dem Compose-Plugin (`docker compose version` zeigt eine Version).
- Eine eigene Domain, bei der Sie DNS-Einträge setzen können.
- Der Rechnername des Servers (zum Beispiel `mail.kunde.de`) zeigt per A-Eintrag auf die IP des Servers.
- Port 25, 80 und 443 sind eingehend frei (Firewall des Hosters und `ufw`).

Ablauf auf dem Server:

```
git clone <Repo> openmail && cd openmail/mailserver
cp .env.example .env
nano .env                      # Werte setzen, siehe unten
docker compose up -d
```

Wichtige Werte in `.env`:

| Name | Bedeutung | Beispiel |
|---|---|---|
| `MAIL_DOMAIN` | Domain der Adressen | `kunde.de` |
| `MAIL_HOSTNAME` | Rechnername des Servers | `mail.kunde.de` |
| `ADMIN_PASSWORD` | Passwort des Verwalters `admin@kunde.de` | selbst setzen, kein Standard |
| `FIRST_USER` | Name des ersten Postfachs | `info` (ergibt `info@kunde.de`) |
| `FIRST_USER_PASSWORD` | Passwort des ersten Postfachs | selbst setzen |
| `ACME_EMAIL` | Kontakt für Let's Encrypt | `it@kunde.de` |

Ein Passwort erzeugen:

```
openssl rand -base64 18 | tr '+/' '-.'
```

Passwörter: 12 bis 128 Zeichen aus Buchstaben, Ziffern und `. _ ! # % + = @ : , ~ * ? / -`.
Nicht erlaubt sind Leerzeichen, Anführungszeichen, `$` und `\`. Die Einrichtung lehnt ungültige Werte mit einer klaren Meldung ab.

Was `docker compose up -d` tut:

1. Dienst `einrichten` schreibt die Konfiguration, legt Domain, Verwalter und erstes Postfach an und erzeugt die DKIM-Schlüssel.
2. Dienst `einrichten` schaltet alle Listener außer SMTP 25 und dem internen HTTP 8080 ab.
3. Dienst `stalwart` startet im Normalbetrieb (SMTP 25 nach außen, HTTP 8080 nur im Docker-Netz).
4. Dienst `proxy` (Caddy) startet und holt das HTTPS-Zertifikat für `MAIL_HOSTNAME`.
5. Dienst `zertifikat` richtet das SMTP-Zertifikat von Stalwart ein und prüft danach stündlich.

Nach dem Start:

```
docker compose ps                  # stalwart "healthy", zertifikat "running"
scripts/dns.sh                     # zeigt die DNS-Einträge, die noch fehlen
scripts/zertifikat.sh status       # zeigt, ob das Zertifikat da ist
```

Die erste Ausstellung des Zertifikats dauert ein bis drei Minuten.
Sie klappt erst, wenn der A-Eintrag von `MAIL_HOSTNAME` auf den Server zeigt und Port 80 und 443 von außen erreichbar sind.
Bei Fehlern läuft der Mailserver trotzdem (mit einem selbstsignierten Zertifikat) und versucht es erneut.

### Weitere Postfächer

```
scripts/konto.sh liste
scripts/konto.sh anlegen anna            # Passwort wird erzeugt und einmal angezeigt
scripts/konto.sh passwort anna           # neues Passwort setzen
scripts/konto.sh loeschen anna           # Konto samt Postfach löschen
```

Passwörter in `.env` gelten nur bei der ersten Einrichtung. Später ändert man sie mit `scripts/konto.sh passwort <name>`.
Beim Verwalter zusätzlich den Wert `ADMIN_PASSWORD` in `.env` anpassen, denn die Skripte melden sich damit an:

```
scripts/konto.sh passwort admin          # erzeugt ein Passwort und zeigt es einmal an
nano .env                      # ADMIN_PASSWORD auf den neuen Wert setzen
```

Die Web-Oberfläche von Stalwart ist bewusst aus (siehe Sicherheit). Verwaltung läuft über diese Skripte und die JMAP-Schnittstelle.

## DNS-Einträge

`scripts/dns.sh` gibt alle Einträge fertig zum Eintragen aus (Beispiel mit `kunde.de` und `mail.kunde.de`):

| Typ | Name | Wert | Zweck |
|---|---|---|---|
| A | `mail.kunde.de` | IP des Servers | Rechnername. Vor dem Start setzen |
| MX | `kunde.de` | `10 mail.kunde.de.` | Hier liefern andere Server Mail an |
| TXT | `kunde.de` | `v=spf1 mx -all` | SPF: nur der MX darf für die Domain senden |
| TXT | `mail.kunde.de` | `v=spf1 a -all` | SPF für den Rechnernamen |
| TXT | `v1-ed25519-<datum>._domainkey.kunde.de` | `v=DKIM1; k=ed25519; h=sha256; p=...` | DKIM, Ed25519 |
| TXT | `v1-rsa-<datum>._domainkey.kunde.de` | `v=DKIM1; k=rsa; h=sha256; p=...` | DKIM, RSA (mehrzeilig, beim Anbieter als ein Wert) |
| TXT | `_dmarc.kunde.de` | `v=DMARC1; p=reject; rua=mailto:postmaster@kunde.de` | DMARC |
| SRV | `_jmap._tcp.kunde.de` | `0 1 443 mail.kunde.de.` | optional, hilft Clients beim Finden des Servers |
| PTR | IP des Servers | `mail.kunde.de` | Reverse-DNS, siehe unten |

Die Schlüssel (`p=...`) stehen nur in der Ausgabe von `scripts/dns.sh`. Sie sind je Server verschieden.

Reverse-DNS (PTR):

- Der PTR der Server-IP muss auf `mail.kunde.de` zeigen und `mail.kunde.de` muss wieder auf diese IP zeigen.
- Bei Hetzner Cloud: Konsole, Server, Netzwerk, bei der IP „Reverse DNS“ bearbeiten.
- Ohne passenden PTR lehnen viele Empfänger Mail ab oder sortieren sie als Spam aus.

Weitere Hinweise:

- Keinen AAAA-Eintrag für `mail.kunde.de` setzen. Die Ports sind nur auf IPv4 veröffentlicht.
- Die Adresse `postmaster@kunde.de` gibt es erst, wenn Sie sie anlegen (`scripts/konto.sh anlegen postmaster`). DMARC-Berichte gehen dorthin.
- DMARC steht auf `p=reject`. Wer vorsichtig starten will, setzt den Wert in den ersten Tagen auf `p=none`.
- Die DKIM-Schlüssel rotieren nicht von selbst (bewusst, damit das DNS nie veraltet). Rotation ist Handarbeit und aktuell nicht automatisiert.
- Hetzner sperrt für neue Cloud-Konten ausgehenden Verkehr auf Port 25 zunächst. Die Freischaltung läuft über eine Anfrage an den Hetzner-Support. Dieser Punkt ist hier nicht geprüft.

## Betrieb

| Aufgabe | Befehl |
|---|---|
| Zustand | `docker compose ps` |
| Log ansehen | `docker compose logs --tail 100 stalwart` |
| Neustart | `docker compose restart stalwart` |
| Stoppen | `docker compose down` (Daten bleiben in den Volumes) |
| Zertifikat prüfen | `scripts/zertifikat.sh status` |
| Zertifikat neu anfordern | `scripts/zertifikat.sh neu` |
| DNS-Einträge zeigen | `scripts/dns.sh` |

Daten liegen in zwei Docker-Volumes mit dem Label `projekt=openmail`: `etc` (Konfiguration) und `daten` (Datenbank mit Mails).
`docker compose down -v` löscht die Volumes. Das ist unwiderruflich. Vorher ein Backup machen.

Firewall (Beispiel `ufw`):

```
ufw allow 22/tcp
ufw allow 25/tcp
ufw allow 80/tcp
ufw allow 443/tcp
ufw enable
```

Docker setzt veröffentlichte Ports an `ufw` vorbei. Das ist hier unkritisch, weil das Setup nur 25, 80 und 443 veröffentlicht. Ein Hoster-Firewall-Regelwerk (Hetzner Cloud Firewall: eingehend 22, 25, 80, 443) bleibt trotzdem sinnvoll.

## Backup und Restore

Backup (stoppt den Server für wenige Sekunden):

```
scripts/backup.sh
```

- Die Datei landet in `BACKUP_DIR` (Standard `./backups`) als `openmail-<datum>.tar.gz`.
- Rechte der Datei: 600. Rechte des Ordners: 700.
- Sie enthält Mails, DKIM-Schlüssel und Passwort-Hashes (keine Klartext-Passwörter).
- Läuft der Server nicht, bricht `backup.sh` ab (es sichert keinen halben Zustand).
- Die Datei gehört auf einen anderen Rechner oder in einen anderen Speicher. Ein Backup auf demselben Server schützt nicht vor dem Verlust des Servers.

Regelmäßig per cron (Beispiel täglich 03:00, 14 Tage behalten):

```
0 3 * * * cd /opt/openmail/mailserver && scripts/backup.sh >> /var/log/openmail-backup.log 2>&1 && find backups -name 'openmail-*.tar.gz' -mtime +14 -delete
```

Restore:

```
scripts/restore.sh backups/openmail-20261214-030000.tar.gz
```

- Das Skript prüft die Datei zuerst. Eine defekte Datei ändert nichts, der Server läuft weiter.
- Danach stoppt es den Server und sichert den Ist-Stand als `vor-restore-<datum>.tar.gz` im selben Ordner.
- Dann ersetzt es Konfiguration und Daten komplett und startet wieder.
- Alles, was nach dem Backup eintraf, ist danach weg.

## Update

Die Stalwart-Version steht fest in `docker-compose.yml` (Tag plus Digest). Es gibt kein automatisches Update.

```
git pull                  # holt die neue gepinnte Version
scripts/update.sh         # Backup, Image holen, neu starten, Zustand zeigen
```

Ablauf des Skripts:

1. Backup (wie `scripts/backup.sh`).
2. `docker compose pull stalwart` holt das gepinnte Image.
3. `docker compose up -d --wait` startet neu.
4. Zustand der Dienste wird angezeigt.

Bei Problemen: `scripts/restore.sh <backup>` und die alte `docker-compose.yml` zurückholen (`git checkout <alter-stand> -- docker-compose.yml`).
Die Version erhöht nur, wer sie vorher getestet hat: im Ordner `mailserver/` `make test` laufen lassen.

## Sicherheit

Kurzfassung (Prüfliste mit Beleg je Punkt: [docs/sicherheit.md](docs/sicherheit.md)):

- Nach außen offen: HTTPS 443 und HTTP 80 (Reverse Proxy, Port 80 nur Zertifikatsprüfung und Umleitung) sowie SMTP 25 (Einlieferung, ohne AUTH, kein offenes Relay).
- Zu: IMAP 143 und 993, POP3 110 und 995, ManageSieve 4190, Submission 587 und 465, Verwaltungs-HTTP 8080. Geprüft aus einem zweiten Container.
- Kein Standardpasswort. Ohne `ADMIN_PASSWORD` startet nichts.
- Der Verwalter meldet sich nur aus dem Werkzeug-Netz an: ein internes Docker-Netz mit festem Subnetz `192.0.2.0/28`. Container bekommen dort nur Adressen aus `192.0.2.8/29`. Das Gateway des Hosts (`192.0.2.1`) liegt außerhalb. Von jeder anderen Adresse (Internet, Proxy, Netz `default`, Host-Gateway) bekommt er 403.
- Stalwart übernimmt die Adresse eines Clients nur vom Proxy (PROXY-Protokoll von einer festen Adresse im Weiterleitungs-Netz). `X-Forwarded-For` zählt nie. Wer `stalwart:8080` direkt erreicht, kann die Adresse nicht fälschen.
- Das Gateway des Weiterleitungs-Netzes (die Adresse des Hosts, Standard `192.0.2.129`) ist ausdrücklich gesetzt. Proxy und Stalwart dürfen weder Gateway noch Netz- oder Broadcast-Adresse sein.
- Der Proxy hält Verbindungen zu Stalwart offen, aber getrennt je Client. Die Client-Adresse vermischt sich dabei nicht (gemessen).
- Die Einrichtung prüft die Netzangaben und bricht bei zu großen oder widersprüchlichen Werten ab, bevor sie etwas ändert. `ADMIN_NETZE` und `OPENMAIL_MODUS` lassen sich in `.env` nicht überschreiben.
- Nach 20 falschen Anmeldungen in einer Stunde wird die Absenderadresse gesperrt.
- Netzeinstellungen (`WERKZEUG_*`, `WEITERLEITUNG_*` mit `WEITERLEITUNG_GATEWAY`): nur vor dem ersten `docker compose up -d` ändern (siehe `.env.example`).
- Lokale Zugriffe über die veröffentlichten Ports sieht Stalwart als Gateway-Adresse des Docker-Netzes (eine Adresse für alle lokalen Absender). Siehe docs/sicherheit.md, S25.
- Stalwart schreibt derzeit kein Log (Befund R07 in docs/sicherheit.md, offen).
- Keine Secrets im Repo. `.env` ist ignoriert.
- `stalwart` läuft als Benutzer 2000 ohne Capabilities (außer niedrige Ports) mit schreibgeschütztem Dateisystem.
- `proxy` (Caddy) läuft als Root im Container, aber nur mit der Capability `NET_BIND_SERVICE` und schreibgeschütztem Dateisystem.
- `werkzeug` (nur auf Aufruf, Backup und Restore) läuft als Root mit `CHOWN`, `DAC_OVERRIDE` und `FOWNER`.
- Image mit Tag und Digest gepinnt.
- Web-Oberfläche aus. Sie lädt Programmcode von GitHub nach.
- Anmeldung der Clients: OAuth Device Flow, jedes Gerät einzeln sperrbar.
- HTTP Basic (Anmeldung mit Kontopasswort ohne OAuth) lehnt der Proxy immer mit 403 ab, ohne Ausnahme für Adressen. Bearer-Token und OAuth Device Flow gehen. Siehe docs/sicherheit.md, R01.

## TLS-Entscheidung

Entschieden: Ein Reverse Proxy (Caddy) steht vor Stalwart. Beide holen ihr Zertifikat selbst bei Let's Encrypt.

| Ziel | Wer holt das Zertifikat | Methode | Port |
|---|---|---|---|
| HTTPS (JMAP, OAuth) | Caddy | TLS-ALPN-01 | 443 |
| SMTP (Port 25, STARTTLS) | Stalwart | HTTP-01, der Proxy reicht die Prüfung weiter | 80 |

Gründe:

- HTTP Basic aus dem Internet muss abgelehnt werden. Stalwart kann das nicht (siehe docs/sicherheit.md, R01). Der Proxy kann es.
- Der Proxy ist der einzige Dienst mit veröffentlichtem HTTPS. Stalwart hört für HTTP nur im internen Docker-Netz.
- Stalwart bekommt die echte Adresse des Clients über das PROXY-Protokoll (nur von der festen Proxy-Adresse). Sperre nach Fehlversuchen und Netzbeschränkung des Verwalters wirken weiter.
- SMTP bleibt direkt an Stalwart (Port 25). Das SMTP-Zertifikat holt Stalwart selbst.

Folgen:

- Port 80 ist offen. Er nimmt nur `/.well-known/acme-challenge/` für Stalwart an und leitet alles andere nach HTTPS um.
- Beide Zertifikate enthalten nur `MAIL_HOSTNAME`. Alle Namen im Zertifikat müssen im DNS stehen, sonst scheitert die Ausstellung.
- `TLS_MODE=selbstsigniert` in `.env` schaltet Let's Encrypt ab (Caddy nutzt seine lokale Test-CA, SMTP das selbstsignierte Zertifikat von Stalwart). Nur für Tests und interne Netze.
- Anfragen per IP-Adresse oder mit fremdem Namen beantwortet der Proxy bei `TLS_MODE=acme` nicht.
- Die Zertifikate des Proxys liegen im Volume `proxy_daten` und sind nicht im Backup. Bei Verlust stellt Caddy sie neu aus.

## Tests

```
make test          # im Ordner mailserver/, dauert rund 2 bis 5 Minuten, braucht nur Docker und Python 3
```

`make test` baut mit der echten `docker-compose.yml` einen Wegwerf-Stack (Ports nur auf `127.0.0.1:18443`, `18081` und `18425`), führt 41 Tests aus und räumt immer auf (auch bei Fehler). Reste nach dem Abbau machen den Lauf rot.

Geprüft werden:

- Start, Einrichtung, Neustart mit erhaltenen Daten (`restart` und `down` und `up`).
- JMAP Senden und Lesen, SMTP-Einlieferung auf Port 25, kein offenes Relay.
- OAuth Device Flow, Gerät sperren (Widerruf), zweites Gerät bleibt gültig.
- IMAP, POP3, ManageSieve, Submission und Verwaltungs-HTTP nicht erreichbar (aus einem zweiten Container im Docker-Netz).
- Backup und Restore, defekte Backup-Datei.
- DNS-Ausgabe und DKIM, Konten-Verwaltung.
- Sicherheitsliste (siehe docs/sicherheit.md).
- Dev-Instanz (`dev-up`, `dev-down`, `dev-reset` in einem eigenen Projekt).
- ACME gegen Pebble (Test-Zertifizierungsstelle von Let's Encrypt): echte Ausstellung ohne Internet (HTTPS durch Caddy per TLS-ALPN-01, SMTP durch Stalwart per HTTP-01).
- HTTP Basic am Proxy immer 403 (von außen und lokal), Verwalter nur aus dem Werkzeug-Netz, gefälschte Adress-Kopfzeilen wirkungslos, OAuth Device Flow und Bearer-Token gehen (Gegenstelle mit Internet-Adresse 203.0.113.x).
- Keep-Alive des Proxys: zwei Gegenstellen abwechselnd, die Sperre trifft nur die richtige Adresse.
- Client-Adresse je Herkunft an Port 25 und 443, Zugriffe des Linux-Hosts (Netz der Docker-Desktop-VM) auf die internen Netze.

Aufräumen nach einem abgebrochenen Lauf: `make aufraeumen` (die Dev-Instanz bleibt unberührt).

## Dev-Instanz für die Android-App

```
make dev-up       # startet auf http://127.0.0.1:18480 mit Testkonten
make dev-down     # stoppt, Daten bleiben
make dev-reset    # löscht alles
```

Beschreibung, Konten und Emulator-Zugriff: [dev/README.md](dev/README.md). Zugangsdaten stehen nur in `dev/zugang.txt` (nicht im Repo).

## Dateien

| Datei | Zweck |
|---|---|
| `docker-compose.yml` | Dienste `einrichten`, `stalwart`, `proxy`, `zertifikat` (und `werkzeug` auf Aufruf) |
| `caddy/` | Konfiguration des Proxys (`Caddyfile.acme`, `Caddyfile.selbstsigniert`) |
| `.env.example` | Vorlage der Einstellungen (keine Werte für Passwörter) |
| `scripts/einrichten.sh` | Ersteinrichtung (Konfiguration, Domain, Konten, DKIM, Listener) |
| `scripts/werkzeug.sh` | Befehle im Container (DNS, Zertifikat, Konten, Backup, Restore) |
| `scripts/dns.sh`, `konto.sh`, `zertifikat.sh`, `backup.sh`, `restore.sh`, `update.sh` | Aufruf der Werkzeuge auf dem Server |
| `scripts/dev.sh`, `dev/` | Dev-Instanz |
| `tests/` | Automatische Tests (`lauf.sh`, `test_mailserver.py`, `hilfe.py`, Compose-Dateien für Tests) |
| `docs/sicherheit.md` | Sicherheitsprüfliste mit Belegen |

## Grenzen und Offenes

Nicht geprüft (kein echter Server, keine echte Domain, kein Versand ins Internet):

- Ausstellung eines Zertifikats bei echtem Let's Encrypt (geprüft nur gegen Pebble).
- Signatur ausgehender Mail mit DKIM beim Empfänger.
- Zustellbarkeit (Reverse-DNS, Port-25-Sperre des Hosters, Reputation der IP).
- IPv6.
- Betrieb auf einem echten Linux-Server (getestet auf macOS mit Docker Desktop. Die lokalen Wege eines Linux-Hosts sind im Netz der Linux-VM von Docker Desktop gemessen).
- Echte Absenderadresse bei Zugriffen aus dem Internet (NAT auf dem Server). Prüfen nach dem Start: Mail von außen an Port 25 schicken, Received-Zeile lesen.

Bekannte Einschränkungen:

- Genau eine Domain je Server.
- Kein Passkey-Zwang und keine Zwei-Faktor-Pflicht für alle Konten (Stalwart kennt keine Pflicht-Einstellung dafür). Offene Entscheidung E6 (Recovery bei verlorenem Passkey) steht in `../docs/projektwissen.md`.
- Der Server lädt Spam-Regeln von GitHub nach (Daten, kein Programmcode). Verhalten ohne Internet ist ungeprüft.
- Das Verwalter-Konto `admin` hat volle Rechte. Das Passwort steht nur in `.env` und als Hash in der Datenbank. Verwaltung von außen: per SSH auf den Server, dort die Skripte benutzen.
