"""Hilfsfunktionen für den Prüfaufbau: HTTP, JMAP, OAuth, Docker, Ergebnisprotokoll.
Nur Python-Standardbibliothek. Passwörter kommen aus der Umgebung (lauf.sh)."""
import base64
import hashlib
import hmac
import struct
import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

HTTP_PORT = int(os.environ.get("PA_HTTP_PORT", "18480"))
SMTP_PORT = int(os.environ.get("PA_SMTP_PORT", "18425"))
BASIS = f"http://127.0.0.1:{HTTP_PORT}"
DOMAIN = "example.test"
SCOPE = "urn:ietf:params:oauth:scope:mail"
DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"
CORE = "urn:ietf:params:jmap:core"
USING_ADMIN = [CORE, "urn:stalwart:jmap"]
USING_MAIL = [CORE, "urn:ietf:params:jmap:mail", "urn:ietf:params:jmap:submission"]

# Keine Proxys für Loopback, auch wenn die Umgebung welche setzt.
_OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))


def passwort(konto):
    return os.environ["PA_%s_PW" % konto.upper()]


def adresse(konto):
    return f"{konto}@{DOMAIN}"


def http(methode, url, form=None, daten=None, basic=None, bearer=None, timeout=20):
    """Gibt (Status, Inhalt) zurück. Inhalt ist JSON, sonst Rohbytes oder None."""
    kopf = {}
    body = None
    if form is not None:
        body = urllib.parse.urlencode(form).encode()
        kopf["Content-Type"] = "application/x-www-form-urlencoded"
    elif daten is not None:
        body = json.dumps(daten).encode()
        kopf["Content-Type"] = "application/json"
    if basic:
        kopf["Authorization"] = "Basic " + base64.b64encode(("%s:%s" % basic).encode()).decode()
    if bearer:
        kopf["Authorization"] = "Bearer " + bearer
    anfrage = urllib.request.Request(url, data=body, headers=kopf, method=methode)
    try:
        with _OPENER.open(anfrage, timeout=timeout) as r:
            status, roh = r.status, r.read()
    except urllib.error.HTTPError as e:
        status, roh = e.code, e.read()
    if not roh:
        return status, None
    try:
        return status, json.loads(roh)
    except ValueError:
        return status, roh


def admin():
    return {"basic": ("admin", passwort("admin"))}


def jmap(auth, aufrufe, using=USING_MAIL):
    """Ein JMAP-Request. Gibt die Antwort-Argumente je Aufruf zurück. Fehlerantworten lösen AssertionError aus."""
    status, body = http("POST", BASIS + "/jmap/", daten={"using": using, "methodCalls": aufrufe}, **auth)
    if status != 200 or not isinstance(body, dict):
        raise AssertionError("JMAP-Request: HTTP %s %r" % (status, body))
    ergebnis = []
    for name, args, _ in body["methodResponses"]:
        if name == "error":
            raise AssertionError("JMAP-Fehler: %r" % (args,))
        ergebnis.append(args)
    return ergebnis


def session_status(auth):
    return http("GET", BASIS + "/jmap/session", **auth)


def api_status(auth):
    """HTTP-Status eines echten JMAP-API-Aufrufs (Mailbox/get). 200 = Anmeldung gilt, 401 = abgelehnt.
    Die Session-Adresse ist ohne Anmeldung lesbar und taugt deshalb nicht als Prüfung."""
    status, _ = http("POST", BASIS + "/jmap/", daten={"using": USING_MAIL, "methodCalls": [["Mailbox/get", {}, "m"]]},
                     **auth)
    return status


def client_registrieren(name):
    status, body = http("POST", BASIS + "/auth/register", daten={
        "client_name": name,
        "redirect_uris": ["http://127.0.0.1/callback"],
        "token_endpoint_auth_method": "none",
        "grant_types": ["authorization_code", "refresh_token", DEVICE_GRANT],
        "response_types": ["code"],
        "scope": SCOPE,
    })
    assert status == 201, (status, body)
    return body["client_id"]


