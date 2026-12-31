#!/bin/sh
# Update auf die in docker-compose.yml gepinnte Stalwart-Version.
# Ablauf: Backup, neues Image holen, Dienst neu starten, Gesundheit prüfen.
# Die Version ändert sich nur durch eine neue docker-compose.yml (git pull). Nie `latest` verwenden.
set -eu
. "$(dirname "$0")/lib.sh"
echo "== Backup vor dem Update"
sh "$HIER/scripts/backup.sh"
echo "== Image holen"
docker compose pull stalwart
echo "== Neu starten"
docker compose up -d --wait
docker compose ps
