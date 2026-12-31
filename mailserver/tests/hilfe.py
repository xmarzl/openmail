"""Hilfsfunktionen für die Mailserver-Tests: HTTPS, JMAP, OAuth, Docker, Ergebnisprotokoll.
Nur Python-Standardbibliothek. Passwörter kommen aus der Umgebung (lauf.sh), nie aus Dateien."""
import base64
import json
import os
import re
import ssl
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

HTTPS_PORT = int(os.environ.get("OM_HTTPS_PORT", "18443"))
SMTP_PORT = int(os.environ.get("OM_SMTP_PORT", "18425"))
BASIS = f"https://127.0.0.1:{HTTPS_PORT}"  # Reverse Proxy (nur Bearer und OAuth, HTTP Basic lehnt er immer ab)
# Stalwart direkt, nur im Test auf 127.0.0.1 veröffentlicht (tests/compose.test.yml). HTTP Basic normaler Konten geht hierher.
DIREKT = "http://127.0.0.1:%d" % int(os.environ.get("OM_DIREKT_PORT", "18090"))
# Aufrufe aus dem Werkzeug-Netz (curl im Container "zertifikat"). Nur von dort darf sich der Verwalter anmelden.
WERKZEUG = "werkzeug://stalwart"
DOMAIN = os.environ.get("MAIL_DOMAIN", "example.test")
SCOPE = "urn:ietf:params:oauth:scope:mail"
DEVICE_GRANT = "urn:ietf:params:oauth:grant-type:device_code"
CORE = "urn:ietf:params:jmap:core"
USING_ADMIN = [CORE, "urn:stalwart:jmap"]
USING_MAIL = [CORE, "urn:ietf:params:jmap:mail", "urn:ietf:params:jmap:submission"]
MS_DIR = os.environ.get("OM_MAILSERVER_DIR", os.path.abspath(os.path.join(os.path.dirname(__file__), "..")))

# Selbstsigniertes Test-Zertifikat: keine Prüfung. Keine Proxys für Loopback.
_KONTEXT = ssl.create_default_context()
_KONTEXT.check_hostname = False
_KONTEXT.verify_mode = ssl.CERT_NONE
_OPENER_HTTPS = urllib.request.build_opener(urllib.request.ProxyHandler({}), urllib.request.HTTPSHandler(context=_KONTEXT))

PASSWOERTER = {
    "admin": "ADMIN_PASSWORD",
    "alice": "FIRST_USER_PASSWORD",
    "bob": "BOB_PASSWORD",
}


def passwort(konto):
    return os.environ[PASSWOERTER[konto]]


def adresse(konto):
    return f"{konto}@{DOMAIN}"


def http_im_werkzeug_netz(methode, pfad, form=None, daten=None, basic=None, bearer=None, kopf=None, timeout=60):
    """Führt die Anfrage per curl im Container `zertifikat` aus (Werkzeug-Netz, direkt an stalwart:8080). Gibt (Status, Inhalt) zurück."""
    teile = ["curl", "-s", "-m", "30", "-X", methode]
    if basic:
        teile += ["-u", "%s:%s" % basic]
    if bearer:
        teile += ["-H", "Authorization: Bearer " + bearer]
    for k, v in (kopf or {}).items():
        teile += ["-H", "%s: %s" % (k, v)]
    if form is not None:
        teile += ["-d", urllib.parse.urlencode(form)]
    elif daten is not None:
        teile += ["-H", "Content-Type: application/json", "-d", json.dumps(daten)]
    teile += ["-w", "\nSTATUS=%{http_code}", "http://stalwart:8080" + pfad]
    r = compose("exec", "-T", "zertifikat", *teile, timeout=timeout)
    ausgabe = r.stdout
    roh, _, status = ausgabe.rpartition("\nSTATUS=")
    status = int(status.strip() or 0)
    if not roh.strip():
        return status, None
    try:
        return status, json.loads(roh)
    except ValueError:
        return status, roh.encode()


def http(methode, url, form=None, daten=None, basic=None, bearer=None, timeout=30, opener=None):
    """Gibt (Status, Inhalt) zurück. Inhalt ist JSON, sonst Rohbytes oder None.
    Weiterleitung für den Test-Stack: Der Verwalter (admin@...) und alles unter WERKZEUG laufen im Werkzeug-Netz. HTTP Basic normaler Konten
    an die Proxy-Adresse geht direkt an Stalwart (der Proxy lehnt Basic immer ab, das prüfen die Tests mit extern_curl)."""
    if url.startswith(WERKZEUG):
        return http_im_werkzeug_netz(methode, url[len(WERKZEUG):], form, daten, basic, bearer, timeout=timeout)
    if basic and url.startswith(BASIS):
        if basic[0].startswith("admin@"):
            return http_im_werkzeug_netz(methode, url[len(BASIS):], form, daten, basic, bearer, timeout=timeout)
        url = DIREKT + url[len(BASIS):]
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
        with (opener or _OPENER_HTTPS).open(anfrage, timeout=timeout) as r:
            status, roh = r.status, r.read()
    except urllib.error.HTTPError as e:
        status, roh = e.code, e.read()
    if not roh:
        return status, None
    try:
        return status, json.loads(roh)
    except ValueError:
        return status, roh


