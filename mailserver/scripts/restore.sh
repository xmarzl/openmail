#!/bin/sh
# Restore: spielt ein Backup zurück. Aufruf: scripts/restore.sh <backup-datei>
# Ersetzt Konfiguration und Daten vollständig durch den Stand des Backups.
set -eu
[ "$#" -eq 1 ] || { echo "Aufruf: scripts/restore.sh <backup-datei>" >&2; exit 2; }
DATEI="$1"
. "$(dirname "$0")/lib.sh"
[ -f "$DATEI" ] || [ -f "$BACKUP_DIR/$DATEI" ] || { echo "FEHLER: Datei nicht gefunden: $DATEI" >&2; exit 1; }
[ -f "$DATEI" ] && case "$(cd "$(dirname "$DATEI")" && pwd)" in "$BACKUP_DIR") ;; *)
  echo "FEHLER: Die Datei muss im Ordner $BACKUP_DIR liegen (BACKUP_DIR in .env)." >&2; exit 1 ;; esac
docker compose run --rm -T werkzeug pruefen "$(basename "$DATEI")" || { echo "FEHLER: Die Datei ist kein gültiges Backup. Der Server läuft unverändert weiter." >&2; exit 1; }
docker compose stop stalwart > /dev/null
echo "== Sicherung des Ist-Stands vor dem Restore"
docker compose run --rm -T werkzeug backup vor-restore || { echo "FEHLER: Sicherung vor dem Restore fehlgeschlagen. Nichts geändert. Server wird wieder gestartet." >&2; docker compose start stalwart > /dev/null; exit 1; }
if docker compose run --rm -T werkzeug restore "$(basename "$DATEI")"; then
  docker compose up -d --wait stalwart
  echo "Restore fertig, Server läuft."
else
  echo "FEHLER: Restore fehlgeschlagen. Der Server bleibt gestoppt, damit keine halben Daten laufen." >&2
  exit 1
fi
