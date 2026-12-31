"""Startet die Bridge für die Bridge-Tests: Hintergrundprozess, Ablage im Arbeitsspeicher (nie Schlüsselbund),
eigener Datenordner je Lauf, Device Flow ohne Browser über /api/auth bestätigt."""
import os
import queue
import subprocess
import tempfile
import threading
import time

import hilfe

BIN = os.environ.get("PA_BRIDGE_BIN", "")
IMAP_PORT = int(os.environ.get("PA_BRIDGE_IMAP_PORT", "18143"))
SMTP_PORT = int(os.environ.get("PA_BRIDGE_SMTP_PORT", "18125"))


def geraet_bestaetigen(user_code, konto):
    """Gibt den Code der Bridge frei wie die Seite /device (interne Schnittstelle, an v1.2.3 gebunden)."""
    status, a = hilfe.http("POST", hilfe.BASIS + "/api/auth", daten={
        "type": "authDevice", "accountName": hilfe.adresse(konto), "accountSecret": hilfe.passwort(konto),
        "code": user_code, "consent": True})
    assert status == 200 and isinstance(a, dict) and a.get("type") == "verified", (status, a)


def bridge_beenden(p):
    if p.poll() is None:
        p.terminate()
        try:
            p.wait(10)
        except subprocess.TimeoutExpired:
            p.kill()
            p.wait(10)


def bridge_starten(cls, geraet, konto="alice"):
    """Startet die Bridge und meldet sie als `konto` an. Setzt cls.prozess, cls.passwort, cls.datenordner."""
    assert BIN and os.path.exists(BIN), "PA_BRIDGE_BIN fehlt (Aufruf über make test-bridge)"
    ordner = tempfile.TemporaryDirectory(prefix="mailbridge-test-")
    cls.addClassCleanup(ordner.cleanup)
    p = subprocess.Popen([BIN, "starten", "--server", hilfe.BASIS, "--erlaube-http", "--ablage", "speicher",
                          "--kein-browser", "--datenordner", ordner.name, "--geraet", geraet,
                          "--imap-port", str(IMAP_PORT), "--smtp-port", str(SMTP_PORT)],
                         stdout=subprocess.PIPE, text=True)
    cls.addClassCleanup(bridge_beenden, p)
    with open(os.environ["PA_BRIDGE_PID"], "w") as f:
        f.write(str(p.pid))
    zeilen = queue.Queue()
    threading.Thread(target=lambda: [zeilen.put(z) for z in p.stdout], daemon=True).start()
    ende = time.monotonic() + 90
    cls.passwort = None
    while True:
        rest = ende - time.monotonic()
        assert rest > 0 and p.poll() is None, "Bridge nicht bereit (Exit %s)" % p.poll()
        try:
            z = zeilen.get(timeout=rest).strip()
        except queue.Empty:
            continue
        if z.startswith("Code: "):
            geraet_bestaetigen(z.split(": ", 1)[1], konto)
        elif z.startswith("Lokales Passwort"):
            cls.passwort = z.rsplit(": ", 1)[1]  # nur im Speicher dieses Tests
        elif z == "Bereit":
            break
    assert cls.passwort, "Bridge hat kein lokales Passwort angezeigt"
    cls.prozess = p
    cls.datenordner = ordner.name
