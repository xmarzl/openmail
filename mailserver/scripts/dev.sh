#!/bin/sh
# Dev-Instanz: up | down | reset | status. Aufruf über `make dev-up` usw. im Ordner mailserver/.
# Zugangsdaten entstehen beim ersten Start zufällig und stehen nur in dev/zugang.txt (gitignoriert).
set -eu
HIER=$(cd "$(dirname "$0")/.." && pwd)
ZUGANG="${DEV_ZUGANG:-$HIER/dev/zugang.txt}"
PROJEKT="${DEV_PROJEKT:-openmail-dev}"
export DEV_PORT="${DEV_PORT:-18480}"
dc() { docker compose --project-directory "$HIER" -p "$PROJEKT" -f "$HIER/docker-compose.yml" -f "$HIER/dev/compose.dev.yml" --env-file "$ZUGANG" "$@"; }
zufall() { head -c 18 /dev/urandom | base64 | tr '+/=' '-_.' | tr -d '\n'; }

zugang_schreiben() {
  url="${DEV_URL:-http://127.0.0.1:$DEV_PORT}"
  umask 077
  cat > "$ZUGANG" <<EOT
# Zugangsdaten der Dev-Instanz. Nur Testdaten. Nicht einchecken (gitignoriert).
# Adresse auf dem Rechner: http://127.0.0.1:$DEV_PORT
# Adresse im Android-Emulator: siehe dev/README.md (adb reverse oder 10.0.2.2)
MAIL_DOMAIN=example.test
MAIL_HOSTNAME=mail.example.test
ADMIN_PASSWORD=A-$(zufall)
FIRST_USER=alice
FIRST_USER_PASSWORD=K-$(zufall)
DEV_URL=$url
DEV_KONTEN="bob:K-$(zufall) carol:K-$(zufall)"
WERKZEUG_SUBNETZ=${DEV_SUBNETZ:-192.0.2.16/28}
WERKZEUG_BEREICH=${DEV_BEREICH:-192.0.2.24/29}
WERKZEUG_GATEWAY=${DEV_GATEWAY:-192.0.2.17}
WEITERLEITUNG_SUBNETZ=${DEV_WEITERLEITUNG:-192.0.2.152/29}
WEITERLEITUNG_GATEWAY=${DEV_WEITERLEITUNG_GATEWAY:-192.0.2.153}
WEITERLEITUNG_PROXY=${DEV_WEITERLEITUNG_PROXY:-192.0.2.154}
WEITERLEITUNG_STALWART=${DEV_WEITERLEITUNG_STALWART:-192.0.2.155}
EOT
}

befehl="${1:-status}"
case "$befehl" in
  up)
    command -v docker > /dev/null || { echo "docker fehlt" >&2; exit 1; }
    if [ ! -f "$ZUGANG" ]; then
      if docker volume ls -q --filter "label=com.docker.compose.project=$PROJEKT" | grep -q .; then
        echo "FEHLER: Daten der Dev-Instanz sind da, aber dev/zugang.txt fehlt. Erst 'make dev-reset', dann 'make dev-up'." >&2
        exit 1
      fi
      zugang_schreiben
    fi
    # Ältere zugang.txt ohne Subnetz: eigenes Subnetz der Dev-Instanz ergänzen (sonst Konflikt mit dem Standard des Produktivsystems).
    grep -q '^WERKZEUG_SUBNETZ=' "$ZUGANG" || echo "WERKZEUG_SUBNETZ=${DEV_SUBNETZ:-192.0.2.16/28}" >> "$ZUGANG"
    grep -q '^WERKZEUG_BEREICH=' "$ZUGANG" || echo "WERKZEUG_BEREICH=${DEV_BEREICH:-192.0.2.24/29}" >> "$ZUGANG"
    grep -q '^WERKZEUG_GATEWAY=' "$ZUGANG" || echo "WERKZEUG_GATEWAY=${DEV_GATEWAY:-192.0.2.17}" >> "$ZUGANG"
    grep -q '^WEITERLEITUNG_SUBNETZ=' "$ZUGANG" || echo "WEITERLEITUNG_SUBNETZ=${DEV_WEITERLEITUNG:-192.0.2.152/29}" >> "$ZUGANG"
    grep -q '^WEITERLEITUNG_GATEWAY=' "$ZUGANG" || echo "WEITERLEITUNG_GATEWAY=${DEV_WEITERLEITUNG_GATEWAY:-192.0.2.153}" >> "$ZUGANG"
    grep -q '^WEITERLEITUNG_PROXY=' "$ZUGANG" || echo "WEITERLEITUNG_PROXY=${DEV_WEITERLEITUNG_PROXY:-192.0.2.154}" >> "$ZUGANG"
    grep -q '^WEITERLEITUNG_STALWART=' "$ZUGANG" || echo "WEITERLEITUNG_STALWART=${DEV_WEITERLEITUNG_STALWART:-192.0.2.155}" >> "$ZUGANG"
    dc up -d --wait --wait-timeout 180
    echo
    echo "Dev-Instanz läuft: http://127.0.0.1:$DEV_PORT"
    echo "Zugang: $ZUGANG"
    ;;
  down)
    [ -f "$ZUGANG" ] || { echo "Keine Dev-Instanz (dev/zugang.txt fehlt)."; exit 0; }
    dc down --remove-orphans
    echo "Dev-Instanz gestoppt. Daten bleiben erhalten. Löschen: make dev-reset"
    ;;
  reset)
    if [ -f "$ZUGANG" ]; then
      dc down -v --remove-orphans
    else
      # Ohne zugang.txt lässt sich die Compose-Datei nicht laden (Pflichtwerte). Aufräumen per Label.
      docker ps -aq --filter "label=com.docker.compose.project=$PROJEKT" | xargs docker rm -f > /dev/null 2>&1 || true
      docker volume ls -q --filter "label=com.docker.compose.project=$PROJEKT" | xargs docker volume rm > /dev/null 2>&1 || true
      docker network ls -q --filter "label=com.docker.compose.project=$PROJEKT" | xargs docker network rm > /dev/null 2>&1 || true
    fi
    rm -f "$ZUGANG"
    echo "Dev-Instanz samt Daten und Zugang gelöscht."
    ;;
  status)
    [ -f "$ZUGANG" ] || { echo "Keine Dev-Instanz."; exit 0; }
    dc ps
    ;;
  *)
    echo "Aufruf: dev.sh up|down|reset|status" >&2
    exit 2
    ;;
esac
