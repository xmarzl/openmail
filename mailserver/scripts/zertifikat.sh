#!/bin/sh
# Zertifikate: scripts/zertifikat.sh status | neu
#   status  zeigt, ob ein Zertifikat da ist, wer es ausgestellt hat und bis wann es gilt
#   neu     fordert das Zertifikat erneut an (nach Korrektur von DNS oder Firewall)
set -eu
. "$(dirname "$0")/lib.sh"
case "${1:-}" in
  status)
    docker compose run --rm -T werkzeug tls-status
    # Das HTTPS-Zertifikat liefert der Proxy. Die Abfrage läuft im Proxy-Container (das Werkzeug-Netz erreicht den Proxy nicht).
    echo "== Zertifikat für HTTPS (Proxy)"
    docker compose exec -T proxy sh -c 'curl -vsk -m 15 --connect-to "$MAIL_HOSTNAME:443:127.0.0.1:443" "https://$MAIL_HOSTNAME/_proxy/health" -o /dev/null 2>&1 | grep -E "^\* +(subject|issuer|expire date|start date):"' || echo "keine Angaben erhalten"
    ;;
  neu) docker compose run --rm -T werkzeug tls-neu ;;
  *) echo "Aufruf: scripts/zertifikat.sh status | neu" >&2; exit 2 ;;
esac
