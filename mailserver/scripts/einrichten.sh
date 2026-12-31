#!/bin/sh
# Ersteinrichtung von Stalwart. Läuft einmal im Container "einrichten" (Image von Stalwart, ohne Root).
# Ablauf: Konfiguration schreiben, Stalwart kurz mit Einmal-Zugang starten, per JMAP einrichten, beenden.
# Danach startet der Dienst "stalwart" im Normalbetrieb mit den fertigen Listenern.
# Läuft erneut ohne Wirkung, sobald die Markierungsdatei existiert (Neustart mit erhaltenen Daten).
# Passwörter stehen nie in Dateien. Das Einmal-Passwort für die Einrichtung entsteht hier zufällig.
set -eu

STALWART=/usr/local/bin/stalwart
CONF=/etc/stalwart/config.json
MARKE=/var/lib/stalwart/.openmail-eingerichtet
API=http://127.0.0.1:8080
LOG=/tmp/stalwart-einrichtung.log
ANTWORT=/tmp/antwort.json
KOPF=/tmp/kopf.txt
PID=""

fehler() {
  echo "FEHLER: $*" >&2
  exit 1
}

aufraeumen() {
  ENDE=$?
  if [ -n "$PID" ] && kill -0 "$PID" 2>/dev/null; then
    kill -TERM "$PID" 2>/dev/null || true
    wait "$PID" 2>/dev/null || true
  fi
  rm -f "$KOPF"
  if [ "$ENDE" -ne 0 ] && [ -f "$LOG" ]; then
    echo "--- Log der Einrichtung (letzte 40 Zeilen) ---" >&2
    tail -n 40 "$LOG" >&2
  fi
  exit "$ENDE"
}
trap aufraeumen EXIT
trap 'exit 143' TERM INT

if [ -f "$MARKE" ]; then
  echo "Bereits eingerichtet ($MARKE). Nichts zu tun."
  exit 0
fi

BEGONNEN=/var/lib/stalwart/.openmail-einrichtung-begonnen

# --- Eingaben prüfen -----------------------------------------------------
: "${MAIL_DOMAIN:?}" "${MAIL_HOSTNAME:?}" "${ADMIN_PASSWORD:?}" "${FIRST_USER:?}" "${FIRST_USER_PASSWORD:?}"
TLS_MODE="${TLS_MODE:-acme}"
OPENMAIL_MODUS="${OPENMAIL_MODUS:-produktiv}"
EXTRA_ACCOUNTS="${EXTRA_ACCOUNTS:-}"
# Netze aus docker-compose.yml. Die Vorgaben hier sind dieselben wie dort.
WERKZEUG_SUBNETZ="${WERKZEUG_SUBNETZ:-192.0.2.0/28}"
WERKZEUG_BEREICH="${WERKZEUG_BEREICH:-192.0.2.8/29}"
WERKZEUG_GATEWAY="${WERKZEUG_GATEWAY:-192.0.2.1}"
WEITERLEITUNG_SUBNETZ="${WEITERLEITUNG_SUBNETZ:-192.0.2.128/29}"
WEITERLEITUNG_GATEWAY="${WEITERLEITUNG_GATEWAY:-192.0.2.129}"
WEITERLEITUNG_PROXY="${WEITERLEITUNG_PROXY:-192.0.2.130}"
WEITERLEITUNG_STALWART="${WEITERLEITUNG_STALWART:-192.0.2.131}"
# Netze, aus denen sich der Verwalter anmelden darf. Standard: der Adressbereich der Container im Werkzeug-Netz
# (ohne die Gateway-Adresse des Hosts). Von überall sonst (Internet, Proxy, andere Container) wird die Anmeldung mit 403 abgelehnt.
# Die Produktiv-Compose gibt dafür immer WERKZEUG_BEREICH vor. Nur die Dev-Instanz setzt es eigens.
ADMIN_NETZE="${ADMIN_NETZE:-$WERKZEUG_BEREICH}"

echo "$MAIL_DOMAIN" | grep -Eq '^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$' \
  || fehler "MAIL_DOMAIN ist keine gültige Domain (nur Kleinbuchstaben, Ziffern, Bindestrich, Punkt): $MAIL_DOMAIN"
