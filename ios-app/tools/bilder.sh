#!/bin/bash
# Bildschirmfotos der wichtigsten Ansichten im Simulator. Die App läuft im Demo-Modus:
# eingebauter Schein-Server, nur Testdaten (example.test), kein Netz, kein Schlüsselbund.
# Aufruf: tools/bilder.sh <Simulator-UDID> <Pfad zu OpenMail.app> <Zielordner>
set -euo pipefail
UDID="$1"
APP="$2"
OUT="$3"
ID="de.openmail.ios"
mkdir -p "$OUT"

xcrun simctl bootstatus "$UDID" -b
xcrun simctl install "$UDID" "$APP"
xcrun simctl status_bar "$UDID" override --time "09:41" --batteryState charged --batteryLevel 100 --cellularBars 4 --wifiBars 3 || true

foto() {
  local name="$1" screen="$2" wait="${3:-5}"
  xcrun simctl terminate "$UDID" "$ID" >/dev/null 2>&1 || true
  xcrun simctl launch "$UDID" "$ID" -demo -demoScreen "$screen" >/dev/null
  sleep "$wait"
  xcrun simctl io "$UDID" screenshot "$OUT/$name.png" >/dev/null 2>&1
  # Läuft die App nach dem Bild nicht mehr, ist sie abgestürzt: Das Bild zeigt dann nicht die App.
  local running
  running="$(xcrun simctl spawn "$UDID" launchctl list 2>/dev/null || true)"
  if [[ "$running" == *"$ID"* ]]; then
    echo "Bild: $name"
  else
    echo "FEHLER: App läuft nach '$screen' nicht mehr (Bild $name)"
    FEHLER=$((FEHLER + 1))
  fi
}
FEHLER=0

xcrun simctl ui "$UDID" appearance light
foto 01-anmeldung anmeldung 12
foto 02-code code
foto 03-posteingang start
foto 04-menue menue
foto 05-konten konten
foto 06-auswahl auswahl
foto 07-lesen-html lesen-html 7
foto 08-lesen-text lesen-text
foto 09-lesen-zitat lesen-zitat
foto 10-link link 7
foto 11-anhang lesen-anhang
foto 12-schreiben schreiben 6
foto 16-neue-nachricht neu
foto 13-neue-nachrichten neue
foto 14-einstellungen einstellungen
foto 15-geloescht geloescht
foto 17-selbsttest-schluesselbund schluesselbund

xcrun simctl ui "$UDID" appearance dark
foto 20-dunkel-posteingang start 6
foto 21-dunkel-lesen-html lesen-html 7
foto 22-dunkel-lesen-text lesen-text

xcrun simctl ui "$UDID" appearance light
xcrun simctl terminate "$UDID" "$ID" >/dev/null 2>&1 || true
ls -la "$OUT"

if [ "$FEHLER" -gt 0 ]; then
  # Absturzberichte des Simulators: nur Art des Fehlers und die obersten Aufrufe. Die App läuft im Demo-Modus mit Testdaten.
  for f in "$HOME"/Library/Logs/DiagnosticReports/OpenMail*.ips; do
    [ -f "$f" ] || continue
    echo "--- $f"
    python3 - "$f" <<'PY'
import json, sys
text = open(sys.argv[1]).read()
head, _, body = text.partition("\n")
try:
    data = json.loads(body)
except Exception:
    print(text[:3000]); sys.exit(0)
print(data.get("exception"), data.get("termination"))
print(json.dumps(data.get("asi"), ensure_ascii=False)[:2000])
images = data.get("usedImages", [])
for t in data.get("threads", []):
    if t.get("triggered"):
        for fr in t.get("frames", [])[:40]:
            img = images[fr["imageIndex"]].get("name") if fr.get("imageIndex", -1) < len(images) else "?"
            print("  ", img, fr.get("symbol"), fr.get("sourceFile", ""), fr.get("sourceLine", ""))
PY
  done
  echo "$FEHLER Ansicht(en) mit Absturz"
  exit 1
fi
