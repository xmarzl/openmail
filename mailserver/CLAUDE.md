# CLAUDE.md — mailserver

## Zweck
- Stalwart Mail-Server als fertiges Docker-Setup. Priorität 1.
- Ziel: `docker compose up -d` auf dem Server startet den Mail-Server vollständig eingerichtet.
- Einstieg für Menschen: `README.md`. Sicherheitsliste mit Belegen: `docs/sicherheit.md`.
- Grundlage war `../apple-mail-bridge/pruefaufbau/` (Stalwart v1.2.3, Test-Setup). Dort nichts ändern.

## Aufbau
- `docker-compose.yml`: Dienste `einrichten` (einmalig), `stalwart` (SMTP 25 direkt, HTTP 8080 nur intern), `proxy` (Caddy, einziger Dienst mit HTTPS 443 und HTTP 80), `zertifikat` (SMTP-Zertifikat per ACME, Dauerlauf), `werkzeug` (nur auf Aufruf).
- `caddy/`: Caddyfiles je `TLS_MODE` (`acme`, `selbstsigniert`). Der Proxy lehnt HTTP Basic immer ab. Der Verwalter meldet sich nur aus dem Werkzeug-Netz (festes Subnetz, Container-Adressen nur aus `WERKZEUG_BEREICH`, Gateway des Hosts außerhalb) an. Stalwart nimmt die Client-Adresse nur per PROXY-Protokoll vom Proxy (feste Adresse im Netz `proxy_netz`), `X-Forwarded-For` zählt nie. Die Einrichtung prüft alle Netzangaben (auch Gateway, Netz- und Broadcast-Adresse im `proxy_netz`) und bricht vor jeder Änderung ab. `OPENMAIL_MODUS` ist in der Produktions-Compose fest `produktiv`.
- `scripts/einrichten.sh`: Ersteinrichtung per JMAP gegen eine kurz gestartete Stalwart-Instanz. Markierungsdatei `/var/lib/stalwart/.openmail-eingerichtet`.
- `scripts/werkzeug.sh`: Befehle im Container (dns, konto-*, tls-*, backup, pruefen, restore). Aufruf über die Wrapper `dns.sh`, `konto.sh`, `zertifikat.sh`, `backup.sh`, `restore.sh`, `update.sh`.
- `scripts/dev.sh` und `dev/`: Dev-Instanz für die Android-Session (`make dev-up`, Port 18480, HTTP, nur 127.0.0.1).
- `tests/`: `make test` (41 Tests inklusive ACME gegen Pebble). `lauf.sh` baut einen Wegwerf-Stack mit der echten Compose-Datei.

## Regeln
- Image mit festem Tag und Digest.
- Keine Secrets im Repo. Passwörter kommen aus `.env` (nur `.env.example` eingecheckt). `dev/zugang.txt` und `backups/` sind ignoriert.
- Von außen offen nur HTTPS 443 und HTTP 80 (Proxy, Port 80 nur ACME-Prüfung und Umleitung) sowie SMTP 25. IMAP, POP3, ManageSieve, Submission zu. Stalwart-HTTP 8080 nur im Docker-Netz.
- Container, Volumes und Netze mit Label `projekt=openmail`. Tests räumen immer auf (Projekte `openmail-test`, `openmail-test-dev`, `openmail-test-acme`, `openmail-test-env`; eigene Werkzeug-Subnetze in 192.0.2.0/24). Die Dev-Instanz (`openmail-dev`) fassen Tests nie an.
- Port 8080 nie belegen. Test- und Dev-Ports nur auf 127.0.0.1 im Bereich 18000 bis 18999.
- Krypto nie selbst bauen. Login und Tokens macht Stalwart.
- Ein fehlschlagender Test wird gefixt, nie abgeschwächt. Ungeprüftes bleibt als ungeprüft markiert.
- Nach Änderungen an `docker-compose.yml` oder `scripts/`: `make test`. Danach `docs/sicherheit.md` und `README.md` abgleichen.

## Offene Fragen
- Stehen in `../docs/projektwissen.md` (E6 Recovery, E9 Lizenz).
- Zertifikat bei echtem Let's Encrypt, DKIM-Signatur beim Empfänger und Zustellbarkeit sind ungeprüft (kein echter Server).
- R01 (HTTP Basic von außen) ist durch den Proxy behoben (Basic immer 403, Skripte gehen direkt an stalwart:8080 im Werkzeug-Netz). Stalwart selbst kann Basic nicht abschalten (gemessen, siehe docs/sicherheit.md). Gibt eine neuere Stalwart-Version eine Einstellung dafür?
- Update-Test von einer älteren Stalwart-Version fehlt (nur eine Version gepinnt).
- R07: Stalwart schreibt kein Log (Tracer-Ziel `/var/log/stalwart` fehlt im schreibgeschützten Container). Empfehlung: Tracer auf stdout. Entscheidung offen.
- Echter Linux-Server ungeprüft: Absenderadresse aus dem Internet (DNAT) und Host-Zugriffe. Gemessen nur im Netz der Linux-VM von Docker Desktop (S25, R02).
