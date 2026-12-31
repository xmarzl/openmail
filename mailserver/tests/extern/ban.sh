#!/bin/sh
# 40 fehlgeschlagene OAuth-Anmeldungen (falsches Passwort) von der Adresse der Gegenstelle "probe-extern".
# Aufruf: ban.sh <konto-adresse>
# Ausgabe je Versuch: V <nr> <http-status> <Anfang der Antwort>
set -u
KONTO="$1"
S=urn:ietf:params:oauth:scope:mail
G=urn:ietf:params:oauth:grant-type:device_code
BASIS=https://mail.example.test
PROXY_IP=$(getent hosts proxy | cut -d' ' -f1)
curl() { command curl --resolve "mail.example.test:443:$PROXY_IP" "$@"; }
feld() { sed -n 's/.*"'"$1"'":"\([^"]*\)".*/\1/p'; }
C=$(curl -sk -m 15 -X POST -H 'content-type: application/json' \
  -d '{"client_name":"ban","redirect_uris":["http://127.0.0.1/cb"],"token_endpoint_auth_method":"none","grant_types":["authorization_code","refresh_token","'"$G"'"],"response_types":["code"],"scope":"'"$S"'"}' \
  "$BASIS/auth/register" | feld client_id)
i=0
while [ "$i" -lt 40 ]; do
  i=$((i + 1))
  U=$(curl -sk -m 10 -X POST -d "client_id=$C&scope=$S" "$BASIS/auth/device" | feld user_code)
  R=$(curl -sk -m 10 -w '\n%{http_code}' -X POST -H 'content-type: application/json' \
    -d '{"type":"authDevice","accountName":"'"$KONTO"'","accountSecret":"falsch-falsch-123","code":"'"$U"'","consent":true}' "$BASIS/api/auth")
  echo "V $i $(echo "$R" | tail -n 1) $(echo "$R" | head -n 1 | cut -c1-60)"
done
