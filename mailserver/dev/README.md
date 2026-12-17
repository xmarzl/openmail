# Dev-Instanz für die Android-App

Ein lokaler Stalwart mit Testkonten. Nur Testdaten (`example.test`). Keine echte Mail verlässt den Rechner.

## Starten und stoppen

Im Ordner `mailserver/`:

```
make dev-up       # startet (beim ersten Mal: Einrichtung, rund 15 Sekunden)
make dev-down     # stoppt, Daten bleiben
make dev-reset    # stoppt und löscht alles inklusive Zugangsdaten
make dev-status   # zeigt den Zustand
```

Voraussetzung: Docker läuft.
Die Instanz läuft dauerhaft, bis `make dev-down` kommt (`restart: unless-stopped`).

## Adresse

| Wo | Adresse |
|---|---|
| Rechner (curl, JVM-Tests) | `http://127.0.0.1:18480` |
| Android-Emulator | siehe unten |

Der Server hört nur auf `127.0.0.1`, Port 18480, nur HTTP.
Port 8080 wird nie belegt.

### Emulator: Variante A (empfohlen, `adb reverse`)

```
adb reverse tcp:18480 tcp:18480
```

Danach gilt im Emulator dieselbe Adresse wie auf dem Rechner: `http://127.0.0.1:18480`.
Der Befehl ist nach jedem Neustart des Emulators neu nötig.

### Emulator: Variante B (`10.0.2.2`)

Der Emulator erreicht den Rechner unter `10.0.2.2`.
Der Server schreibt in die JMAP-Session (`apiUrl`, `uploadUrl`, WebSocket) die Adresse aus `DEV_URL`.
Für `10.0.2.2` muss `DEV_URL` darauf zeigen:

```
make dev-reset
DEV_URL=http://10.0.2.2:18480 make dev-up
```

Dann zeigt die Session auf `10.0.2.2`. Auf dem Rechner funktioniert `127.0.0.1` weiter für Anmeldung, aber ein Client, der der Session folgt, landet beim Rechner auf `10.0.2.2` ins Leere.
Deshalb ist Variante A der Standard.

Android blockiert unverschlüsseltes HTTP ab Android 9 standardmäßig.
In der Debug-Variante der App muss Klartext für `127.0.0.1` und `10.0.2.2` erlaubt sein (`network_security_config.xml` mit `cleartextTrafficPermitted="true"` für diese Hosts).

## Konten

Die Zugangsdaten stehen nur in `mailserver/dev/zugang.txt` (nicht im Repo).
Diese Datei entsteht beim ersten `make dev-up` mit zufälligen Passwörtern.

| Konto | Adresse | Passwort in `zugang.txt` unter |
|---|---|---|
| Verwalter | `admin@example.test` | `ADMIN_PASSWORD` |
| Testkonto 1 | `alice@example.test` | `FIRST_USER_PASSWORD` |
| Testkonto 2 | `bob@example.test` | `DEV_KONTEN` (Teil vor dem Leerzeichen, nach `bob:`) |
| Testkonto 3 | `carol@example.test` | `DEV_KONTEN` (Teil nach dem Leerzeichen, nach `carol:`) |

Die Datei lässt sich in der Shell laden: `set -a; . mailserver/dev/zugang.txt; set +a`.

## Anmeldung

- JMAP-Session: `GET http://127.0.0.1:18480/jmap/session`
- JMAP-API: `POST http://127.0.0.1:18480/jmap/`
- OAuth-Metadaten: `http://127.0.0.1:18480/.well-known/oauth-authorization-server`
- Client registrieren: `POST /auth/register`, Device Flow: `POST /auth/device`, Token: `POST /auth/token`, Widerruf: `POST /auth/revoke`
- Für schnelle Tests geht HTTP Basic mit Adresse und Passwort an `/jmap/` (nur in der Dev-Instanz so gedacht; produktiv ist der Weg OAuth).

Ein Beispiel für den Device Flow ohne Browser steht in `mailserver/tests/` (`hilfe.py`, Funktion `geraet_anmelden`).

## Verwaltung

Die Web-Oberfläche von Stalwart ist aus (sie lädt Programmcode von GitHub nach).
Verwaltung geht über die JMAP-Schnittstelle mit dem Verwalter `admin@example.test` und dem Passwort `ADMIN_PASSWORD`:

```
set -a; . mailserver/dev/zugang.txt; set +a
curl -s -u "admin@example.test:$ADMIN_PASSWORD" -H 'Content-Type: application/json' \
  -d '{"using":["urn:ietf:params:jmap:core","urn:stalwart:jmap"],"methodCalls":[["x:Account/get",{"properties":["emailAddress","roles"]},"a"]]}' \
  http://127.0.0.1:18480/jmap/
```

Weitere Testkonten legt man mit `x:Account/set` an (Beispiel in `mailserver/scripts/werkzeug.sh`, Befehl `konto-anlegen`).

## Zurücksetzen

`make dev-reset` löscht Container, Volumes und `zugang.txt`.
Danach legt `make dev-up` alles neu an, mit neuen Passwörtern.