def auth(konto):
    return {"basic": (adresse(konto), passwort(konto))}


def jmap(zugang, aufrufe, using=USING_MAIL, basis=None):
    """Ein JMAP-Request. Gibt die Antwort-Argumente je Aufruf zurück. Fehlerantworten lösen AssertionError aus."""
    status, body = http("POST", (basis or BASIS) + "/jmap/", daten={"using": using, "methodCalls": aufrufe}, **zugang)
    if status != 200 or not isinstance(body, dict):
        raise AssertionError("JMAP-Request: HTTP %s %r" % (status, body))
    ergebnis = []
    for name, args, _ in body["methodResponses"]:
        if name == "error":
            raise AssertionError("JMAP-Fehler: %r" % (args,))
        ergebnis.append(args)
    return ergebnis


def session_status(zugang, basis=None):
    return http("GET", (basis or BASIS) + "/jmap/session", **zugang)


def api_status(zugang, basis=None):
    """HTTP-Status eines echten JMAP-API-Aufrufs (Mailbox/get). 200 = Anmeldung gilt, 401 = abgelehnt."""
    status, _ = http("POST", (basis or BASIS) + "/jmap/",
                     daten={"using": USING_MAIL, "methodCalls": [["Mailbox/get", {}, "m"]]}, **zugang)
    return status


def client_registrieren(name, basis=None):
    status, body = http("POST", (basis or BASIS) + "/auth/register", daten={
        "client_name": name,
        "redirect_uris": ["http://127.0.0.1/callback"],
        "token_endpoint_auth_method": "none",
        "grant_types": ["authorization_code", "refresh_token", DEVICE_GRANT],
        "response_types": ["code"],
        "scope": SCOPE,
    })
    assert status == 201, (status, body)
    return body["client_id"]


def geraet_anmelden(client_id, konto, geheimnis=None, basis=None):
    """OAuth Device Flow ohne Browser. Die Freigabe der Seite /device läuft über POST /api/auth.
    Gibt (Ergebnistyp, Tokens) zurück. Tokens nur bei 'verified'."""
    basis = basis or BASIS
    status, d = http("POST", basis + "/auth/device", form={"client_id": client_id, "scope": SCOPE})
    assert status == 200, (status, d)
    status, a = http("POST", basis + "/api/auth", daten={
        "type": "authDevice",
        "accountName": adresse(konto),
        "accountSecret": geheimnis if geheimnis is not None else passwort(konto),
        "code": d["user_code"],
        "consent": True,
    })
    assert status == 200 and isinstance(a, dict), (status, a)
    if a.get("type") != "verified":
        return a.get("type"), None
    status, t = http("POST", basis + "/auth/token", form={
        "grant_type": DEVICE_GRANT, "device_code": d["device_code"], "client_id": client_id})
    assert status == 200 and "access_token" in t, (status, t)
    return "verified", t


def refresh(client_id, refresh_token, basis=None):
    return http("POST", (basis or BASIS) + "/auth/token", form={
        "grant_type": "refresh_token", "refresh_token": refresh_token, "client_id": client_id})


def widerrufen(client_id, token, basis=None):
    return http("POST", (basis or BASIS) + "/auth/revoke", form={"token": token, "client_id": client_id})


def warten_bis(bedingung, grenze_s, schritt_s=2):
    """Prüft sofort, dann alle schritt_s. Gibt Sekunden bis zum Eintritt zurück oder None."""
    start = time.monotonic()
    while True:
        try:
            if bedingung():
                return round(time.monotonic() - start, 1)
        except (OSError, AssertionError, urllib.error.URLError):
            pass
        if time.monotonic() - start >= grenze_s:
            return None
        time.sleep(schritt_s)


# --- Docker ---------------------------------------------------------------

def compose_nur_vorlage(*args, env=None, timeout=120):
    """docker compose mit nur der echten docker-compose.yml (ohne Test-Zusätze)."""
    env = dict(os.environ if env is None else env)
    env["COMPOSE_FILE"] = os.path.join(MS_DIR, "docker-compose.yml")
    return subprocess.run(["docker", "compose"] + list(args), capture_output=True, text=True, timeout=timeout, env=env)


def compose(*args, timeout=180, env=None):
    """docker compose mit Projekt und Dateien aus der Umgebung (lauf.sh). Gibt CompletedProcess zurück."""
    profile = ["--profile", "*"] if args and args[0] in ("down", "ps", "logs") else []
    return subprocess.run(["docker", "compose"] + profile + list(args), capture_output=True, text=True,
                          timeout=timeout, env=env)


