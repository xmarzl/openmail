#!/bin/sh
# Wartungswerkzeuge im Container (Image von Stalwart).
# Befehle: dns | konto-liste | konto-anlegen | konto-passwort | konto-loeschen | tls | tls-wartung | tls-status | tls-neu | backup | pruefen <datei> | restore <datei>
# Aufruf über die Wrapper in scripts/ (dns.sh, zertifikat.sh, backup.sh, restore.sh) oder den Dienst "zertifikat", nicht direkt.
set -eu

API="${STALWART_API:-http://stalwart:8080}"
ANTWORT=/tmp/antwort.json
KOPF=/tmp/kopf.txt

fehler() { echo "FEHLER: $*" >&2; exit 1; }

# Punkte (und andere Regex-Zeichen) für sed maskieren, damit max.muster nicht max-muster trifft.
regex_maskieren() { printf '%s' "$1" | sed 's/[][\.*^$/]/\\&/g'; }

# Anmeldung als Verwalter (admin@<Domain>) über die HTTPS-Schnittstelle des Servers im Docker-Netz.
admin_vorbereiten() {
  : "${MAIL_DOMAIN:?MAIL_DOMAIN fehlt}" "${ADMIN_PASSWORD:?ADMIN_PASSWORD fehlt}"
  printf 'Authorization: Basic %s\n' "$(printf 'admin@%s:%s' "$MAIL_DOMAIN" "$ADMIN_PASSWORD" | base64 -w0)" > "$KOPF"
  chmod 600 "$KOPF"
}

# $1 = methodCalls als JSON. Antwort in $ANTWORT. Bricht bei Fehlern in der Antwort ab.
admin_jmap() {
  printf '{"using":["urn:ietf:params:jmap:core","urn:stalwart:jmap"],"methodCalls":%s}' "$1" \
    | curl -sSk -m 60 -H @"$KOPF" -H 'Content-Type: application/json' -d @- "$API/jmap/" > "$ANTWORT" \
    || fehler "Server nicht erreichbar. Läuft er (docker compose ps)?"
  if grep -Eq '"(notCreated|notUpdated|notDestroyed)"|"error"|^\{"type"|"status":40' "$ANTWORT"; then
    echo "Antwort des Servers:" >&2
    cat "$ANTWORT" >&2
    echo >&2
    fehler "Der Server hat die Anfrage abgelehnt."
  fi
}

server_abwarten() {
  i=0
  until curl -fsSk -m 3 "$API/healthz/live" > /dev/null 2>&1; do
    i=$((i + 1))
    [ "$i" -le 60 ] || fehler "Server antwortet nicht innerhalb von 60 s."
    sleep 1
  done
}

domain_id() {
  admin_jmap '[["x:Domain/get",{"properties":["name","certificateManagement"]},"d"]]'
  DOMAIN_ID=$(sed -n 's/.*"name":"'"$(regex_maskieren "$MAIL_DOMAIN")"'".*"id":"\([^"]*\)"}.*/\1/p' "$ANTWORT" | head -n 1)
  [ -n "$DOMAIN_ID" ] || fehler "Domain $MAIL_DOMAIN nicht gefunden."
}

# Kontoname und Passwort prüfen (gleiche Regeln wie bei der Einrichtung).
konto_pruefen() { # $1 = Name, $2 = Passwort
  echo "$1" | grep -Eq '^[a-z0-9][a-z0-9._-]*$' || fehler "Kontoname: nur Kleinbuchstaben, Ziffern, Punkt, Unterstrich und Bindestrich."
  echo "$2" | grep -Eq '^[A-Za-z0-9._!#%+=@:,~*?/-]{12,128}$' \
    || fehler "Passwort: 12 bis 128 Zeichen aus Buchstaben, Ziffern und . _ ! # % + = @ : , ~ * ? / -"
}

# Id eines Kontos nach Namen. Setzt KONTO_ID.
konto_id() { # $1 = Name
  echo "${1:-}" | grep -Eq '^[a-z0-9][a-z0-9._-]*$' || fehler "Ungültiger Kontoname: ${1:-}"
  admin_jmap '[["x:Account/get",{"properties":["name"]},"a"]]'
  KONTO_ID=$(sed 's/},{/}\n{/g' "$ANTWORT" | sed -n 's/.*"name":"'"$(regex_maskieren "$1")"'","id":"\([^"]*\)".*/\1/p' | head -n 1)
  [ -n "$KONTO_ID" ] || fehler "Konto nicht gefunden: $1"
}