echo "$MAIL_HOSTNAME" | grep -Eq '^[a-z0-9]([a-z0-9-]*[a-z0-9])?(\.[a-z0-9]([a-z0-9-]*[a-z0-9])?)+$' \
  || fehler "MAIL_HOSTNAME ist kein gültiger Rechnername: $MAIL_HOSTNAME"
echo "$FIRST_USER" | grep -Eq '^[a-z0-9][a-z0-9._-]*$' \
  || fehler "FIRST_USER darf nur Kleinbuchstaben, Ziffern, Punkt, Unterstrich und Bindestrich enthalten: $FIRST_USER"
[ "$FIRST_USER" != "admin" ] || fehler "FIRST_USER darf nicht admin heißen (das ist das Verwalter-Konto)."
case "$TLS_MODE" in acme | selbstsigniert) ;; *) fehler "TLS_MODE muss acme oder selbstsigniert sein: $TLS_MODE" ;; esac
case "$OPENMAIL_MODUS" in produktiv | dev) ;; *) fehler "OPENMAIL_MODUS muss produktiv oder dev sein" ;; esac

passwort_pruefen() { # $1 = Name, $2 = Wert
  echo "$2" | grep -Eq '^[A-Za-z0-9._!#%+=@:,~*?/-]{12,128}$' \
    || fehler "$1 muss 12 bis 128 Zeichen lang sein und darf nur Buchstaben, Ziffern und . _ ! # % + = @ : , ~ * ? / - enthalten."
}
passwort_pruefen ADMIN_PASSWORD "$ADMIN_PASSWORD"
passwort_pruefen FIRST_USER_PASSWORD "$FIRST_USER_PASSWORD"
ADMIN_IPS=""
for netz in $ADMIN_NETZE; do
  ADMIN_IPS="$ADMIN_IPS${ADMIN_IPS:+,}\"$netz\":true"
done
for eintrag in $EXTRA_ACCOUNTS; do
  name="${eintrag%%:*}"
  pw="${eintrag#*:}"
  echo "$name" | grep -Eq '^[a-z0-9][a-z0-9._-]*$' || fehler "EXTRA_ACCOUNTS: ungültiger Kontoname: $name"
  passwort_pruefen "EXTRA_ACCOUNTS ($name)" "$pw"
done
if [ "$TLS_MODE" = acme ]; then
  echo "${ACME_EMAIL:-}" | grep -Eq '^[^@ ]+@[^@ ]+\.[^@ ]+$' \
    || fehler "ACME_EMAIL fehlt oder ist keine Adresse (Pflicht bei TLS_MODE=acme)."
fi

