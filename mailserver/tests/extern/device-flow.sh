#!/bin/sh
# OAuth Device Flow gegen den Server, ausgeführt in der Gegenstelle "probe-extern" (Adresse aus dem Internet-Netz).
# Aufruf: device-flow.sh <konto-adresse> <passwort> [gefälschte-adresse]
#   Dritter Parameter: Adresse, die als X-Forwarded-For, Forwarded und X-Real-IP mitgeschickt wird (Fälschungsversuch).
# Ausgabe: Zeile AUTH=<Antwort von /api/auth> und Zeile TOKEN=<Access-Token oder leer>
set -u
KONTO="$1"
PW="$2"
FALSCH="${3:-}"
G=urn:ietf:params:oauth:grant-type:device_code
S=urn:ietf:params:oauth:scope:mail
# Ziel: der Proxy im Docker-Netz (Name proxy, Port 443). PROXY_IP und PORT setzen einen anderen Weg (zum Beispiel 127.0.0.1 und den veröffentlichten Port).
PORT="${PORT:-443}"
PROXY_IP="${PROXY_IP:-$(getent hosts proxy | cut -d' ' -f1)}"
BASIS="https://mail.example.test:$PORT"
curl() { command curl --resolve "mail.example.test:$PORT:$PROXY_IP" "$@"; }
feld() { sed -n 's/.*"'"$1"'":"\([^"]*\)".*/\1/p'; }
C=$(curl -sk -m 15 -X POST -H 'content-type: application/json' \
  -d '{"client_name":"extern","redirect_uris":["http://127.0.0.1/cb"],"token_endpoint_auth_method":"none","grant_types":["authorization_code","refresh_token","'"$G"'"],"response_types":["code"],"scope":"'"$S"'"}' \
  "$BASIS/auth/register" | feld client_id)
D=$(curl -sk -m 15 -X POST -d "client_id=$C&scope=$S" "$BASIS/auth/device")
U=$(echo "$D" | feld user_code)
K=$(echo "$D" | feld device_code)
if [ -n "$FALSCH" ]; then
  set -- -H "X-Forwarded-For: $FALSCH" -H "Forwarded: for=$FALSCH" -H "X-Real-IP: $FALSCH" -H "X-Client-IP: $FALSCH"
else
  set --
fi
A=$(curl -sk -m 15 "$@" -X POST -H 'content-type: application/json' \
  -d '{"type":"authDevice","accountName":"'"$KONTO"'","accountSecret":"'"$PW"'","code":"'"$U"'","consent":true}' "$BASIS/api/auth")
echo "AUTH=$A"
T=$(curl -sk -m 15 -X POST -d "grant_type=$G&device_code=$K&client_id=$C" "$BASIS/auth/token")
echo "TOKEN=$(echo "$T" | feld access_token)"
