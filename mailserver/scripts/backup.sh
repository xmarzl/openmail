#!/bin/sh
# Backup: stoppt Stalwart kurz, packt Konfiguration und Daten in eine Datei im Ordner BACKUP_DIR, startet wieder.
# Die Datei enthält Mails, DKIM-Schlüssel und Passwort-Hashes. Nur für Berechtigte lesbar halten (Rechte 600).
# Läuft der Server nicht (zum Beispiel nach einem fehlgeschlagenen Restore), gibt es kein Backup.
set -eu
. "$(dirname "$0")/lib.sh"
mkdir -p "$BACKUP_DIR"
chmod 700 "$BACKUP_DIR"
if [ -z "$(docker compose ps --status running -q stalwart)" ]; then
  echo "FEHLER: stalwart läuft nicht. Kein Backup, damit kein halber Zustand gesichert wird. Erst starten oder ein Backup zurückspielen." >&2
  exit 1
fi
neu_starten() { docker compose start stalwart > /dev/null; }
trap neu_starten EXIT
trap 'exit 130' INT TERM HUP
docker compose stop stalwart > /dev/null
docker compose run --rm -T werkzeug backup