# --- Netzangaben prüfen (fail-closed): Bei jedem Zweifel bricht die Einrichtung ab, bevor etwas angelegt wird -------------------
ip_pruefen() { # $1 = Name, $2 = a.b.c.d
  echo "$2" | grep -Eq '^[0-9]{1,3}(\.[0-9]{1,3}){3}$' || fehler "$1: ungültige Adresse (erwartet a.b.c.d): $2"
  echo "$2" | awk -F. '{ for (i = 1; i <= 4; i++) if ($i > 255) exit 1 }' || fehler "$1: Adresse außerhalb 0 bis 255: $2"
}
netz_pruefen() { # $1 = Name, $2 = a.b.c.d/n, $3 = kleinste erlaubte Präfixlänge
  echo "$2" | grep -Eq '^[0-9]{1,3}(\.[0-9]{1,3}){3}/[0-9]{1,2}$' || fehler "$1: ungültiges Netz (erwartet a.b.c.d/n): $2"
  ip_pruefen "$1" "${2%/*}"
  [ "${2#*/}" -le 32 ] || fehler "$1: Präfixlänge über 32: $2"
  [ "${2#*/}" -ge "$3" ] || fehler "$1: Netz zu groß ($2, kleinste erlaubte Präfixlänge /$3). Netze wie 0.0.0.0/0 öffnen alles."
}
ip_in_netz() { # $1 = Adresse, $2 = Netz
  awk -v ip="$1" -v netz="$2" 'function n(a,  p) { split(a, p, "."); return ((p[1] * 256 + p[2]) * 256 + p[3]) * 256 + p[4] }
    BEGIN { split(netz, s, "/"); w = 2 ^ (32 - s[2]); exit !(int(n(ip) / w) == int(n(s[1]) / w)) }'
}
netz_in_netz() { # $1 = innen, $2 = außen
  [ "${1#*/}" -ge "${2#*/}" ] && ip_in_netz "${1%/*}" "$2"
}
ip_gleich() { # $1, $2 = Adressen (als Zahl verglichen, 192.0.2.010 = 192.0.2.10)
  awk -v a="$1" -v b="$2" 'function n(x,  p) { split(x, p, "."); return ((p[1] * 256 + p[2]) * 256 + p[3]) * 256 + p[4] }
    BEGIN { exit !(n(a) == n(b)) }'
}
ip_ist_rand() { # $1 = Adresse, $2 = Netz. Wahr, wenn die Adresse die Netzadresse oder die Broadcast-Adresse des Netzes ist.
  awk -v ip="$1" -v netz="$2" 'function n(a,  p) { split(a, p, "."); return ((p[1] * 256 + p[2]) * 256 + p[3]) * 256 + p[4] }
    BEGIN { split(netz, s, "/"); w = 2 ^ (32 - s[2]); anfang = int(n(s[1]) / w) * w; exit !(n(ip) == anfang || n(ip) == anfang + w - 1) }'
}
if [ "$OPENMAIL_MODUS" = produktiv ]; then
  MIN=24
else
  MIN=1 # Dev: private Netze wie 10.0.0.0/8 sind erlaubt, nie aber /0
fi
[ -n "$ADMIN_NETZE" ] || fehler "ADMIN_NETZE darf nicht leer sein."
ANZAHL=0
for netz in $ADMIN_NETZE; do netz_pruefen ADMIN_NETZE "$netz" "$MIN"; ANZAHL=$((ANZAHL + 1)); done
[ "$ANZAHL" -ge 1 ] || fehler "ADMIN_NETZE enthält kein Netz. Ohne Netzangabe wäre der Verwalter nicht beschränkt."
netz_pruefen WERKZEUG_SUBNETZ "$WERKZEUG_SUBNETZ" 24
netz_pruefen WERKZEUG_BEREICH "$WERKZEUG_BEREICH" 24
ip_pruefen WERKZEUG_GATEWAY "$WERKZEUG_GATEWAY"
netz_pruefen WEITERLEITUNG_SUBNETZ "$WEITERLEITUNG_SUBNETZ" 24
ip_pruefen WEITERLEITUNG_GATEWAY "$WEITERLEITUNG_GATEWAY"
ip_pruefen WEITERLEITUNG_PROXY "$WEITERLEITUNG_PROXY"
ip_pruefen WEITERLEITUNG_STALWART "$WEITERLEITUNG_STALWART"
! ip_gleich "$WEITERLEITUNG_PROXY" "$WEITERLEITUNG_STALWART" || fehler "WEITERLEITUNG_PROXY und WEITERLEITUNG_STALWART sind gleich."
# Weiterleitungs-Netz in jedem Modus: Das Gateway ist die Adresse des Hosts. Wäre der Proxy das Gateway (oder Netz- oder Broadcast-Adresse),
# würde Stalwart dem Host oder keiner gültigen Adresse die Client-Adresse glauben. Abbruch vor jeder Änderung.
ip_in_netz "$WEITERLEITUNG_GATEWAY" "$WEITERLEITUNG_SUBNETZ" || fehler "WEITERLEITUNG_GATEWAY ($WEITERLEITUNG_GATEWAY) liegt nicht im WEITERLEITUNG_SUBNETZ ($WEITERLEITUNG_SUBNETZ)."
! ip_ist_rand "$WEITERLEITUNG_GATEWAY" "$WEITERLEITUNG_SUBNETZ" || fehler "WEITERLEITUNG_GATEWAY ($WEITERLEITUNG_GATEWAY) ist Netz- oder Broadcast-Adresse von $WEITERLEITUNG_SUBNETZ."
for paar in "WEITERLEITUNG_PROXY $WEITERLEITUNG_PROXY" "WEITERLEITUNG_STALWART $WEITERLEITUNG_STALWART"; do
  name="${paar% *}"
  wert="${paar#* }"
  ! ip_gleich "$wert" "$WEITERLEITUNG_GATEWAY" || fehler "$name ($wert) ist das Gateway des Weiterleitungs-Netzes (die Adresse des Hosts)."
  ! ip_ist_rand "$wert" "$WEITERLEITUNG_SUBNETZ" || fehler "$name ($wert) ist Netz- oder Broadcast-Adresse von $WEITERLEITUNG_SUBNETZ."
  ip_in_netz "$wert" "$WEITERLEITUNG_SUBNETZ" || fehler "$name ($wert) liegt nicht im WEITERLEITUNG_SUBNETZ ($WEITERLEITUNG_SUBNETZ)."
