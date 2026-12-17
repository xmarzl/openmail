# Gemeinsame Hilfen der Wrapper-Skripte (wird mit `.` geladen).
HIER=$(cd "$(dirname "$0")/.." && pwd)
cd "$HIER"
# BACKUP_DIR: Umgebung vor .env vor Standard (Compose liest .env selbst, die Skripte brauchen den Wert vorher).
if [ -z "${BACKUP_DIR:-}" ] && [ -f .env ]; then
  BACKUP_DIR=$(sed -n 's/^BACKUP_DIR=//p' .env | tail -n 1 | tr -d '"'"'")
fi
export BACKUP_DIR="${BACKUP_DIR:-$HIER/backups}"
case "$BACKUP_DIR" in /*) ;; *) BACKUP_DIR="$HIER/$BACKUP_DIR"; export BACKUP_DIR ;; esac
command -v docker > /dev/null || { echo "FEHLER: docker fehlt." >&2; exit 1; }
if [ ! -f .env ] && [ -z "${COMPOSE_FILE:-}" ] && [ -z "${MAIL_DOMAIN:-}" ]; then
  echo "FEHLER: .env fehlt in $HIER (cp .env.example .env)." >&2
  exit 1
fi