def geraet_anmelden(client_id, konto, geheimnis=None, mfa=None):
    """OAuth Device Flow ohne Browser. Die Freigabe der Seite /device läuft über POST /api/auth.
    Gibt (Ergebnistyp, Tokens) zurück. Tokens nur bei 'verified'."""
    status, d = http("POST", BASIS + "/auth/device", form={"client_id": client_id, "scope": SCOPE})
    assert status == 200, (status, d)
    anfrage = {
        "type": "authDevice",
        "accountName": adresse(konto),
        "accountSecret": geheimnis if geheimnis is not None else passwort(konto),
        "code": d["user_code"],
        "consent": True,
    }
    if mfa:
        anfrage["mfaToken"] = mfa
    status, a = http("POST", BASIS + "/api/auth", daten=anfrage)
    assert status == 200 and isinstance(a, dict), (status, a)
    if a.get("type") != "verified":
        return a.get("type"), None
    status, t = http("POST", BASIS + "/auth/token", form={
        "grant_type": DEVICE_GRANT, "device_code": d["device_code"], "client_id": client_id})
    assert status == 200 and "access_token" in t, (status, t)
    return "verified", t


def refresh(client_id, refresh_token):
    return http("POST", BASIS + "/auth/token", form={
        "grant_type": "refresh_token", "refresh_token": refresh_token, "client_id": client_id})


def widerrufen(client_id, token):
    return http("POST", BASIS + "/auth/revoke", form={"token": token, "client_id": client_id})


def totp(geheimnis_b32, jetzt=None):
    """TOTP-Code nach RFC 6238 (SHA1, 30 s, 6 Stellen) mit hmac der Standardbibliothek. Nur Testwerkzeug,
    damit der Test einen gültigen Code für das Testkonto erzeugen kann."""
    zaehler = int((time.time() if jetzt is None else jetzt) // 30)
    h = hmac.new(base64.b32decode(geheimnis_b32), struct.pack(">Q", zaehler), hashlib.sha1).digest()
    o = h[-1] & 0x0F
    return "%06d" % ((struct.unpack(">I", h[o:o + 4])[0] & 0x7FFFFFFF) % 1000000)


def warten_bis(bedingung, grenze_s, schritt_s=5):
    """Prüft sofort, dann alle schritt_s. Gibt Sekunden bis zum Eintritt zurück oder None."""
    start = time.monotonic()
    while True:
        if bedingung():
            return round(time.monotonic() - start, 1)
        if time.monotonic() - start >= grenze_s:
            return None
        time.sleep(schritt_s)


# --- Docker ---------------------------------------------------------------

def compose(*args, timeout=90):
    kommando = ["docker", "compose", "-f", os.environ["PA_COMPOSE_FILE"], "-p", os.environ["PA_PROJEKT"],
                "--profile", "*"] + list(args)
    return subprocess.run(kommando, capture_output=True, text=True, timeout=timeout)


def im_container(*argv):
    return compose("exec", "-T", "stalwart", *argv)


def aus_netz_geschlossen(ports):
    """Verbindet aus einem zweiten Container im selben Docker-Netz zu stalwart:<port>.
    Gibt {port: 'geschlossen' | 'offen'} zurück. curl-Exit 7 = Verbindung abgelehnt."""
    skript = ('for p in %s; do curl -s --connect-timeout 3 -m 4 -o /dev/null telnet://stalwart:$p; '
              'echo "$p $?"; done') % " ".join(str(p) for p in ports)
    r = compose("run", "--rm", "-T", "--no-deps", "probe", "-c", skript, timeout=120)
    ergebnis = {}
    for zeile in r.stdout.splitlines():
        teile = zeile.split()
        if len(teile) == 2 and teile[0].isdigit():
            ergebnis[int(teile[0])] = "geschlossen" if teile[1] == "7" else "offen"
    return ergebnis


# --- Ergebnisprotokoll ----------------------------------------------------

def ergebnis(punkt, status, messwert, befehl):
    """status: 'bestanden' | 'nicht bestanden' | 'nicht prüfbar'. Wird in PA_ERGEBNIS angehängt."""
    zeile = {"punkt": punkt, "status": status, "messwert": messwert, "befehl": befehl}
    print("ERGEBNIS %s: %s | %s" % (punkt, status, messwert))
    with open(os.environ["PA_ERGEBNIS"], "a", encoding="utf-8") as f:
        f.write(json.dumps(zeile, ensure_ascii=False) + "\n")


def zeigen():
    pfad = os.environ["PA_ERGEBNIS"]
    if not os.path.exists(pfad):
        print("keine Ergebnisse")
        return
    for zeile in open(pfad, encoding="utf-8"):
        z = json.loads(zeile)
        print("%s: %s | %s" % (z["punkt"], z["status"], z["messwert"]))


if __name__ == "__main__" and sys.argv[1:] == ["zeigen"]:
    zeigen()
