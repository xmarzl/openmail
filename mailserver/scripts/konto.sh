#!/bin/sh
# Konten verwalten (Verwaltung läuft über die Schnittstelle, die Web-Oberfläche ist aus).
#   scripts/konto.sh liste
#   scripts/konto.sh anlegen <name> [passwort]   ohne Passwort: wird erzeugt und einmal angezeigt
#   scripts/konto.sh passwort <name> [passwort]  setzt ein neues Passwort (ein Konto, alle Geräte-Anmeldungen bleiben getrennt)
#   scripts/konto.sh loeschen <name>             löscht Konto samt Postfach
# Ohne Passwort-Angabe wird ein zufälliges erzeugt (empfohlen). Ein Passwort als Argument landet im Shell-Verlauf.
# An den Container geht das Passwort immer per Umgebung, nie als Argument.
set -eu
. "$(dirname "$0")/lib.sh"
befehl="${1:-}"
zufall() { head -c 24 /dev/urandom | base64 | tr '+/=' '-._' | tr -d '\n' | cut -c1-24; }
case "$befehl" in
  liste)
    docker compose run --rm -T werkzeug konto-liste
    ;;
  anlegen | passwort)
    name="${2:-}"
    [ -n "$name" ] || { echo "Aufruf: scripts/konto.sh $befehl <name> [passwort]" >&2; exit 2; }
    erzeugt=""
    KONTO_PASSWORT="${3:-}"
    if [ -z "$KONTO_PASSWORT" ]; then KONTO_PASSWORT=$(zufall); erzeugt=1; fi
    export KONTO_PASSWORT
    if [ "$befehl" = anlegen ]; then
      docker compose run --rm -T -e KONTO_PASSWORT werkzeug konto-anlegen "$name"
    else
      docker compose run --rm -T -e KONTO_PASSWORT werkzeug konto-passwort "$name"
    fi
    if [ -n "$erzeugt" ]; then echo "Passwort (nur jetzt sichtbar): $KONTO_PASSWORT"; fi
    ;;
  loeschen)
    name="${2:-}"
    [ -n "$name" ] || { echo "Aufruf: scripts/konto.sh loeschen <name>" >&2; exit 2; }
    docker compose run --rm -T werkzeug konto-loeschen "$name"
    ;;
  *)
    echo "Aufruf: scripts/konto.sh liste | anlegen <name> [passwort] | passwort <name> [passwort] | loeschen <name>" >&2
    exit 2
    ;;
esac
