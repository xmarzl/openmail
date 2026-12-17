"""Richtet den Test-Server ein: Domain, Listener, zwei Konten. Läuft im Recovery-Modus (Phase 1).
Aufruf: einrichten.py warten | einrichten
Listener-Zielzustand: http (Testport) und smtp 25 offen im Container-Netz. imap 143 und Submission 587
nur auf Loopback im Container (für die Prüfung von Passwort-Login per curl im Container). Kein POP3, kein ManageSieve."""
import os
import sys
import time

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "tests"))
import hilfe  # noqa: E402


def warten(grenze_s=120):
    ende = time.monotonic() + grenze_s
    while time.monotonic() < ende:
        try:
            hilfe.http("GET", hilfe.BASIS + "/healthz/live", timeout=3)  # jede HTTP-Antwort genügt
            print("Server antwortet")
            return
        except (OSError, ConnectionError):
            pass
        time.sleep(2)
    sys.exit("Server antwortet nicht innerhalb von %d s" % grenze_s)


def einrichten():
    a = hilfe.admin()
    port = hilfe.HTTP_PORT
    r = hilfe.jmap(a, [
        ["x:Domain/set", {"create": {"d": {"name": hilfe.DOMAIN}}}, "d"],
        ["x:NetworkListener/set", {"create": {
            "http": {"name": "http", "protocol": "http", "bind": {"0.0.0.0:%d" % port: True}},
            "smtp": {"name": "smtp", "protocol": "smtp", "bind": {"0.0.0.0:25": True}},
            "submission": {"name": "submission", "protocol": "smtp", "bind": {"127.0.0.1:587": True}},
            "imap": {"name": "imap", "protocol": "imap", "bind": {"127.0.0.1:143": True}},
        }}, "l"],
    ], using=hilfe.USING_ADMIN)
    domain_id = r[0]["created"]["d"]["id"]
    assert len(r[1]["created"]) == 4, r[1]
    konten = {name: {"@type": "User", "name": name, "domainId": domain_id,
                     "credentials": {"0": {"@type": "Password", "secret": hilfe.passwort(name)}}}
              for name in ("alice", "bob")}
    r = hilfe.jmap(a, [["x:Account/set", {"create": konten}, "k"]], using=hilfe.USING_ADMIN)
    assert len(r[0]["created"]) == 2, r[0]
    print("Domain %s, Listener und Konten alice, bob angelegt" % hilfe.DOMAIN)


if __name__ == "__main__":
    {"warten": warten, "einrichten": einrichten}[sys.argv[1]]()
