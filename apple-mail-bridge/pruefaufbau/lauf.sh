#!/bin/sh
# Ablauf: Aufbau, Einrichten, Tests, Abbau. Der Abbau läuft immer (auch bei Fehler oder Abbruch).
set -eu

HIER=$(cd "$(dirname "$0")" && pwd)
export PYTHONDONTWRITEBYTECODE=1
export PA_COMPOSE_FILE="$HIER/compose.yml"
export PA_PROJEKT=mail-bridge-pruef
export PA_HTTP_PORT="${PA_HTTP_PORT:-18480}"
export PA_SMTP_PORT="${PA_SMTP_PORT:-18425}"
# Passwörter nur zur Laufzeit, nur in dieser Umgebung.
zufall() { python3 -c 'import secrets,sys; print(sys.argv[1] + secrets.token_urlsafe(18))' "$1"; }
PA_ADMIN_PW=$(zufall A-)
PA_ALICE_PW=$(zufall K-)
PA_BOB_PW=$(zufall K-)
export PA_ADMIN_PW PA_ALICE_PW PA_BOB_PW

ERGEBNIS_DIR=$(mktemp -d)
export PA_ERGEBNIS="$ERGEBNIS_DIR/ergebnis.jsonl"
# Bridge-Test (make test-bridge): der Test legt die Prozessnummer der Bridge hier ab, der Abbau beendet sie.
export PA_BRIDGE_PID="$ERGEBNIS_DIR/bridge.pid"

dc() { docker compose -f "$PA_COMPOSE_FILE" -p "$PA_PROJEKT" --profile '*' "$@"; }

abbau() {
  ENDE=$?
  [ -f "$PA_BRIDGE_PID" ] && kill "$(cat "$PA_BRIDGE_PID")" 2>/dev/null || true
  dc down -v --remove-orphans >/dev/null 2>&1 || true
  rm -rf "$ERGEBNIS_DIR"
  # Reste (Container auch aus compose run, Volumes, Netze) machen den Lauf rot.
  REST="$(docker ps -aq --filter label=projekt=mail-bridge)$(docker volume ls -q --filter label=projekt=mail-bridge)$(docker network ls -q --filter label=projekt=mail-bridge)"
  if [ -n "$REST" ]; then
    echo "FEHLER: Reste mit Label projekt=mail-bridge nach dem Abbau" >&2
    [ "$ENDE" -eq 0 ] && ENDE=1
  fi
  exit "$ENDE"
}
trap abbau EXIT
trap 'exit 130' INT TERM

echo "== Aufbau: Altlasten entfernen, Konfiguration schreiben, Einrichtung im Recovery-Modus"
dc down -v --remove-orphans >/dev/null 2>&1 || true
dc run --rm -T init
dc up -d setup
python3 "$HIER/einrichten.py" warten
python3 "$HIER/einrichten.py" einrichten
dc rm -sf setup >/dev/null

echo "== Normalbetrieb starten"
dc up -d stalwart
python3 "$HIER/einrichten.py" warten

echo "== Tests"
cd "$HIER/tests"
STATUS=0
# PA_TESTS darf mehrere Testmodule nennen (durch Leerzeichen getrennt).
# shellcheck disable=SC2086
python3 -m unittest -v ${PA_TESTS:-test_pruefaufbau} || STATUS=$?
echo "== Ergebnis je Prüfpunkt (Messwerte dieses Laufs)"
python3 "$HIER/tests/hilfe.py" zeigen || true
exit "$STATUS"