befehl="${1:-}"
case "$befehl" in
  dns)
    admin_vorbereiten
    admin_jmap '[["x:Domain/get",{"properties":["name","dnsZoneFile"]},"d"]]'
    grep -q '"dnsZoneFile"' "$ANTWORT" || fehler "Keine DNS-Daten erhalten."
    sed -n 's/.*"dnsZoneFile":"\(.*\)","id".*/\1/p' "$ANTWORT" | sed 's/\\n/\n/g; s/\\"/"/g' \
      | grep -Ev '^_(caldavs|carddavs|imaps|pop3s|submissions)\._tcp\.|^(ua-auto-config|autoconfig|autodiscover|mta-sts)\.|^_(ua-auto-config|mta-sts)\.|^_smtp\._tls\.' \
      | sed '/^$/d'
    ;;

  konto-liste)
    admin_vorbereiten
    admin_jmap '[["x:Account/get",{"properties":["emailAddress","roles"]},"a"]]'
    sed 's/},{/}\n{/g' "$ANTWORT" | grep -o '"roles":{"@type":"[A-Za-z]*"},"emailAddress":"[^"]*"' \
      | sed 's/"roles":{"@type":"\([A-Za-z]*\)"},"emailAddress":"\([^"]*\)"/\2 (\1)/' | sort
    ;;

  konto-anlegen)
    name="${2:-}"; : "${KONTO_PASSWORT:?KONTO_PASSWORT fehlt}"
    [ "$name" != admin ] || fehler "Der Name admin ist für den Verwalter reserviert."
    konto_pruefen "$name" "$KONTO_PASSWORT"
    admin_vorbereiten
    domain_id
    admin_jmap '[["x:Account/set",{"create":{"k":{"@type":"User","name":"'"$name"'","domainId":"'"$DOMAIN_ID"'","roles":{"@type":"User"},"credentials":{"0":{"@type":"Password","secret":"'"$KONTO_PASSWORT"'"}}}}},"a"]]'
    echo "Konto angelegt: $name@$MAIL_DOMAIN"
    ;;

  konto-passwort)
    name="${2:-}"; : "${KONTO_PASSWORT:?KONTO_PASSWORT fehlt}"
    konto_pruefen "$name" "$KONTO_PASSWORT"
    admin_vorbereiten
    konto_id "$name"
    admin_jmap '[["x:Account/set",{"update":{"'"$KONTO_ID"'":{"credentials/0/secret":"'"$KONTO_PASSWORT"'"}}},"a"]]'
    echo "Passwort geändert: $name@$MAIL_DOMAIN"
    ;;

  konto-loeschen)
    name="${2:-}"
    [ "$name" != admin ] || fehler "Das Verwalter-Konto admin wird nicht gelöscht."
    admin_vorbereiten
    konto_id "$name"
    admin_jmap '[["x:Account/set",{"destroy":["'"$KONTO_ID"'"]},"a"]]'
    echo "Konto gelöscht: $name@$MAIL_DOMAIN (Postfach und Mails sind weg)"
    ;;

  tls)
    # Richtet das automatische Zertifikat für SMTP ein (ACME, HTTP-01 über Port 80 und den Proxy). Läuft bei jedem `up`, wirkt nur einmal.
    TLS_MODE="${TLS_MODE:-acme}"
    if [ "$TLS_MODE" != acme ]; then
      echo "TLS_MODE=$TLS_MODE: keine automatischen Zertifikate (Stalwart nutzt ein selbstsigniertes Zertifikat)."
      exit 0
    fi
    : "${MAIL_HOSTNAME:?MAIL_HOSTNAME fehlt}" "${ACME_EMAIL:?ACME_EMAIL fehlt}"
    ACME_DIRECTORY="${ACME_DIRECTORY:-https://acme-v02.api.letsencrypt.org/directory}"
    admin_vorbereiten
    server_abwarten
    domain_id
    if grep -q '"@type":"Automatic"' "$ANTWORT"; then
      echo "Automatische Zertifikate sind schon eingerichtet."
      exit 0
    fi
    echo "== ACME-Konto bei $ACME_DIRECTORY anlegen"
    admin_jmap '[["x:AcmeProvider/set",{"create":{"p":{"description":"ACME","directory":"'"$ACME_DIRECTORY"'","contact":{"'"$ACME_EMAIL"'":true},"challengeType":"Http01"}}},"a"]]'
    PROVIDER_ID=$(sed -n 's/.*"created":{"p":{"id":"\([^"]*\)".*/\1/p' "$ANTWORT" | head -n 1)
    [ -n "$PROVIDER_ID" ] || fehler "ACME-Anbieter-Id nicht gefunden."
    echo "== Zertifikat für $MAIL_HOSTNAME anfordern"
    admin_jmap '[["x:Domain/set",{"update":{"'"$DOMAIN_ID"'":{"certificateManagement":{"@type":"Automatic","acmeProviderId":"'"$PROVIDER_ID"'","subjectAlternativeNames":{"'"$MAIL_HOSTNAME"'":true}}}}},"c"]]'
    echo "Die Ausstellung läuft im Hintergrund (rund 1 Minute). Zustand: scripts/zertifikat.sh status"
    ;;

  tls-wartung)
    # Dauerlauf des Dienstes "zertifikat": richtet ACME ein und prüft danach stündlich.
    # Fehler (zum Beispiel kein Internet) bremsen den Mailserver nicht. Neuer Versuch nach 5 Minuten.
    trap 'exit 0' TERM INT
    while :; do
      if sh "$0" tls; then pause=3600; else echo "FEHLER: Einrichtung der Zertifikate fehlgeschlagen. Neuer Versuch in 5 Minuten." >&2; pause=300; fi
      sleep "$pause" &
      wait $! || true
    done
    ;;

  tls-status)
    admin_vorbereiten
    : "${MAIL_HOSTNAME:?MAIL_HOSTNAME fehlt}"
    admin_jmap '[["x:Certificate/get",{"properties":["id"]},"c"],["x:Task/get",{},"t"]]'
    zahl=$(grep -o '"x:Certificate/get",{[^]]*"list":\[{' "$ANTWORT" | wc -l)
    if [ "$zahl" -gt 0 ]; then echo "Zertifikat im Server: vorhanden"; else echo "Zertifikat im Server: keines"; fi
    grep -o '"failureReason":"[^"]*"' "$ANTWORT" | grep -i 'acme\|authentic\|order\|challenge' | sed 's/^/Letzter Fehler der Ausstellung: /' || true
    echo "== Zertifikat für SMTP (Stalwart) von $MAIL_HOSTNAME"
    curl -vsk -m 15 --ssl-reqd --connect-to "$MAIL_HOSTNAME:25:stalwart:25" "smtp://$MAIL_HOSTNAME:25/client.example.test" -o /dev/null 2>&1 \
      | grep -E '^\* +(subject|issuer|expire date|start date):' || echo "keine Angaben erhalten"
    ;;

  tls-neu)
    # Fordert das Zertifikat neu an (zum Beispiel nach Korrektur von DNS oder Firewall).
    admin_vorbereiten
    domain_id
    grep -q '"@type":"Automatic"' "$ANTWORT" || fehler "Automatische Zertifikate sind nicht eingerichtet (TLS_MODE=acme und docker compose up -d)."
    ACME_ID=$(sed -n 's/.*"acmeProviderId":"\([^"]*\)".*/\1/p' "$ANTWORT" | head -n 1)
    admin_jmap '[["x:Domain/set",{"update":{"'"$DOMAIN_ID"'":{"certificateManagement":{"@type":"Manual"}}}},"m"]]'
    admin_jmap '[["x:Domain/set",{"update":{"'"$DOMAIN_ID"'":{"certificateManagement":{"@type":"Automatic","acmeProviderId":"'"$ACME_ID"'","subjectAlternativeNames":{"'"${MAIL_HOSTNAME:?}"'":true}}}}},"a"]]'
    echo "Zertifikat wird neu angefordert. Zustand: scripts/zertifikat.sh status"
    ;;

  backup)
    [ -d /backups ] || fehler "/backups ist nicht eingehängt."
    praefix="${2:-openmail}"
    echo "$praefix" | grep -Eq '^[a-z][a-z-]*$' || fehler "Ungültiger Präfix: $praefix"
    ziel="/backups/$praefix-$(date -u +%Y%m%d-%H%M%S).tar.gz"
    umask 077
    tar -czf "$ziel" -C / etc/stalwart var/lib/stalwart
    tar -tzf "$ziel" > /dev/null || fehler "Backup-Datei ist nicht lesbar."
    # Datei gehört dem Besitzer des Backup-Ordners, damit er sie ohne sudo wegkopieren kann.
    chown "$(stat -c %u /backups):$(stat -c %g /backups)" "$ziel"
    echo "$ziel"
    ;;

  pruefen)
    # Prüft eine Backup-Datei, ohne etwas zu ändern. Läuft vor dem Stoppen des Servers.
    datei="/backups/$(basename "${2:?Aufruf: pruefen <datei>}")"
    [ -f "$datei" ] || fehler "Backup nicht gefunden: $datei"
    tar -tzf "$datei" > /dev/null 2>&1 || fehler "Backup-Datei ist nicht lesbar: $datei"
    tar -tzf "$datei" | grep -q '^var/lib/stalwart/' || fehler "Das ist kein OpenMail-Backup: $datei"
    tar -tzf "$datei" | grep -q '^etc/stalwart/config.json$' || fehler "Das ist kein OpenMail-Backup (config.json fehlt): $datei"
    echo "Backup ist gültig: $datei"
    ;;

  restore)
    datei="${2:-}"
    [ -n "$datei" ] || fehler "Aufruf: restore <datei>"
    datei="/backups/$(basename "$datei")"
    sh "$0" pruefen "$datei" > /dev/null || fehler "Backup ist ungültig: $datei"
    find /var/lib/stalwart /etc/stalwart -mindepth 1 -delete
    tar -xzf "$datei" -C /
    chown -R 2000:2000 /etc/stalwart /var/lib/stalwart
    echo "Zurückgespielt: $datei"
    ;;

  *)
    fehler "Aufruf: werkzeug.sh dns | konto-liste | konto-anlegen <name> | konto-passwort <name> | konto-loeschen <name> | tls | tls-status | tls-neu | backup | pruefen <datei> | restore <datei>"
    ;;
esac