done
if [ "$OPENMAIL_MODUS" = produktiv ]; then
  netz_in_netz "$WERKZEUG_BEREICH" "$WERKZEUG_SUBNETZ" || fehler "WERKZEUG_BEREICH ($WERKZEUG_BEREICH) liegt nicht im WERKZEUG_SUBNETZ ($WERKZEUG_SUBNETZ)."
  ip_in_netz "$WERKZEUG_GATEWAY" "$WERKZEUG_SUBNETZ" || fehler "WERKZEUG_GATEWAY ($WERKZEUG_GATEWAY) liegt nicht im WERKZEUG_SUBNETZ ($WERKZEUG_SUBNETZ)."
  ! ip_in_netz "$WERKZEUG_GATEWAY" "$WERKZEUG_BEREICH" || fehler "WERKZEUG_GATEWAY ($WERKZEUG_GATEWAY, die Adresse des Hosts) liegt im WERKZEUG_BEREICH ($WERKZEUG_BEREICH)."
  for netz in $ADMIN_NETZE; do
    netz_in_netz "$netz" "$WERKZEUG_SUBNETZ" || fehler "ADMIN_NETZE ($netz) liegt nicht im WERKZEUG_SUBNETZ ($WERKZEUG_SUBNETZ). Der Verwalter darf nur aus dem Werkzeug-Netz kommen."
    ! ip_in_netz "$WERKZEUG_GATEWAY" "$netz" || fehler "ADMIN_NETZE ($netz) enthält das Gateway des Hosts ($WERKZEUG_GATEWAY)."
  done
  ! ip_in_netz "${WEITERLEITUNG_SUBNETZ%/*}" "$WERKZEUG_SUBNETZ" || fehler "WEITERLEITUNG_SUBNETZ und WERKZEUG_SUBNETZ überschneiden sich."
  ! ip_in_netz "${WERKZEUG_SUBNETZ%/*}" "$WEITERLEITUNG_SUBNETZ" || fehler "WERKZEUG_SUBNETZ und WEITERLEITUNG_SUBNETZ überschneiden sich."
fi

# Eine abgebrochene frühere Einrichtung (Begonnen-Marke ohne Fertig-Marke) enthält nur Einrichtungsdaten. Sie wird verworfen.
# Erst nach allen Prüfungen: Ungültige Eingaben brechen ab, ohne etwas zu löschen.
if [ -f "$BEGONNEN" ]; then
  echo "Abgebrochene Einrichtung gefunden. Daten werden verworfen und neu angelegt."
  find /var/lib/stalwart /etc/stalwart -mindepth 1 -delete
fi

# --- Konfiguration und Einmal-Zugang -------------------------------------
if [ ! -f "$CONF" ]; then
  echo '{"@type":"RocksDb","path":"/var/lib/stalwart/"}' > "$CONF"
fi
date -u +%Y-%m-%dT%H:%M:%SZ > "$BEGONNEN"
EINMAL=$(head -c 24 /dev/urandom | od -An -tx1 | tr -d ' \n')
printf 'Authorization: Basic %s\n' "$(printf 'admin:%s' "$EINMAL" | base64 -w0)" > "$KOPF"
chmod 600 "$KOPF"

