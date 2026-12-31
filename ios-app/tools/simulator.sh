#!/bin/bash
# Nennt die Kennung (UDID) eines verfügbaren iPhone-Simulators mit der neuesten iOS-Version.
# Rät keinen Gerätenamen, sondern liest die Liste von `simctl`.
set -euo pipefail
xcrun simctl list devices available -j | python3 -c '
import json, re, sys
devices = json.load(sys.stdin)["devices"]
best = None
for runtime, items in devices.items():
    m = re.search(r"SimRuntime\.iOS-(\d+)-(\d+)", runtime)
    if not m:
        continue
    version = (int(m.group(1)), int(m.group(2)))
    for d in items:
        if not d.get("isAvailable", True) or not d["name"].startswith("iPhone"):
            continue
        # Ein gewöhnliches iPhone vor Sondergrößen.
        plain = 0 if re.search(r"(Pro|Max|Plus|SE|mini|Air|e$)", d["name"]) else 1
        key = (version, plain, d["name"])
        if best is None or key > best[0]:
            best = (key, d["udid"], d["name"], runtime)
if best is None:
    sys.exit("Kein iPhone-Simulator verfügbar")
print(best[1])
print(best[2], best[3], file=sys.stderr)
'
