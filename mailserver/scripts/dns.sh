#!/bin/sh
# Zeigt die DNS-Einträge der Domain (MX, SPF, DKIM, DMARC) so, wie sie beim DNS-Anbieter einzutragen sind.
set -eu
. "$(dirname "$0")/lib.sh"
docker compose run --rm -T werkzeug dns