def im_container(dienst, *argv):
    return compose("exec", "-T", dienst, *argv)


def skript(name, *args, env=None, timeout=600):
    """Ruft ein Wrapper-Skript aus scripts/ auf (backup.sh, restore.sh, dns.sh)."""
    return subprocess.run(["sh", os.path.join(MS_DIR, "scripts", name), *args], capture_output=True, text=True,
                          timeout=timeout, env=env)


def aus_netz_offen(ports, ziel="stalwart"):
    """Verbindet aus einem zweiten Container im selben Docker-Netz zu <ziel>:<port> (bash /dev/tcp).
    Gibt {port: True (offen) | False (geschlossen)} zurück."""
    befehl = ('for p in %s; do if timeout 4 bash -c "exec 3<>/dev/tcp/%s/$p" 2>/dev/null; then echo "$p offen"; '
              'else echo "$p zu"; fi; done') % (" ".join(str(p) for p in ports), ziel)
    r = compose("run", "--rm", "-T", "--no-deps", "probe", "-c", befehl, timeout=240)
    ergebnis = {}
    for zeile in r.stdout.splitlines():
        teile = zeile.split()
        if len(teile) == 2 and teile[0].isdigit():
            ergebnis[int(teile[0])] = teile[1] == "offen"
    return ergebnis


def von_extern(befehl, timeout=300):
    """Führt einen sh-Befehl in einem Container aus, der aus Sicht des Servers im Internet steht (Adresse 203.0.113.x).
    Der Server heißt dort `stalwart`. Gibt (Exit-Code, Ausgabe) zurück."""
    r = compose("run", "--rm", "-T", "--no-deps", "probe-extern", "-c", befehl, timeout=timeout)
    return r.returncode, r.stdout + r.stderr


def extern_status(konto, passwort_, pfad="/jmap/session"):
    """HTTP-Status einer Anfrage mit HTTP Basic von außen (aus dem Internet-Netz)."""
    return extern_curl("-u '%s:%s' %s" % (adresse(konto), passwort_, pfad))


def extern_curl(argumente_und_pfad, timeout=300):
    """HTTP-Status einer Anfrage von außen an https://mail.example.test (Name wird auf den Proxy aufgelöst, damit SNI und Host stimmen).
    argumente_und_pfad: curl-Argumente, zuletzt der Pfad (beginnt mit /)."""
    *args, pfad = argumente_und_pfad.rsplit(" ", 1)
    befehl = ("P=$(getent hosts proxy | cut -d' ' -f1); curl -sk -m 15 --resolve mail.example.test:443:$P %s -o /dev/null "
              "-w 'STATUS=%%{http_code}' https://mail.example.test%s") % (" ".join(args), pfad)
    return status_aus(von_extern(befehl, timeout)[1])


def status_aus(ausgabe):
    """Liest den Wert hinter STATUS= aus der Ausgabe (Compose schreibt eigene Zeilen dazu)."""
    treffer = re.findall(r"STATUS=(\d{3})", ausgabe)
    return treffer[-1] if treffer else "keine Antwort"


def extern_device_flow(konto, passwort_, gefaelscht=""):
    """OAuth Device Flow von außen. Gibt (Antwort von /api/auth, Access-Token oder None) zurück.
    gefaelscht: Adresse, die als X-Forwarded-For, Forwarded, X-Real-IP und X-Client-IP mitgeschickt wird."""
    _, ausgabe = von_extern("sh /extern/device-flow.sh '%s' '%s' '%s'" % (adresse(konto), passwort_, gefaelscht))
    antwort = next((z[5:] for z in ausgabe.splitlines() if z.startswith("AUTH=")), "")
    token = next((z[6:] for z in ausgabe.splitlines() if z.startswith("TOKEN=") and len(z) > 6), None)
    return antwort, token


# --- Ergebnisprotokoll ----------------------------------------------------

def ergebnis(punkt, status, messwert):
    """status: 'bestanden' | 'nicht bestanden' | 'ungeprüft'. Wird in OM_ERGEBNIS angehängt."""
    print("ERGEBNIS %s: %s | %s" % (punkt, status, messwert))
    with open(os.environ["OM_ERGEBNIS"], "a", encoding="utf-8") as f:
        f.write(json.dumps({"punkt": punkt, "status": status, "messwert": messwert}, ensure_ascii=False) + "\n")


def zeigen():
    pfad = os.environ.get("OM_ERGEBNIS", "")
    if not pfad or not os.path.exists(pfad):
        print("keine Ergebnisse")
        return
    for zeile in open(pfad, encoding="utf-8"):
        z = json.loads(zeile)
        print("%s: %s | %s" % (z["punkt"], z["status"], z["messwert"]))


if __name__ == "__main__" and sys.argv[1:] == ["zeigen"]:
    zeigen()
