#!/bin/sh
# Testlauf: Aufbau, Tests, Abbau. Der Abbau läuft immer (auch bei Fehler oder Abbruch).
# Ablauf: Wegwerf-Stack mit der echten docker-compose.yml (nur Ports auf 127.0.0.1:18xxx) starten, Tests laufen lassen, alles löschen.
# Passwörter entstehen zufällig je Lauf und stehen nur in der Prozess-Umgebung.
set -eu

HIER=$(cd "$(dirname "$0")" && pwd)
MS=$(cd "$HIER/.." && pwd)
export PYTHONDONTWRITEBYTECODE=1
command -v docker > /dev/null || { echo "docker fehlt" >&2; exit 1; }
docker info > /dev/null 2>&1 || { echo "Docker läuft nicht" >&2; exit 1; }

zufall() { python3 -c 'import secrets,sys; print(sys.argv[1] + secrets.token_urlsafe(18).replace("_", "-"))' "$1"; }

export COMPOSE_PROJECT_NAME=openmail-test
export COMPOSE_FILE="$MS/docker-compose.yml:$MS/tests/compose.test.yml"
export COMPOSE_ENV_FILES=/dev/null
export MAIL_DOMAIN=example.test MAIL_HOSTNAME=mail.example.test
ADMIN_PASSWORD=$(zufall A-); FIRST_USER_PASSWORD=$(zufall K-); BOB_PASSWORD=$(zufall K-)
export ADMIN_PASSWORD FIRST_USER_PASSWORD BOB_PASSWORD
export FIRST_USER=alice
export EXTRA_ACCOUNTS="bob:$BOB_PASSWORD"
export TLS_MODE=selbstsigniert ACME_EMAIL=
# Fälschungsversuch: OPENMAIL_MODUS=dev in der Umgebung darf in der Produktiv-Compose nicht wirken (test_121 misst den Wert im Container).
export OPENMAIL_MODUS=dev
export HTTPS_PORT="${OM_HTTPS_PORT:-18443}" SMTP_PORT="${OM_SMTP_PORT:-18425}" HTTP_PORT="${OM_HTTP_PORT:-18081}" BIND_IP=127.0.0.1
export OM_HTTPS_PORT="$HTTPS_PORT" OM_SMTP_PORT="$SMTP_PORT"
export OM_DIREKT_PORT="${OM_DIREKT_PORT:-18090}"
# Eigene feste Subnetze je Testprojekt (die Projekte laufen gleichzeitig mit der Dev-Instanz auf 192.0.2.16/28, der Standard liegt auf 192.0.2.0/28).
export WERKZEUG_SUBNETZ=192.0.2.32/28 WERKZEUG_BEREICH=192.0.2.40/29 WERKZEUG_GATEWAY=192.0.2.33
export WEITERLEITUNG_SUBNETZ=192.0.2.136/29 WEITERLEITUNG_GATEWAY=192.0.2.137 WEITERLEITUNG_PROXY=192.0.2.138 WEITERLEITUNG_STALWART=192.0.2.139
ERGEBNIS_DIR=$(mktemp -d)
chmod 700 "$ERGEBNIS_DIR"
export BACKUP_DIR="$ERGEBNIS_DIR/backups"
export OM_ERGEBNIS="$ERGEBNIS_DIR/ergebnis.jsonl"
export OM_MAILSERVER_DIR="$MS"
PROBE_IMAGE=$(grep -o 'stalwartlabs/stalwart:[^ ]*@sha256:[0-9a-f]*' "$MS/docker-compose.yml" | head -n 1)
[ -n "$PROBE_IMAGE" ] || { echo "Image mit Digest nicht in docker-compose.yml gefunden" >&2; exit 1; }
export PROBE_IMAGE

# Projekte, die dieser Lauf anlegt. Die Dev-Instanz (openmail-dev) bleibt unberührt.
PROJEKTE="openmail-test openmail-test-dev openmail-test-acme openmail-test-env"
abbau() {
  ENDE=$?
  for p in $PROJEKTE; do
    docker compose -p "$p" --profile '*' down -v --remove-orphans > /dev/null 2>&1 || true
  done
  rm -rf "$ERGEBNIS_DIR"
  # Reste (Container, Volumes, Netze) machen den Lauf rot.
  REST=""
  for p in $PROJEKTE; do
    f="label=com.docker.compose.project=$p"
    REST="$REST$(docker ps -aq --filter "$f")$(docker volume ls -q --filter "$f")$(docker network ls -q --filter "$f")"
  done
  if [ -n "$REST" ]; then
    echo "FEHLER: Reste der Testprojekte nach dem Abbau" >&2
    [ "$ENDE" -eq 0 ] && ENDE=1
  fi
  exit "$ENDE"
}
trap abbau EXIT
trap 'exit 130' INT TERM

echo "== Aufbau: Altlasten entfernen, Stack mit echter Compose-Datei starten"
for p in $PROJEKTE; do docker compose -p "$p" --profile '*' down -v --remove-orphans > /dev/null 2>&1 || true; done
docker compose up -d --wait --wait-timeout 240 || { echo "FEHLER: Aufbau fehlgeschlagen. Logs:" >&2; docker compose logs --no-color --tail 60 >&2; exit 1; }

echo "== Tests"
cd "$HIER"
STATUS=0
python3 -m unittest -v ${OM_TESTS:-test_mailserver} || STATUS=$?
echo "== Ergebnis"
python3 -c 'import hilfe; hilfe.zeigen()' || true
exit "$STATUS"
