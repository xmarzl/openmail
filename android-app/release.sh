#!/bin/sh
# Baut eine signierte Release-APK mit Prüfsumme für ein GitHub-Release.
# Aufruf: ./release.sh <versionName> [versionCode] [--privat]     Beispiel: ./release.sh 0.2.0
# Standard: neutrale APK ohne vorbelegte Serveradressen. Nur diese gehört in ein öffentliches GitHub-Release.
# --privat: nimmt die Vorgaben aus ~/.config/openmail/android-defaults.properties (eigener Server). Nie veröffentlichen.
# Der Signierschlüssel liegt außerhalb des Repos: ~/.config/openmail/android-release.env
# Ergebnis in dist/: openmail-android-<version>.apk und .apk.sha256 (beides zum Release hochladen).
set -eu
cd "$(dirname "$0")"
PRIVAT=0; ARGS=""
for a in "$@"; do case "$a" in --privat) PRIVAT=1;; *) ARGS="$ARGS $a";; esac; done
# shellcheck disable=SC2086
set -- $ARGS
[ $# -ge 1 ] || { echo "Aufruf: ./release.sh <versionName> [versionCode] [--privat]"; exit 2; }
VER="$1"
case "$VER" in *[!0-9.]*|"") echo "Versionsname nur Ziffern und Punkte, zum Beispiel 0.2.0"; exit 2;; esac
if [ $# -ge 2 ]; then CODE="$2"; else
  CODE=$(echo "$VER" | awk -F. '{printf "%d", $1*10000 + $2*100 + $3}')
fi
ENV_FILE="${OPENMAIL_ENV_FILE:-$HOME/.config/openmail/android-release.env}"
[ -f "$ENV_FILE" ] || { echo "Signierschlüssel fehlt: $ENV_FILE"; exit 1; }
# shellcheck disable=SC1090
. "$ENV_FILE"
: "${JAVA_HOME:=/opt/homebrew/opt/openjdk@21}"; export JAVA_HOME
if [ "$PRIVAT" = 1 ]; then
  DEFAULTS=""; SUFFIX="-privat"
else
  # Leere Werte übersteuern die lokale Datei: keine Adresse im Build.
  DEFAULTS="-PdefaultMailUrl= -PdefaultIssuerUrl= -PdefaultClientId="; SUFFIX=""
fi
# shellcheck disable=SC2086
./gradlew --no-daemon clean assembleRelease testDebugUnitTest -PversionName="$VER" -PversionCode="$CODE" $DEFAULTS
SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
APKSIGNER=$(ls "$SDK"/build-tools/*/apksigner | sort | tail -1)
OUT="dist/openmail-android-$VER$SUFFIX.apk"
mkdir -p dist
cp app/build/outputs/apk/release/app-release.apk "$OUT"
"$APKSIGNER" verify --print-certs "$OUT" | grep -E "Signer #1 certificate SHA-256" || true
( cd dist && shasum -a 256 "openmail-android-$VER$SUFFIX.apk" > "openmail-android-$VER$SUFFIX.apk.sha256" )
echo "Fertig:"; ls -l dist | grep "$VER$SUFFIX"
[ "$PRIVAT" = 1 ] && echo "ACHTUNG: --privat enthält Serveradressen. Nicht veröffentlichen."
echo "Versionscode: $CODE"