echo "== Stalwart für die Einrichtung starten"
STALWART_RECOVERY_ADMIN="admin:$EINMAL" "$STALWART" --config "$CONF" > "$LOG" 2>&1 &
PID=$!
i=0
until curl -fsS -m 3 "$API/healthz/live" > /dev/null 2>&1; do
  i=$((i + 1))
  [ "$i" -le 90 ] || fehler "Stalwart antwortet nicht innerhalb von 90 s."
  kill -0 "$PID" 2>/dev/null || fehler "Stalwart wurde beendet."
  sleep 1
done

# JMAP-Aufruf. $1 = methodCalls als JSON. Antwort in $ANTWORT. Jeder Fehler in der Antwort bricht ab.
jmap() {
  printf '{"using":["urn:ietf:params:jmap:core","urn:stalwart:jmap"],"methodCalls":%s}' "$1" \
    | curl -sS -m 90 -H @"$KOPF" -H 'Content-Type: application/json' -d @- "$API/jmap/" > "$ANTWORT" \
    || fehler "JMAP-Aufruf fehlgeschlagen (Verbindung)."
  if grep -Eq '"(notCreated|notUpdated|notDestroyed)"|"error"|"type":"(invalid|forbidden|unknown)' "$ANTWORT"; then
    echo "Antwort des Servers:" >&2
    cat "$ANTWORT" >&2
    fehler "JMAP-Aufruf wurde abgelehnt."
  fi
}

# Wert nach einem Schlüssel aus der letzten Antwort: erste Id unter created.<erstellungs-id>
erstellte_id() { # $1 = Erstellungs-Id
  sed -n 's/.*"created":{[^}]*"'"$1"'":{"id":"\([^"]*\)".*/\1/p' "$ANTWORT" | head -n 1
}

echo "== Domain $MAIL_DOMAIN anlegen"
jmap '[["x:Domain/set",{"create":{"d":{"name":"'"$MAIL_DOMAIN"'"}}},"d"]]'
DOMAIN_ID=$(erstellte_id d)
[ -n "$DOMAIN_ID" ] || fehler "Domain-Id nicht gefunden."

# DKIM-Schlüssel stabil halten: Die Domain erzeugt beim Anlegen zwei Schlüssel (Ed25519 und RSA).
# Die automatische Rotation würde neue Selektoren nach 90 Tagen erzeugen, die im DNS fehlen (DNS ist von Hand).
echo "== DKIM-Schlüssel prüfen und Rotation abschalten"
# Die Schlüssel entstehen im Hintergrund kurz nach dem Anlegen der Domain.
i=0
while :; do
  jmap '[["x:DkimSignature/get",{"properties":["selector","stage"]},"k"]]'
  [ "$(grep -o '"stage":"active"' "$ANTWORT" | wc -l)" -ge 2 ] && break
  i=$((i + 1))
  [ "$i" -le 60 ] || fehler "Es gibt keine zwei aktiven DKIM-Schlüssel für die Domain."
  sleep 2
done
jmap '[["x:Domain/set",{"update":{"'"$DOMAIN_ID"'":{"dkimManagement":{"@type":"Manual"}}}},"m"]]'

echo "== Rechnername $MAIL_HOSTNAME setzen"
jmap '[["x:SystemSettings/set",{"update":{"singleton":{"defaultHostname":"'"$MAIL_HOSTNAME"'","defaultDomainId":"'"$DOMAIN_ID"'","mailExchangers":{"0":{"hostname":"'"$MAIL_HOSTNAME"'","priority":10}}}}},"s"]]'

konto_json() { # $1 = Name, $2 = Passwort, $3 = Rollen-JSON, $4 = erlaubte Netze als JSON-Inhalt (optional)
  printf '{"@type":"User","name":"%s","domainId":"%s","roles":%s,"credentials":{"0":{"@type":"Password","secret":"%s","allowedIps":{%s}}}}' \
    "$1" "$DOMAIN_ID" "$3" "$2" "${4:-}"
}

echo "== Konten anlegen"
KONTEN='"admin":'$(konto_json admin "$ADMIN_PASSWORD" '{"@type":"Admin"}' "$ADMIN_IPS")
KONTEN="$KONTEN"',"erst":'$(konto_json "$FIRST_USER" "$FIRST_USER_PASSWORD" '{"@type":"User"}')
n=0
for eintrag in $EXTRA_ACCOUNTS; do
  n=$((n + 1))
  KONTEN="$KONTEN"',"extra'$n'":'$(konto_json "${eintrag%%:*}" "${eintrag#*:}" '{"@type":"User"}')
done
jmap '[["x:Account/set",{"create":{'"$KONTEN"'}},"k"]]'

# Sperre nach Fehlversuchen: 20 fehlgeschlagene Anmeldungen je Stunde und Adresse sperren die Adresse (Standard wäre 100 je Tag).
echo "== Sperre nach Fehlversuchen verschärfen"
jmap '[["x:Security/set",{"update":{"singleton":{"authBanRate":{"count":20,"period":3600000}}}},"b"]]'

echo "== Listener einschränken (Ziel: nur SMTP 25 und HTTP 8080 intern)"
jmap '[["x:NetworkListener/get",{"properties":["name"]},"l"]]'
# Übrig bleiben smtp (25) und http (8080, nur im internen Docker-Netz hinter dem Proxy). https (443) macht der Proxy.
ABSCHALTEN="submissions imaps pop3s sieve imap pop3 submission https"
IDS=""
for name in $ABSCHALTEN; do
  id=$(grep -o '"name":"'"$name"'","id":"[a-z0-9]*"' "$ANTWORT" | sed 's/.*"id":"\([^"]*\)"/\1/' | head -n 1 || true)
  [ -z "$id" ] || IDS="$IDS${IDS:+,}\"$id\""
done
HTTP_ID=$(grep -o '"name":"http","id":"[a-z0-9]*"' "$ANTWORT" | sed 's/.*"id":"\([^"]*\)"/\1/' | head -n 1 || true)
[ -n "$HTTP_ID" ] || fehler "Listener http nicht gefunden."
[ -z "$IDS" ] || jmap '[["x:NetworkListener/set",{"destroy":['"$IDS"']},"l"]]'

# Client-Adresse: Der Proxy sendet das PROXY-Protokoll (v2) und trägt darin die echte Adresse des Clients ein.
# Stalwart wertet das nur von WEITERLEITUNG_PROXY aus (genau diese eine Adresse). Von jeder anderen Adresse wird ein PROXY-Kopf abgelehnt (HTTP 400),
# und X-Forwarded-For zählt nie (clientIpSource bleibt peer). Wer stalwart:8080 direkt erreicht, kann die Adresse nicht setzen.
echo "== Client-Adresse nur vom Proxy ($WEITERLEITUNG_PROXY) per PROXY-Protokoll übernehmen"
jmap '[["x:NetworkListener/set",{"update":{"'"$HTTP_ID"'":{"overrideProxyTrustedNetworks":{"'"$WEITERLEITUNG_PROXY"'/32":true}}}},"p"]]'

# Die Web-Oberfläche von Stalwart lädt beim Betrieb Programmcode von GitHub nach (nicht gepinnt). Sie bleibt aus.
# Verwaltung läuft über scripts/konto.sh und die JMAP-Schnittstelle. Clients nutzen JMAP.
echo "== Web-Oberfläche abschalten (kein Nachladen von Code zur Laufzeit)"
jmap '[["x:Application/get",{"properties":["description"]},"a"]]'
APPS=$(grep -o '"id":"[a-z0-9]*"' "$ANTWORT" | sed 's/"id":"\([^"]*\)"/\1/')
for id in $APPS; do
  jmap '[["x:Application/set",{"update":{"'"$id"'":{"enable":false}}},"a"]]'
done

echo "== Einrichtung beenden"
kill -TERM "$PID"
wait "$PID" 2>/dev/null || true
PID=""
date -u +%Y-%m-%dT%H:%M:%SZ > "$MARKE"
rm -f "$BEGONNEN"
echo "Fertig. Domain $MAIL_DOMAIN, Rechnername $MAIL_HOSTNAME, Modus $OPENMAIL_MODUS, TLS $TLS_MODE."
