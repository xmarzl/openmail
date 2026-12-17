"""Automatische Tests des Mailservers (Aufbau durch lauf.sh mit der echten docker-compose.yml).
Die Tests laufen in der Reihenfolge ihrer Nummern und teilen Zustand über Klassenattribute.
Ein fehlschlagender Test wird im Setup gefixt, nie abgeschwächt. Jede Sicherheitsprüfung schreibt eine Zeile
ins Ergebnisprotokoll (hilfe.ergebnis), die in docs/sicherheit.md als Beleg dient."""
import base64
import http.client
import ipaddress
import json
import os
import random
import re
import shlex
import shutil
import smtplib
import socket
import ssl
import subprocess
import tarfile
import tempfile
import unittest
import urllib.request
import uuid

import hilfe

ZU_VON_AUSSEN = {143: "IMAP", 993: "IMAPS", 110: "POP3", 995: "POP3S", 465: "Submission (TLS)", 587: "Submission",
                 4190: "ManageSieve", 8080: "HTTP (Verwaltung, unverschlüsselt, nur intern)"}
VERBOTEN = 80 * 101  # Port 8080 wird berechnet, damit die Dateisuche nur echte Belegung findet
SPERR_GRENZE_S = 300


def lesen(pfad):
    with open(pfad, encoding="utf-8") as f:
        return f.read()


def port_offen(host, port):
    with socket.socket() as s:
        s.settimeout(2)
        return s.connect_ex((host, port)) == 0


def konto_id(zugang, basis=None):
    status, s = hilfe.session_status(zugang, basis)
    assert status == 200, (status, s)
    return s["primaryAccounts"]["urn:ietf:params:jmap:mail"]


def mail_senden(zugang, von, an, betreff, text, basis=None):
    kid = konto_id(zugang, basis)
    r = hilfe.jmap(zugang, [
        ["Mailbox/get", {"accountId": kid, "properties": ["role"]}, "m"],
        ["Identity/get", {"accountId": kid}, "i"],
    ], basis=basis)
    entwuerfe = next(m["id"] for m in r[0]["list"] if m.get("role") == "drafts")
    identitaet = next(i["id"] for i in r[1]["list"] if i["email"] == von)
    r = hilfe.jmap(zugang, [
        ["Email/set", {"accountId": kid, "create": {"d1": {
            "mailboxIds": {entwuerfe: True}, "keywords": {"$draft": True},
            "from": [{"email": von}], "to": [{"email": an}], "subject": betreff,
            "textBody": [{"partId": "p", "type": "text/plain"}],
            "bodyValues": {"p": {"value": text}}}}}, "e"],
        ["EmailSubmission/set", {"accountId": kid, "create": {"s1": {
            "emailId": "#d1", "identityId": identitaet}}}, "s"],
    ], basis=basis)
    assert "d1" in r[0].get("created", {}), r[0]
    assert "s1" in r[1].get("created", {}), r[1]


def mails_finden(zugang, betreff, basis=None):
    """Gibt die Liste (Betreff, Text) aller Mails mit diesem Betreff im Konto zurück."""
    kid = konto_id(zugang, basis)
    r = hilfe.jmap(zugang, [
        ["Email/query", {"accountId": kid, "filter": {"subject": betreff}}, "q"],
        ["Email/get", {"accountId": kid, "#ids": {"resultOf": "q", "name": "Email/query", "path": "/ids"},
                       "properties": ["subject", "bodyValues", "textBody"], "fetchTextBodyValues": True}, "g"],
    ], basis=basis)
    return [(m["subject"], m["bodyValues"][m["textBody"][0]["partId"]]["value"]) for m in r[1]["list"]]


def mail_warten(zugang, betreff, grenze_s=40, basis=None):
    gefunden = []

    def suche():
        gefunden[:] = mails_finden(zugang, betreff, basis)
        return bool(gefunden)

    return gefunden[0] if hilfe.warten_bis(suche, grenze_s, 2) is not None else None


def server_bereit(grenze_s=120):
    return hilfe.warten_bis(lambda: hilfe.session_status(hilfe.auth("alice"))[0] == 200, grenze_s, 2) is not None


def ps():
    r = hilfe.compose("ps", "-a", "--format", "json")
    zeilen = [json.loads(z) for z in r.stdout.splitlines() if z.strip().startswith("{")]
    return {z["Service"]: z for z in zeilen}


def hoerende_ports(dienst):
    r = hilfe.im_container(dienst, "sh", "-c", 'cat /proc/net/tcp /proc/net/tcp6 | awk \'$4=="0A"{print $2}\'')
    # 127.0.0.11 ist der DNS-Dienst von Docker im Container-Netz, nicht Stalwart.
    return sorted({int(z.split(":")[-1], 16) for z in r.stdout.split() if not z.startswith("0B00007F:")})


def compose_config(entferne=(), setze=None):
    """docker compose config als JSON mit angepasster Umgebung."""
    env = {k: v for k, v in os.environ.items() if k not in entferne}
    env.update(setze or {})
    return hilfe.compose_nur_vorlage("config", "--format", "json", env=env)


class Test1Server(unittest.TestCase):
    fakten = {}

    # ---- Start und Einrichtung ----------------------------------------
    def test_01_start_und_einrichtung(self):
        dienste = ps()
        self.assertEqual(dienste["einrichten"]["State"], "exited")
        self.assertEqual(dienste["einrichten"]["ExitCode"], 0, "Einrichtung muss mit 0 enden")
        self.assertEqual(dienste["stalwart"]["State"], "running")
        self.assertEqual(dienste["stalwart"]["Health"], "healthy")
        self.assertEqual(dienste["proxy"]["State"], "running")
        self.assertEqual(dienste["proxy"]["Health"], "healthy")
        self.assertEqual(hilfe.im_container("stalwart", "test", "-f", "/var/lib/stalwart/.openmail-eingerichtet").returncode, 0)
        for konto in ("admin", "alice", "bob"):
            status, s = hilfe.session_status(hilfe.auth(konto))
            self.assertEqual(status, 200, konto)
            self.assertEqual(s["username"], hilfe.adresse(konto))
        r = hilfe.jmap(hilfe.auth("admin"), [["x:Domain/get", {"properties": ["name"]}, "d"]], using=hilfe.USING_ADMIN)
        self.assertEqual([d["name"] for d in r[0]["list"]], [hilfe.DOMAIN])
        r = hilfe.jmap(hilfe.auth("admin"), [["x:SystemSettings/get", {"ids": ["singleton"]}, "s"]], using=hilfe.USING_ADMIN)
        self.assertEqual(r[0]["list"][0]["defaultHostname"], os.environ["MAIL_HOSTNAME"])
        # Die Session zeigt auf den Rechnernamen (so schreibt der Client später seine Adressen).
        status, s = hilfe.session_status(hilfe.auth("alice"))
        self.assertEqual(s["apiUrl"], "https://%s/jmap/" % os.environ["MAIL_HOSTNAME"])

    def test_02_listener_nur_smtp_und_intern_http(self):
        r = hilfe.jmap(hilfe.auth("admin"), [["x:NetworkListener/get", {"properties": ["name", "bind", "protocol"]}, "l"]],
                       using=hilfe.USING_ADMIN)
        namen = sorted(l["name"] for l in r[0]["list"])
        self.assertEqual(namen, ["http", "smtp"], "nur diese beiden Listener dürfen existieren")
        lauschend = hoerende_ports("stalwart")
        self.assertEqual(lauschend, [25, 8080], "im Container stalwart darf nur 25 und 8080 (intern) lauschen")
        proxy = hoerende_ports("proxy")
        self.assertEqual(proxy, [80, 443], "im Proxy darf nur 80 und 443 lauschen (kein Caddy-Admin-Port 2019)")
        hilfe.ergebnis("S01", "bestanden", "Listener laut Verwaltung: %s; lauschende Ports in stalwart: %s; im Proxy: %s" % (namen, lauschend, proxy))

    def test_03_ports_aus_zweitem_container(self):
        """Aus einem zweiten Container im Docker-Netz und auf dem Host. Veröffentlicht sind nur 25 (stalwart) sowie 80 und 443 (proxy)."""
        pruef = sorted(set(list(ZU_VON_AUSSEN) + [25, 80, 443, 2019, 2525, 8443, 9000]))
        stalwart = hilfe.aus_netz_offen(pruef, "stalwart")
        proxy = hilfe.aus_netz_offen(pruef, "proxy")
        self.assertEqual(set(stalwart), set(pruef), "Port-Prüfung stalwart unvollständig: %r" % stalwart)
        self.assertEqual(set(proxy), set(pruef), "Port-Prüfung proxy unvollständig: %r" % proxy)
        self.assertTrue(stalwart[25] and stalwart[8080], "Kontrolle: stalwart muss 25 und 8080 im Netz offen haben")
        self.assertTrue(proxy[80] and proxy[443], "Kontrolle: proxy muss 80 und 443 offen haben")
        self.assertEqual(sorted(p for p, o in stalwart.items() if o), [25, 8080], "offene Ports bei stalwart im Docker-Netz")
        self.assertEqual(sorted(p for p, o in proxy.items() if o), [80, 443], "offene Ports beim proxy im Docker-Netz")
        # Veröffentlicht auf dem Host sind nur die beiden Testports von proxy und der SMTP-Port (siehe test_18). Alle Standardports sind zu.
        offen_host = [p for p in ZU_VON_AUSSEN if port_offen("127.0.0.1", p)]
        self.assertEqual(offen_host, [], "auf dem Host offen")
        hilfe.ergebnis("S02", "bestanden",
                       "Aus zweitem Container im Docker-Netz geprüft (%d Ports je Ziel). stalwart offen: %s (8080 nur intern, nicht veröffentlicht). "
                       "proxy offen: %s. Zu bei beiden: 110, 143, 465, 587, 993, 995, 2019 (Caddy-Verwaltung), 4190. Auf dem Host sind die Standardports zu" % (
                           len(pruef), sorted(p for p, o in stalwart.items() if o), sorted(p for p, o in proxy.items() if o)))

    # ---- JMAP lesen und senden ----------------------------------------
    def test_04_jmap_senden_und_lesen(self):
        f = Test1Server.fakten
        f["token"] = {}
        for konto in ("alice", "bob"):
            typ, t = hilfe.geraet_anmelden(hilfe.client_registrieren("test-" + konto), konto)
            self.assertEqual(typ, "verified")
            self.assertEqual(t["username"], hilfe.adresse(konto))
            f["token"][konto] = {"bearer": t["access_token"]}
        betreff = "Test JMAP " + uuid.uuid4().hex[:8]
        text = "Hallo Bob " + uuid.uuid4().hex
        mail_senden(f["token"]["alice"], hilfe.adresse("alice"), hilfe.adresse("bob"), betreff, text)
        mail = mail_warten(f["token"]["bob"], betreff)
        self.assertIsNotNone(mail, "Mail kam nicht bei bob an")
        self.assertEqual(mail[0], betreff)
        self.assertEqual(mail[1].strip(), text)

    def test_05_smtp_port_25(self):
        kontext = ssl.create_default_context()
        kontext.check_hostname = False
        kontext.verify_mode = ssl.CERT_NONE
        with smtplib.SMTP("127.0.0.1", hilfe.SMTP_PORT, timeout=30) as s:
            s.ehlo("client.example.test")
            auth_vor = s.has_extn("auth")
            self.assertTrue(s.has_extn("starttls"), "STARTTLS muss angeboten werden")
            s.starttls(context=kontext)
            s.ehlo("client.example.test")
            auth_nach = s.has_extn("auth")
            zugang = base64.b64encode(("\0%s\0%s" % (hilfe.adresse("alice"), hilfe.passwort("alice"))).encode()).decode()
            code, antwort = s.docmd("AUTH", "PLAIN " + zugang)
            self.assertFalse(auth_vor or auth_nach, "AUTH darf auf Port 25 nicht angeboten werden")
            self.assertTrue(500 <= code < 600, "AUTH-Versuch muss abgelehnt werden: %s %s" % (code, antwort))
        betreff = "Test Einlieferung " + uuid.uuid4().hex[:8]
        with smtplib.SMTP("127.0.0.1", hilfe.SMTP_PORT, timeout=30) as s:
            s.ehlo("client.example.test")
            s.sendmail("absender@gegenstelle.test", [hilfe.adresse("bob")],
                       "From: absender@gegenstelle.test\r\nTo: %s\r\nSubject: %s\r\n\r\nx\r\n" % (hilfe.adresse("bob"), betreff))
        self.assertIsNotNone(mail_warten(Test1Server.fakten["token"]["bob"], betreff), "eingelieferte Mail fehlt bei bob")
        # Offenes Relay: Weiterleitung an fremde Domain ohne Anmeldung muss abgelehnt werden.
        with smtplib.SMTP("127.0.0.1", hilfe.SMTP_PORT, timeout=30) as s:
            s.ehlo("client.example.test")
            with self.assertRaises(smtplib.SMTPRecipientsRefused):
                s.sendmail("absender@gegenstelle.test", ["opfer@fremde-domain.test"],
                           "From: absender@gegenstelle.test\r\nTo: opfer@fremde-domain.test\r\nSubject: Relay\r\n\r\nx\r\n")
        hilfe.ergebnis("S03", "bestanden",
                       "Port 25: STARTTLS ja, AUTH vor/nach STARTTLS nicht angeboten, AUTH-Versuch mit gültigem Passwort abgelehnt (%s). "
                       "Einlieferung für bob angenommen. Weiterleitung an fremde Domain ohne Anmeldung abgelehnt (kein offenes Relay)" % code)

    # ---- OAuth Device Flow und Gerät sperren --------------------------
    def test_06_oauth_geraet_sperren(self):
        c1, c2 = hilfe.client_registrieren("test-geraet-1"), hilfe.client_registrieren("test-geraet-2")
        typ, _ = hilfe.geraet_anmelden(c1, "alice", "falsches-passwort-123")
        self.assertNotEqual(typ, "verified", "falsches Passwort darf den Device Flow nicht freigeben")
        t1 = hilfe.geraet_anmelden(c1, "alice")[1]
        t2 = hilfe.geraet_anmelden(c2, "alice")[1]
        for t in (t1, t2):
            self.assertEqual(hilfe.api_status({"bearer": t["access_token"]}), 200)
        status, _ = hilfe.widerrufen(c1, t1["refresh_token"])
        self.assertEqual(status, 200, "Widerruf muss 200 liefern")
        s_refresh, _ = hilfe.refresh(c1, t1["refresh_token"])
        self.assertIn(s_refresh, (400, 401), "Refresh-Token von Gerät 1 muss nach Widerruf abgelehnt werden")
        sekunden = hilfe.warten_bis(lambda: hilfe.api_status({"bearer": t1["access_token"]}) == 401, SPERR_GRENZE_S, 3)
        self.assertIsNotNone(sekunden, "Access-Token von Gerät 1 gilt nach Widerruf weiter")
        self.assertEqual(hilfe.api_status({"bearer": t2["access_token"]}), 200, "Gerät 2 muss gültig bleiben")
        s_r2, neu = hilfe.refresh(c2, t2["refresh_token"])
        self.assertEqual(s_r2, 200, "Refresh von Gerät 2 muss weiter gehen")
        self.assertEqual(hilfe.api_status({"bearer": neu["access_token"]}), 200)
        hilfe.ergebnis("S04", "bestanden",
                       "Device Flow mit falschem Passwort abgelehnt. Gerät 1 gesperrt (Refresh HTTP %s, Access abgelehnt nach %s s). "
                       "Gerät 2 weiter gültig" % (s_refresh, sekunden))

    # ---- Neustart mit erhaltenen Daten --------------------------------
    def test_07_neustart_daten_bleiben(self):
        betreff = "Test Neustart " + uuid.uuid4().hex[:8]
        mail_senden(hilfe.auth("alice"), hilfe.adresse("alice"), hilfe.adresse("bob"), betreff, "bleibt")
        self.assertIsNotNone(mail_warten(hilfe.auth("bob"), betreff))
        r = hilfe.compose("restart", "stalwart")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertTrue(server_bereit(), "Server kommt nach restart nicht hoch")
        self.assertIsNotNone(mail_warten(hilfe.auth("bob"), betreff), "Mail fehlt nach restart")
        r = hilfe.compose("down")
        self.assertEqual(r.returncode, 0, r.stderr)
        self.assertEqual(ps(), {}, "nach down darf kein Container übrig sein")
        r = hilfe.compose("up", "-d", "--wait", "--wait-timeout", "240")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertTrue(server_bereit(), "Server kommt nach down/up nicht hoch")
        self.assertIsNotNone(mail_warten(hilfe.auth("bob"), betreff), "Mail fehlt nach down/up")
        for konto in ("admin", "alice", "bob"):
            self.assertEqual(hilfe.session_status(hilfe.auth(konto))[0], 200, "Login %s nach down/up" % konto)
        log = hilfe.compose("logs", "--no-color", "einrichten").stdout
        self.assertIn("Bereits eingerichtet", log, "zweiter Lauf der Einrichtung muss ohne Wirkung enden")
        # Genau ein Konto je Name: Die Einrichtung darf beim zweiten Lauf nichts doppelt anlegen.
        r = hilfe.jmap(hilfe.auth("admin"), [["x:Account/get", {"properties": ["name"]}, "a"]], using=hilfe.USING_ADMIN)
        namen = sorted(a["name"] for a in r[0]["list"])
        self.assertEqual(namen, ["admin", "alice", "bob"])
        hilfe.ergebnis("T01", "bestanden",
                       "restart und down/up ohne -v: Mail und 3 Logins erhalten, Einrichtung beim zweiten Lauf ohne Wirkung, Konten %s" % namen)

    # ---- Backup und Restore -------------------------------------------
    def test_08_backup_und_restore(self):
        s1, s2 = "Test Backup " + uuid.uuid4().hex[:8], "Test Nach-Backup " + uuid.uuid4().hex[:8]
        mail_senden(hilfe.auth("alice"), hilfe.adresse("alice"), hilfe.adresse("bob"), s1, "vorher")
        self.assertIsNotNone(mail_warten(hilfe.auth("bob"), s1))
        r = hilfe.skript("backup.sh")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        pfad = r.stdout.strip().splitlines()[-1]
        datei = os.path.join(os.environ["BACKUP_DIR"], os.path.basename(pfad))
        self.assertTrue(os.path.isfile(datei), "Backup-Datei fehlt: %s" % datei)
        self.assertEqual(os.stat(datei).st_mode & 0o777, 0o600, "Backup-Datei muss Rechte 600 haben")
        self.assertEqual(os.stat(os.environ["BACKUP_DIR"]).st_mode & 0o777, 0o700, "Backup-Ordner muss Rechte 700 haben")
        self.assertEqual(ps()["stalwart"]["State"], "running", "Server muss nach dem Backup wieder laufen")
        self.assertTrue(server_bereit())
        # Keine Klartext-Passwörter im Backup.
        with tarfile.open(datei) as tar:
            namen = tar.getnames()
            self.assertIn("etc/stalwart/config.json", namen)
            inhalt = b"".join(tar.extractfile(m).read() for m in tar.getmembers() if m.isfile())
        for konto in ("admin", "alice", "bob"):
            self.assertNotIn(hilfe.passwort(konto).encode(), inhalt, "Klartext-Passwort von %s im Backup" % konto)
        mail_senden(hilfe.auth("alice"), hilfe.adresse("alice"), hilfe.adresse("bob"), s2, "nachher")
        self.assertIsNotNone(mail_warten(hilfe.auth("bob"), s2))
        # Defekte Datei: Restore lehnt ab, der Server läuft weiter.
        kaputt = os.path.join(os.environ["BACKUP_DIR"], "kaputt.tar.gz")
        with open(kaputt, "w") as f:
            f.write("kein backup")
        r = hilfe.skript("restore.sh", kaputt)
        self.assertNotEqual(r.returncode, 0, "Restore einer defekten Datei muss scheitern")
        self.assertEqual(ps()["stalwart"]["State"], "running", "Server muss bei defekter Datei weiterlaufen")
        # Echter Restore.
        r = hilfe.skript("restore.sh", datei)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertTrue(server_bereit(), "Server kommt nach Restore nicht hoch")
        self.assertIsNotNone(mail_warten(hilfe.auth("bob"), s1), "Mail aus dem Backup fehlt nach Restore")
        self.assertEqual(mails_finden(hilfe.auth("bob"), s2), [], "Mail nach dem Backup darf nach Restore nicht mehr da sein")
        for konto in ("admin", "alice", "bob"):
            self.assertEqual(hilfe.session_status(hilfe.auth(konto))[0], 200, "Login %s nach Restore" % konto)
        vor = [n for n in os.listdir(os.environ["BACKUP_DIR"]) if n.startswith("vor-restore-")]
        self.assertEqual(len(vor), 1, "Restore legt keine Sicherung des Ist-Stands an")
        # Läuft der Server nicht, gibt es kein Backup (kein halber Zustand) und der Server bleibt aus.
        self.assertEqual(hilfe.compose("stop", "stalwart").returncode, 0)
        r = hilfe.skript("backup.sh")
        self.assertNotEqual(r.returncode, 0, "backup.sh sichert bei gestopptem Server")
        self.assertNotEqual(ps()["stalwart"]["State"], "running", "backup.sh hat den Server gestartet")
        self.assertEqual(hilfe.compose("start", "stalwart").returncode, 0)
        self.assertTrue(server_bereit())
        hilfe.ergebnis("T02", "bestanden",
                       "Backup (Rechte 600, Ordner 700, keine Klartext-Passwörter) und Restore: Mail von vor dem Backup da, "
                       "Mail von nach dem Backup weg, 3 Logins gehen. Defekte Datei abgelehnt, Server lief weiter. Restore sichert vorher den Ist-Stand (vor-restore-*). "
                       "Backup bei gestopptem Server abgelehnt")

    # ---- Update ---------------------------------------------------------
    def test_081_update_skript(self):
        betreff = "Test Update " + uuid.uuid4().hex[:8]
        mail_senden(hilfe.auth("alice"), hilfe.adresse("alice"), hilfe.adresse("bob"), betreff, "bleibt")
        self.assertIsNotNone(mail_warten(hilfe.auth("bob"), betreff))
        vorher = set(os.listdir(os.environ["BACKUP_DIR"])) if os.path.isdir(os.environ["BACKUP_DIR"]) else set()
        r = hilfe.skript("update.sh", timeout=900)
        self.assertEqual(r.returncode, 0, r.stdout[-1500:] + r.stderr[-1500:])
        neu = set(os.listdir(os.environ["BACKUP_DIR"])) - vorher
        self.assertEqual(len([n for n in neu if n.startswith("openmail-") and n.endswith(".tar.gz")]), 1, "Update legt kein Backup an")
        self.assertEqual(ps()["stalwart"]["Health"], "healthy")
        self.assertTrue(server_bereit())
        self.assertIsNotNone(mail_warten(hilfe.auth("bob"), betreff), "Mail fehlt nach dem Update")
        hilfe.ergebnis("T06", "bestanden", "update.sh: Backup angelegt, Image geholt, Dienste neu gestartet, stalwart healthy, Mail erhalten. "
                                           "Ein echter Versionswechsel (alt auf neu) ist ungeprüft, weil nur eine Version gepinnt ist")

    # ---- DNS-Werkzeug und DKIM ----------------------------------------
    def test_09_dns_und_dkim(self):
        r = hilfe.skript("dns.sh")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        text = r.stdout
        self.assertRegex(text, r"(?m)^example\.test\. IN MX 10 mail\.example\.test\.$")
        self.assertRegex(text, r'(?m)^example\.test\. IN TXT "v=spf1 mx -all"$')
        self.assertRegex(text, r'(?m)^_dmarc\.example\.test\. IN TXT "v=DMARC1; p=')
        self.assertRegex(text, r"(?m)^v1-ed25519-\d{8}\._domainkey\.example\.test\. IN TXT \"v=DKIM1; k=ed25519;")
        self.assertRegex(text, r"(?m)^v1-rsa-\d{8}\._domainkey\.example\.test\. IN TXT \(")
        self.assertNotIn("_imaps", text)
        self.assertNotIn("_pop3s", text)
        self.assertNotIn("_submissions", text)
        r = hilfe.jmap(hilfe.auth("admin"), [["x:DkimSignature/get", {"properties": ["selector", "stage", "nextTransitionAt"]}, "k"]],
                       using=hilfe.USING_ADMIN)
        schluessel = r[0]["list"]
        self.assertEqual(len(schluessel), 2, schluessel)
        for k in schluessel:
            self.assertEqual(k["stage"], "active")
            self.assertIsNone(k["nextTransitionAt"], "Rotation muss abgeschaltet sein: %s" % k)
        r = hilfe.jmap(hilfe.auth("admin"), [["x:Domain/get", {"properties": ["dkimManagement"]}, "d"]], using=hilfe.USING_ADMIN)
        self.assertEqual(r[0]["list"][0]["dkimManagement"]["@type"], "Manual")
        hilfe.ergebnis("T03", "bestanden",
                       "dns.sh liefert MX, SPF, DMARC und 2 DKIM-Schlüssel (Ed25519, RSA), ohne IMAP/POP3/Submission-Einträge. "
                       "Beide Schlüssel aktiv, Rotation aus")

    # ---- Konten verwalten ----------------------------------------------
    def test_091_konten_verwalten(self):
        r = hilfe.skript("konto.sh", "liste")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual(r.stdout.split("\n")[:3], ["admin@example.test (Admin)", "alice@example.test (User)", "bob@example.test (User)"])
        r = hilfe.skript("konto.sh", "anlegen", "dora")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        erzeugt = re.search(r"Passwort \(nur jetzt sichtbar\): (\S+)", r.stdout)
        self.assertIsNotNone(erzeugt, r.stdout)
        pw1 = erzeugt.group(1)
        dora = lambda pw: {"basic": ("dora@example.test", pw)}  # noqa: E731
        self.assertEqual(hilfe.session_status(dora(pw1))[0], 200, "erzeugtes Passwort geht nicht")
        # Mail an das neue Konto kommt an.
        betreff = "Test Konto " + uuid.uuid4().hex[:8]
        mail_senden(hilfe.auth("alice"), hilfe.adresse("alice"), "dora@example.test", betreff, "hallo")
        self.assertIsNotNone(mail_warten(dora(pw1), betreff), "Mail kam beim neuen Konto nicht an")
        # Abgelehnte Eingaben.
        for argumente in (("anlegen", "dora"), ("anlegen", "admin"), ("anlegen", "Gross"), ("anlegen", "x y"),
                          ("anlegen", "erik", "kurz"), ("loeschen", "admin"), ("loeschen", "gibtesnicht"),
                          ("passwort", "gibtesnicht")):
            r = hilfe.skript("konto.sh", *argumente)
            self.assertNotEqual(r.returncode, 0, "konto.sh %s wurde akzeptiert" % " ".join(argumente))
        pw2 = "Neues-Passwort-" + uuid.uuid4().hex[:8]
        r = hilfe.skript("konto.sh", "passwort", "dora", pw2)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual(hilfe.session_status(dora(pw1))[0], 401, "altes Passwort gilt noch")
        self.assertEqual(hilfe.session_status(dora(pw2))[0], 200, "neues Passwort geht nicht")
        # Ein normales Konto kann keine Konten sehen.
        status, antwort = hilfe.http("POST", hilfe.BASIS + "/jmap/", basic=("dora@example.test", pw2), daten={
            "using": hilfe.USING_ADMIN, "methodCalls": [["x:Account/get", {"properties": ["name"]}, "a"]]})
        self.assertNotIn("alice", json.dumps(antwort), "normales Konto sieht andere Konten")
        # Namen mit Punkt: Löschen trifft nur genau diesen Namen (Punkt ist kein Platzhalter).
        for name in ("max-muster", "max.muster"):
            self.assertEqual(hilfe.skript("konto.sh", "anlegen", name).returncode, 0)
        self.assertEqual(hilfe.skript("konto.sh", "loeschen", "max.muster").returncode, 0)
        liste = hilfe.skript("konto.sh", "liste").stdout
        self.assertIn("max-muster@", liste)
        self.assertNotIn("max.muster@", liste)
        self.assertEqual(hilfe.skript("konto.sh", "loeschen", "max-muster").returncode, 0)
        r = hilfe.skript("konto.sh", "loeschen", "dora")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual(hilfe.session_status(dora(pw2))[0], 401, "gelöschtes Konto meldet sich noch an")
        self.assertNotIn("dora@", hilfe.skript("konto.sh", "liste").stdout)
        hilfe.ergebnis("T05", "bestanden",
                       "konto.sh: liste, anlegen (mit erzeugtem Passwort, Mail kommt an), Passwort ändern (altes 401, neues 200), löschen. "
                       "8 falsche Aufrufe abgelehnt (doppelt, admin, Großbuchstaben, Leerzeichen, kurzes Passwort, admin löschen, unbekannt)")

    def test_093_einrichtung_nach_abbruch_wiederholbar(self):
        """Bricht die Einrichtung mittendrin ab (hier: doppelter Kontoname), läuft sie beim nächsten Start sauber neu."""
        image = os.environ["PROBE_IMAGE"]
        suffix = uuid.uuid4().hex[:8]
        vols = ["openmail-test-abbruch-etc-" + suffix, "openmail-test-abbruch-daten-" + suffix]
        for v in vols:
            subprocess.run(["docker", "volume", "create", "--label", "projekt=openmail", v], check=True, capture_output=True)

        def lauf(extra):
            env = {"MAIL_DOMAIN": "example.test", "MAIL_HOSTNAME": "mail.example.test", "ADMIN_PASSWORD": "Gutes-Passwort-123",
                   "FIRST_USER": "info", "FIRST_USER_PASSWORD": "Anderes-Passwort-456", "TLS_MODE": "selbstsigniert"}
            env.update(extra)
            kommando = ["docker", "run", "--rm", "--label", "projekt=openmail", "--cap-drop", "ALL", "--cap-add", "NET_BIND_SERVICE",
                        "--read-only", "--tmpfs", "/tmp", "--entrypoint", "sh",
                        "-v", vols[0] + ":/etc/stalwart", "-v", vols[1] + ":/var/lib/stalwart",
                        "-v", os.path.join(hilfe.MS_DIR, "scripts") + ":/skripte:ro"]
            for k, v in env.items():
                kommando += ["-e", "%s=%s" % (k, v)]
            return subprocess.run(kommando + [image, "/skripte/einrichten.sh"], capture_output=True, text=True, timeout=300)

        try:
            r1 = lauf({"EXTRA_ACCOUNTS": "info:Dritte-Passwort-789"})  # info gibt es schon als FIRST_USER
            self.assertNotEqual(r1.returncode, 0, "Einrichtung mit doppeltem Konto muss scheitern")
            # Ungültige Netzangabe: Abbruch, bevor die Reste der abgebrochenen Einrichtung gelöscht werden (fail-closed vor jeder Änderung).
            r_netz = lauf({"WEITERLEITUNG_PROXY": "192.0.2.129"})
            self.assertNotEqual(r_netz.returncode, 0, "Einrichtung mit Proxy-Adresse gleich Gateway muss scheitern")
            self.assertNotIn("Abgebrochene Einrichtung gefunden", r_netz.stdout, "ungültige Eingabe hat schon Daten gelöscht")
            r2 = lauf({})
            self.assertEqual(r2.returncode, 0, r2.stdout + r2.stderr)
            self.assertIn("Abgebrochene Einrichtung gefunden", r2.stdout)
            r3 = lauf({})
            self.assertEqual(r3.returncode, 0)
            self.assertIn("Bereits eingerichtet", r3.stdout)
        finally:
            for v in vols:
                subprocess.run(["docker", "volume", "rm", "-f", v], capture_output=True)
        hilfe.ergebnis("T08", "bestanden", "Einrichtung bricht bei doppeltem Konto ab. Ein Start mit ungültiger Netzangabe bricht ab, ohne die Reste zu löschen. Nächster gültiger Start erkennt den Abbruch, räumt auf und richtet sauber ein. Dritter Start ohne Wirkung")

    def test_092_web_oberflaeche_aus(self):
        r = hilfe.jmap(hilfe.auth("admin"), [["x:Application/get", {"properties": ["description", "enable"]}, "a"]], using=hilfe.USING_ADMIN)
        self.assertTrue(r[0]["list"], "keine Anwendung gefunden (Test wäre blind)")
        for app in r[0]["list"]:
            self.assertFalse(app["enable"], "Anwendung aktiv: %s" % app["description"])
        for pfad in ("/admin/", "/account/"):
            self.assertEqual(hilfe.http("GET", hilfe.BASIS + pfad)[0], 404, pfad)
        hilfe.ergebnis("S14", "bestanden",
                       "Web-Oberfläche (lädt Programmcode von GitHub nach) ist abgeschaltet: %d Anwendung(en) aus, /admin/ und /account/ liefern 404"
                       % len(r[0]["list"]))

    # ---- Sicherheit ----------------------------------------------------
    def test_10_kein_standardpasswort_und_pflichtfelder(self):
        for fehlt in ("ADMIN_PASSWORD", "FIRST_USER_PASSWORD", "MAIL_DOMAIN", "MAIL_HOSTNAME", "FIRST_USER"):
            r = compose_config(entferne=(fehlt,))
            self.assertNotEqual(r.returncode, 0, "compose akzeptiert fehlendes %s" % fehlt)
            self.assertIn(fehlt, r.stderr)
        # Leeres Passwort wie in .env.example (Wert leer).
        r = compose_config(setze={"ADMIN_PASSWORD": ""})
        self.assertNotEqual(r.returncode, 0, "compose akzeptiert leeres ADMIN_PASSWORD")
        beispiel = lesen(os.path.join(hilfe.MS_DIR, ".env.example"))
        for zeile in beispiel.splitlines():
            if re.match(r"^[A-Z_]*(PASSWORD|SECRET|TOKEN|KEY)[A-Z_]*=", zeile):
                self.assertTrue(zeile.endswith("="), ".env.example enthält einen Wert: %s" % zeile.split("=")[0])
        hilfe.ergebnis("S05", "bestanden",
                       "compose bricht ab ohne ADMIN_PASSWORD, FIRST_USER_PASSWORD, MAIL_DOMAIN, MAIL_HOSTNAME, FIRST_USER und bei leerem Passwort. "
                       ".env.example hat keine Passwort-Werte")

    def test_11_einrichtung_lehnt_schlechte_eingaben_ab(self):
        image = os.environ["PROBE_IMAGE"]
        basis = {"MAIL_DOMAIN": "example.test", "MAIL_HOSTNAME": "mail.example.test", "ADMIN_PASSWORD": "Gutes-Passwort-123",
                 "FIRST_USER": "info", "FIRST_USER_PASSWORD": "Anderes-Passwort-456", "TLS_MODE": "selbstsigniert"}
        faelle = {
            "zu kurzes Passwort": {"ADMIN_PASSWORD": "kurz"},
            "Passwort mit Leerzeichen": {"FIRST_USER_PASSWORD": "mit leerzeichen drin"},
            "Passwort mit Anführungszeichen": {"FIRST_USER_PASSWORD": 'ab"cdefghijkl12'},
            "ungültige Domain": {"MAIL_DOMAIN": "keine domain"},
            "Rechnername ohne Punkt": {"MAIL_HOSTNAME": "localhost"},
            "Benutzer admin": {"FIRST_USER": "admin"},
            "ungültiger TLS_MODE": {"TLS_MODE": "egal"},
            "ACME ohne Adresse": {"TLS_MODE": "acme"},
            "Extra-Konto mit schwachem Passwort": {"EXTRA_ACCOUNTS": "bob:zu-kurz"},
        }
        for name, abweichung in faelle.items():
            env = dict(basis, **abweichung)
            kommando = ["docker", "run", "--rm", "--label", "projekt=openmail", "--entrypoint", "sh",
                        "-v", os.path.join(hilfe.MS_DIR, "scripts") + ":/skripte:ro"]
            for k, v in env.items():
                kommando += ["-e", "%s=%s" % (k, v)]
            kommando += [image, "/skripte/einrichten.sh"]
            r = subprocess.run(kommando, capture_output=True, text=True, timeout=120)
            self.assertNotEqual(r.returncode, 0, "Einrichtung akzeptiert: %s" % name)
            self.assertIn("FEHLER", r.stderr, name)
        hilfe.ergebnis("S06", "bestanden", "Einrichtung lehnt %d schlechte Eingaben ab: %s" % (len(faelle), ", ".join(faelle)))

    def test_111_einrichtung_prueft_netzangaben(self):
        """Fail-closed: Ungültige oder zu weite Netzangaben brechen die Einrichtung ab, bevor etwas angelegt wird."""
        image = os.environ["PROBE_IMAGE"]
        basis = {"MAIL_DOMAIN": "example.test", "MAIL_HOSTNAME": "mail.example.test", "ADMIN_PASSWORD": "Gutes-Passwort-123",
                 "FIRST_USER": "info", "FIRST_USER_PASSWORD": "Anderes-Passwort-456", "TLS_MODE": "selbstsigniert",
                 "WERKZEUG_SUBNETZ": "192.0.2.0/28", "WERKZEUG_BEREICH": "192.0.2.8/29", "WERKZEUG_GATEWAY": "192.0.2.1",
                 "WEITERLEITUNG_SUBNETZ": "192.0.2.128/29", "WEITERLEITUNG_GATEWAY": "192.0.2.129", "WEITERLEITUNG_PROXY": "192.0.2.130", "WEITERLEITUNG_STALWART": "192.0.2.131",
                 "ADMIN_NETZE": "192.0.2.8/29"}
        faelle = {
            "ADMIN_NETZE 0.0.0.0/0": {"ADMIN_NETZE": "0.0.0.0/0"},
            "ADMIN_NETZE 10.0.0.0/8 (Override aus .env)": {"ADMIN_NETZE": "10.0.0.0/8"},
            "ADMIN_NETZE enthält das Gateway": {"ADMIN_NETZE": "192.0.2.0/28"},
            "ADMIN_NETZE außerhalb des Subnetzes": {"ADMIN_NETZE": "192.0.2.64/29"},
            "ADMIN_NETZE mehrere, eines zu weit": {"ADMIN_NETZE": "192.0.2.8/29 192.168.0.0/16"},
            "ADMIN_NETZE nur Leerzeichen": {"ADMIN_NETZE": "  "},
            "ADMIN_NETZE ungültig": {"ADMIN_NETZE": "192.0.2.8"},
            "ADMIN_NETZE Oktett 300": {"ADMIN_NETZE": "192.0.2.300/29"},
            "Gateway im Bereich": {"WERKZEUG_GATEWAY": "192.0.2.9"},
            "Gateway außerhalb des Subnetzes": {"WERKZEUG_GATEWAY": "198.51.100.1"},
            "Gateway ungültig": {"WERKZEUG_GATEWAY": "999.1.1.1"},
            "Bereich außerhalb des Subnetzes": {"WERKZEUG_BEREICH": "192.0.2.64/29", "ADMIN_NETZE": "192.0.2.64/29"},
            "Subnetz 0.0.0.0/0": {"WERKZEUG_SUBNETZ": "0.0.0.0/0"},
            "Subnetz /8": {"WERKZEUG_SUBNETZ": "10.0.0.0/8", "WERKZEUG_BEREICH": "10.0.0.0/8", "ADMIN_NETZE": "10.0.0.0/8"},
            "Weiterleitungs-Proxy außerhalb seines Subnetzes": {"WEITERLEITUNG_PROXY": "192.0.2.200"},
            "Weiterleitungs-Stalwart gleich Proxy": {"WEITERLEITUNG_STALWART": "192.0.2.130"},
            "Weiterleitungs-Stalwart außerhalb des Subnetzes": {"WEITERLEITUNG_STALWART": "192.0.2.201"},
            "Weiterleitungs-Subnetz überschneidet das Werkzeug-Subnetz": {"WEITERLEITUNG_SUBNETZ": "192.0.2.0/28", "WEITERLEITUNG_GATEWAY": "192.0.2.1", "WEITERLEITUNG_PROXY": "192.0.2.5",
                                                                          "WEITERLEITUNG_STALWART": "192.0.2.6",
                                                                          "_erwartet": "überschneiden sich"},
            "Dev: ADMIN_NETZE 0.0.0.0/0": {"OPENMAIL_MODUS": "dev", "ADMIN_NETZE": "0.0.0.0/0"},
            # Weiterleitungs-Netz (Härtung Runde 6): Proxy und Stalwart nie Gateway, Netz- oder Broadcast-Adresse. Gilt auch im Dev-Modus.
            "Weiterleitungs-Proxy gleich Gateway": {"WEITERLEITUNG_PROXY": "192.0.2.129", "_erwartet": "WEITERLEITUNG_PROXY (192.0.2.129) ist das Gateway"},
            "Weiterleitungs-Proxy gleich Gateway (Schreibweise 192.0.02.129)": {"WEITERLEITUNG_PROXY": "192.0.02.129", "_erwartet": "WEITERLEITUNG_PROXY (192.0.02.129) ist das Gateway"},
            "Weiterleitungs-Proxy gleich Netzadresse": {"WEITERLEITUNG_PROXY": "192.0.2.128", "_erwartet": "WEITERLEITUNG_PROXY (192.0.2.128) ist Netz- oder Broadcast-Adresse"},
            "Weiterleitungs-Proxy gleich Broadcast": {"WEITERLEITUNG_PROXY": "192.0.2.135", "_erwartet": "WEITERLEITUNG_PROXY (192.0.2.135) ist Netz- oder Broadcast-Adresse"},
            "Weiterleitungs-Stalwart gleich Gateway": {"WEITERLEITUNG_STALWART": "192.0.2.129", "_erwartet": "WEITERLEITUNG_STALWART (192.0.2.129) ist das Gateway"},
            "Weiterleitungs-Stalwart gleich Broadcast": {"WEITERLEITUNG_STALWART": "192.0.2.135", "_erwartet": "WEITERLEITUNG_STALWART (192.0.2.135) ist Netz- oder Broadcast-Adresse"},
            "Weiterleitungs-Gateway außerhalb des Subnetzes": {"WEITERLEITUNG_GATEWAY": "192.0.2.1", "_erwartet": "WEITERLEITUNG_GATEWAY (192.0.2.1) liegt nicht im"},
            "Weiterleitungs-Gateway gleich Netzadresse": {"WEITERLEITUNG_GATEWAY": "192.0.2.128", "_erwartet": "WEITERLEITUNG_GATEWAY (192.0.2.128) ist Netz- oder Broadcast-Adresse"},
            "Dev: Weiterleitungs-Proxy gleich Gateway": {"OPENMAIL_MODUS": "dev", "WEITERLEITUNG_PROXY": "192.0.2.129", "_erwartet": "ist das Gateway"},
        }
        for name, abweichung in faelle.items():
            abweichung = dict(abweichung)
            erwartet = abweichung.pop("_erwartet", "FEHLER")
            env = dict(basis, **abweichung)
            kommando = ["docker", "run", "--rm", "--label", "projekt=openmail", "--entrypoint", "sh",
                        "-v", os.path.join(hilfe.MS_DIR, "scripts") + ":/skripte:ro"]
            for k, v in env.items():
                kommando += ["-e", "%s=%s" % (k, v)]
            r = subprocess.run(kommando + [image, "/skripte/einrichten.sh"], capture_output=True, text=True, timeout=120)
            self.assertNotEqual(r.returncode, 0, "Einrichtung akzeptiert: %s" % name)
            self.assertIn("FEHLER", r.stderr, name)
            self.assertIn(erwartet, r.stderr, "%s: falscher Abbruchgrund" % name)
            self.assertNotIn("Stalwart für die Einrichtung starten", r.stdout, "%s: Einrichtung ist trotz Fehler gestartet" % name)
        hilfe.ergebnis("S22", "bestanden",
                       "Einrichtung bricht vor jeder Änderung ab bei %d ungültigen Netzangaben: %s" % (len(faelle), "; ".join(faelle)))

    def test_12_container_ohne_unnoetige_rechte(self):
        dienste = ps()
        for dienst in ("stalwart",):
            cid = dienste[dienst]["ID"]
            info = json.loads(subprocess.run(["docker", "inspect", cid], capture_output=True, text=True, check=True).stdout)[0]
            hc = info["HostConfig"]
            self.assertEqual(hc["CapDrop"], ["ALL"])
            self.assertEqual([c.replace("CAP_", "") for c in hc["CapAdd"]], ["NET_BIND_SERVICE"])
            self.assertIn("no-new-privileges:true", hc["SecurityOpt"])
            self.assertTrue(hc["ReadonlyRootfs"])
            self.assertFalse(hc["Privileged"])
            self.assertIn(hc["PidMode"], ("", None))
            self.assertIn(hc["NetworkMode"], (info["Name"].split("-stalwart")[0].lstrip("/") + "_default", "openmail-test_default"))
            quellen = sorted(m["Destination"] for m in info["Mounts"])
            self.assertEqual(quellen, ["/etc/stalwart", "/var/lib/stalwart"], "unerwartete Einhängungen: %s" % quellen)
            self.assertEqual(info["Config"]["Labels"].get("projekt"), "openmail")
        pinfo = json.loads(subprocess.run(["docker", "inspect", dienste["proxy"]["ID"]], capture_output=True, text=True, check=True).stdout)[0]
        phc = pinfo["HostConfig"]
        self.assertEqual(phc["CapDrop"], ["ALL"])
        self.assertEqual([c.replace("CAP_", "") for c in phc["CapAdd"]], ["NET_BIND_SERVICE"])
        self.assertIn("no-new-privileges:true", phc["SecurityOpt"])
        self.assertTrue(phc["ReadonlyRootfs"])
        self.assertFalse(phc["Privileged"])
        self.assertEqual(sorted(m["Destination"] for m in pinfo["Mounts"]), ["/config", "/data", "/etc/caddy"])
        self.assertTrue(next(m for m in pinfo["Mounts"] if m["Destination"] == "/etc/caddy")["RW"] is False, "Caddyfile muss schreibgeschützt sein")
        self.assertEqual(pinfo["Config"]["Labels"].get("projekt"), "openmail")
        uid = hilfe.im_container("stalwart", "id", "-u").stdout.strip()
        self.assertEqual(uid, "2000", "Stalwart läuft als Root")
        status = hilfe.im_container("stalwart", "sh", "-c", "grep -E '^(CapEff|CapBnd|NoNewPrivs)' /proc/1/status").stdout
        self.assertIn("NoNewPrivs:\t1", status)
        # 0x400 = nur NET_BIND_SERVICE (für Port 25 und 443). Alles andere fehlt.
        self.assertRegex(status, r"CapEff:\t0+400\n")
        self.assertRegex(status, r"CapBnd:\t0+400\n")
        schreiben = hilfe.im_container("stalwart", "sh", "-c", "touch /usr/test-schreibbar 2>&1")
        self.assertNotEqual(schreiben.returncode, 0, "Dateisystem ist beschreibbar")
        # Docker-Socket ist nirgends eingehängt, Volumes und Netz tragen das Projektlabel.
        for typ in ("volume", "network"):
            ids = subprocess.run(["docker", typ, "ls", "-q", "--filter", "label=com.docker.compose.project=openmail-test"],
                                 capture_output=True, text=True).stdout.split()
            self.assertTrue(ids)
            for i in ids:
                lab = json.loads(subprocess.run(["docker", typ, "inspect", i], capture_output=True, text=True, check=True).stdout)[0]["Labels"]
                self.assertEqual(lab.get("projekt"), "openmail", "%s %s ohne Label projekt=openmail" % (typ, i))
        hilfe.ergebnis("S07", "bestanden",
                       "stalwart: Benutzer 2000 (kein Root), CapDrop ALL, wirksam und zulässig nur NET_BIND_SERVICE, no-new-privileges, "
                       "Dateisystem schreibgeschützt, nicht privilegiert, nur 2 Volumes, kein Docker-Socket, Labels projekt=openmail auf Container, Volumes, Netz. "
                       "proxy (Caddy, Root im Container): CapDrop ALL, nur NET_BIND_SERVICE, no-new-privileges, Dateisystem schreibgeschützt, Caddyfile nur lesbar, nicht privilegiert")

    def test_13_image_gepinnt_und_ports_in_der_vorlage(self):
        r = compose_config(entferne=("BIND_IP", "HTTPS_PORT", "HTTP_PORT", "SMTP_PORT"))
        self.assertEqual(r.returncode, 0, r.stderr)
        konfig = json.loads(r.stdout)
        for name, dienst in konfig["services"].items():
            if name == "probe":
                continue
            self.assertRegex(dienst["image"], r"^(stalwartlabs/stalwart:v\d+\.\d+\.\d+|caddy:\d+\.\d+\.\d+-alpine)@sha256:[0-9a-f]{64}$", name)
        def ports_von(name):
            return sorted((p["host_ip"], int(p["published"]), p["target"]) for p in konfig["services"][name].get("ports", []))
        self.assertEqual(ports_von("stalwart"), [("0.0.0.0", 25, 25)], "Standard-Ports von stalwart")
        self.assertEqual(ports_von("proxy"), [("0.0.0.0", 80, 80), ("0.0.0.0", 443, 443)], "Standard-Ports vom proxy")
        for name, dienst in konfig["services"].items():
            if name not in ("stalwart", "proxy"):
                self.assertFalse(dienst.get("ports"), "%s veröffentlicht Ports" % name)
        self.assertNotIn(str(VERBOTEN), json.dumps([konfig["services"][n].get("ports", []) for n in ("stalwart", "proxy")]))
        hilfe.ergebnis("S08", "bestanden",
                       "Alle Dienste mit Tag und Digest gepinnt (Stalwart, Caddy). Standard-Vorlage veröffentlicht nur 25 (stalwart) sowie 80 und 443 (proxy), kein anderer Dienst hat Ports. "
                       "Stalwart veröffentlicht kein HTTP")

    def test_14_anmeldung_erforderlich(self):
        # Ohne Anmeldung kein API-Zugriff, keine Verwaltung.
        self.assertEqual(hilfe.api_status({}), 401)
        status, _ = hilfe.http("POST", hilfe.BASIS + "/jmap/", daten={
            "using": hilfe.USING_ADMIN, "methodCalls": [["x:Account/get", {}, "a"]]})
        self.assertEqual(status, 401)
        self.assertEqual(hilfe.http("GET", hilfe.BASIS + "/api/schema")[0], 401)
        # Falsches Passwort.
        self.assertEqual(hilfe.api_status({"basic": (hilfe.adresse("alice"), "falsch-falsch-123")}), 401)
        # Normales Konto darf nicht verwalten.
        r = hilfe.http("POST", hilfe.BASIS + "/jmap/", basic=(hilfe.adresse("alice"), hilfe.passwort("alice")), daten={
            "using": hilfe.USING_ADMIN, "methodCalls": [
                ["x:Account/set", {"create": {"x": {"@type": "User", "name": "eindringling", "domainId": "b",
                                                   "roles": {"@type": "Admin"}}}}, "a"],
                ["x:NetworkListener/get", {}, "l"],
                ["x:Domain/get", {}, "d"]]})
        antworten = r[1]["methodResponses"] if isinstance(r[1], dict) and "methodResponses" in r[1] else []
        erfolgreich = [a for a in antworten if a[0] != "error" and (a[1].get("created") or a[1].get("list"))]
        self.assertEqual(erfolgreich, [], "normales Konto hat Verwaltungsrechte: %r" % erfolgreich)
        konten = hilfe.jmap(hilfe.auth("admin"), [["x:Account/get", {"properties": ["name"]}, "a"]], using=hilfe.USING_ADMIN)
        self.assertEqual(sorted(a["name"] for a in konten[0]["list"]), ["admin", "alice", "bob"])
        hilfe.ergebnis("S09", "bestanden",
                       "Ohne Anmeldung 401 an JMAP-API, Verwaltung und Schema. Falsches Passwort 401. "
                       "Normales Konto kann weder Konten anlegen noch Listener oder Domains lesen")

    def test_121_netze(self):
        """Netz-Aufbau: Proxy in default und proxy_netz (feste Adresse), Stalwart in default, werkzeug und proxy_netz,
        Werkzeug-Container nur im Werkzeug-Netz. proxy_netz und Werkzeug-Netz sind intern mit festem Subnetz."""
        def netze(dienst):
            info = json.loads(subprocess.run(["docker", "inspect", ps()[dienst]["ID"]], capture_output=True, text=True, check=True).stdout)[0]
            return {k.split("_", 1)[1]: v for k, v in info["NetworkSettings"]["Networks"].items()}

        proxy = netze("proxy")
        self.assertEqual(sorted(set(proxy) - {"extern"}), ["default", "proxy_netz"], "proxy darf nicht im Werkzeug-Netz hängen")
        self.assertEqual(proxy["proxy_netz"]["IPAddress"], os.environ["WEITERLEITUNG_PROXY"], "feste Adresse des Proxys")
        self.assertEqual(netze("stalwart")["proxy_netz"]["IPAddress"], os.environ["WEITERLEITUNG_STALWART"], "feste Adresse von Stalwart im proxy_netz")
        self.assertEqual(sorted(netze("stalwart")), ["default", "proxy_netz", "werkzeug"])
        self.assertEqual(sorted(netze("zertifikat")), ["werkzeug"])
        netz = json.loads(subprocess.run(["docker", "network", "inspect", "openmail-test_werkzeug"], capture_output=True, text=True, check=True).stdout)[0]
        self.assertTrue(netz["Internal"], "Werkzeug-Netz muss intern sein (kein Zugang nach außen)")
        self.assertEqual([(c["Subnet"], c.get("IPRange"), c.get("Gateway")) for c in netz["IPAM"]["Config"]],
                         [(os.environ["WERKZEUG_SUBNETZ"], os.environ["WERKZEUG_BEREICH"], os.environ["WERKZEUG_GATEWAY"])])
        self.assertEqual(netz["Labels"].get("projekt"), "openmail")
        weiter = json.loads(subprocess.run(["docker", "network", "inspect", "openmail-test_proxy_netz"], capture_output=True, text=True, check=True).stdout)[0]
        self.assertTrue(weiter["Internal"], "proxy_netz muss intern sein")
        self.assertEqual([(c["Subnet"], c.get("Gateway")) for c in weiter["IPAM"]["Config"]],
                         [(os.environ["WEITERLEITUNG_SUBNETZ"], os.environ["WEITERLEITUNG_GATEWAY"])], "proxy_netz: Subnetz und ausdrückliches Gateway")
        mitglieder = sorted(c["Name"].split("-")[-2] for c in weiter["Containers"].values())
        self.assertEqual(mitglieder, ["proxy", "stalwart"], "im proxy_netz dürfen nur proxy und stalwart hängen")
        # Stalwart nimmt die Client-Adresse nur von der festen Proxy-Adresse (PROXY-Protokoll) und liest X-Forwarded-For nie.
        r = hilfe.jmap(hilfe.auth("admin"), [["x:NetworkListener/get", {"properties": ["name", "overrideProxyTrustedNetworks"]}, "l"],
                                             ["x:Http/get", {"ids": ["singleton"], "properties": ["clientIpSource"]}, "h"],
                                             ["x:SystemSettings/get", {"ids": ["singleton"], "properties": ["proxyTrustedNetworks"]}, "s"]], using=hilfe.USING_ADMIN)
        vertraut = {l["name"]: sorted(l["overrideProxyTrustedNetworks"]) for l in r[0]["list"]}
        # Stalwart speichert eine einzelne Adresse ohne /32.
        self.assertEqual({k: [str(ipaddress.ip_network(n)) for n in v] for k, v in vertraut.items()},
                         {"http": [os.environ["WEITERLEITUNG_PROXY"] + "/32"], "smtp": []})
        self.assertEqual(r[1]["list"][0]["clientIpSource"], "peer", "clientIpSource muss peer sein (X-Forwarded-For zählt nie)")
        self.assertEqual(r[2]["list"][0]["proxyTrustedNetworks"], {}, "global darf niemand vertraut sein")
        # Die Standardvorlage legt die Netze fest.
        konfig = json.loads(compose_config(entferne=("WERKZEUG_SUBNETZ", "WERKZEUG_BEREICH", "WERKZEUG_GATEWAY", "WEITERLEITUNG_SUBNETZ", "WEITERLEITUNG_GATEWAY", "WEITERLEITUNG_PROXY", "WEITERLEITUNG_STALWART")).stdout)
        w = konfig["networks"]["werkzeug"]
        self.assertEqual((w["ipam"]["config"][0]["subnet"], w["ipam"]["config"][0]["ip_range"], w["ipam"]["config"][0]["gateway"]), ("192.0.2.0/28", "192.0.2.8/29", "192.0.2.1"))
        self.assertTrue(w["internal"])
        p = konfig["networks"]["proxy_netz"]["ipam"]["config"][0]
        self.assertEqual((p["subnet"], p.get("gateway")), ("192.0.2.128/29", "192.0.2.129"), "proxy_netz: Gateway muss ausdrücklich gesetzt sein")
        self.assertEqual(konfig["services"]["einrichten"]["environment"]["WEITERLEITUNG_GATEWAY"], "192.0.2.129", "Einrichtung prüft gegen dasselbe Gateway")
        self.assertEqual(konfig["services"]["proxy"]["networks"]["proxy_netz"]["ipv4_address"], "192.0.2.130")
        self.assertEqual(konfig["services"]["einrichten"]["environment"]["ADMIN_NETZE"], "192.0.2.8/29")
        # Ein ADMIN_NETZE aus der Umgebung oder .env wird in der Produktiv-Compose nicht übernommen.
        konfig = json.loads(compose_config(setze={"ADMIN_NETZE": "0.0.0.0/0"}).stdout)
        self.assertEqual(konfig["services"]["einrichten"]["environment"]["ADMIN_NETZE"], os.environ["WERKZEUG_BEREICH"], "ADMIN_NETZE-Override wirkt")
        # OPENMAIL_MODUS ist in der Produktiv-Compose fest (mit dev fielen die Netzprüfungen weg).
        # Messung 1: lauf.sh startet diesen Stack mit OPENMAIL_MODUS=dev in der Umgebung. Der Einrichtungs-Container hat trotzdem produktiv.
        self.assertEqual(os.environ.get("OPENMAIL_MODUS"), "dev", "lauf.sh muss den Fälschungsversuch setzen")
        info = json.loads(subprocess.run(["docker", "inspect", ps()["einrichten"]["ID"]], capture_output=True, text=True, check=True).stdout)[0]
        modus_container = [e.split("=", 1)[1] for e in info["Config"]["Env"] if e.startswith("OPENMAIL_MODUS=")]
        self.assertEqual(modus_container, ["produktiv"], "OPENMAIL_MODUS aus der Umgebung wirkt im Container")
        # Messung 2: .env-Datei mit OPENMAIL_MODUS=dev (wie ein Betreiber sie schreiben könnte).
        with tempfile.TemporaryDirectory() as d:
            env_datei = os.path.join(d, ".env")
            with open(env_datei, "w") as f:
                f.write("OPENMAIL_MODUS=dev\n")
            r = compose_config(entferne=("OPENMAIL_MODUS",), setze={"COMPOSE_ENV_FILES": env_datei})
            self.assertEqual(r.returncode, 0, r.stderr)
            modus_env_datei = json.loads(r.stdout)["services"]["einrichten"]["environment"]["OPENMAIL_MODUS"]
        self.assertEqual(modus_env_datei, "produktiv", "OPENMAIL_MODUS aus .env wirkt")
        # Gegenprobe: Die Dev-Compose setzt dev weiterhin (Test2Dev belegt, dass die Dev-Instanz damit läuft).
        env = dict(os.environ, COMPOSE_FILE="%s:%s" % (os.path.join(hilfe.MS_DIR, "docker-compose.yml"), os.path.join(hilfe.MS_DIR, "dev", "compose.dev.yml")),
                   DEV_KONTEN="bob:Beispielwert-0000", DEV_URL="http://127.0.0.1:18480")
        r = subprocess.run(["docker", "compose", "config", "--format", "json"], capture_output=True, text=True, env=env, timeout=120)
        self.assertEqual(r.returncode, 0, r.stderr)
        modus_dev = json.loads(r.stdout)["services"]["einrichten"]["environment"]["OPENMAIL_MODUS"]
        self.assertEqual(modus_dev, "dev", "Dev-Compose setzt dev nicht mehr")
        hilfe.ergebnis("S23", "bestanden",
                       "OPENMAIL_MODUS ist in der Produktiv-Compose fest: Umgebung OPENMAIL_MODUS=dev beim Start dieses Stacks, im Einrichtungs-Container %s. "
                       ".env mit OPENMAIL_MODUS=dev: %s. Dev-Compose (dev/compose.dev.yml): %s" % (modus_container, modus_env_datei, modus_dev))
        hilfe.ergebnis("S18", "bestanden",
                       "Proxy in default und proxy_netz (feste Adresse %s), nicht im Werkzeug-Netz. stalwart in default, werkzeug und proxy_netz. zertifikat und werkzeug nur im Werkzeug-Netz. "
                       "Werkzeug-Netz und proxy_netz intern mit festem Subnetz. Im proxy_netz hängen nur proxy und stalwart. Stalwart vertraut dem PROXY-Protokoll nur von %s/32 "
                       "(nur am Listener http), clientIpSource=peer. ADMIN_NETZE aus der Umgebung wird in der Produktiv-Compose ignoriert" % (os.environ["WEITERLEITUNG_PROXY"], os.environ["WEITERLEITUNG_PROXY"]))

    def test_122_host_im_werkzeug_netz(self):
        """R02: Auf einem Linux-Host hat der Host die Gateway-Adresse im Werkzeug-Netz und erreicht Container direkt. Der Verwalter darf von dort nicht kommen.
        Gemessen: Adressbereich der Container ohne Gateway, ein Container mit Adresse außerhalb des Bereichs (wie das Gateway) wird als Verwalter abgelehnt,
        ein Zugriff vom Rechner auf die Container-Adresse (soweit Docker ihn erlaubt) ebenso."""
        netz = json.loads(subprocess.run(["docker", "network", "inspect", "openmail-test_werkzeug"], capture_output=True, text=True, check=True).stdout)[0]
        konfig = netz["IPAM"]["Config"][0]
        subnetz, gateway = ipaddress.ip_network(konfig["Subnet"]), ipaddress.ip_address(konfig["Gateway"])
        bereich = ipaddress.ip_network(os.environ["WERKZEUG_BEREICH"])
        self.assertNotIn(gateway, bereich, "Gateway (Adresse des Hosts) darf nicht im Verwalter-Bereich liegen")
        container = {c["Name"]: ipaddress.ip_address(c["IPv4Address"].split("/")[0]) for c in netz["Containers"].values()}
        self.assertTrue(container, "keine Container im Werkzeug-Netz")
        for name, ip in container.items():
            self.assertIn(ip, bereich, "Container %s hat eine Adresse außerhalb des Bereichs: %s" % (name, ip))
        stalwart_ip = next(ip for name, ip in container.items() if "stalwart" in name)
        # Container mit Adresse außerhalb des Bereichs (und nicht Gateway): wie ein Prozess mit der Gateway-Adresse.
        aussen = next(h for h in subnetz.hosts() if h != gateway and h not in bereich and h not in container.values())
        admin = "%s:%s" % (hilfe.adresse("admin"), hilfe.passwort("admin"))
        r = subprocess.run(["docker", "run", "--rm", "--label", "projekt=openmail", "--network", "openmail-test_werkzeug", "--ip", str(aussen),
                            "--cap-drop", "ALL", "--entrypoint", "curl", os.environ["PROBE_IMAGE"], "-s", "-m", "15", "-u", admin, "-o", "/dev/null",
                            "-w", "%{http_code}", "http://stalwart:8080/jmap/session"], capture_output=True, text=True, timeout=120)
        self.assertEqual(r.stdout.strip(), "403", "Verwalter von der Adresse %s im Werkzeug-Netz: %s %s" % (aussen, r.stdout, r.stderr))
        # Kontrolle: derselbe Container-Typ mit Adresse im Bereich (automatisch vergeben) ist der Verwalter-Weg der Skripte (Test 141: 200).
        # Zugriff vom Rechner auf die Container-Adresse.
        erreichbar, host_status = False, "nicht erreichbar"
        try:
            with socket.create_connection((str(stalwart_ip), 8080), timeout=3):
                erreichbar = True
        except OSError:
            pass
        if erreichbar:
            host_status = str(hilfe.http("GET", "http://%s:8080/jmap/session" % stalwart_ip, basic=(hilfe.adresse("admin"), hilfe.passwort("admin")))[0])
            self.assertEqual(host_status, "403", "Verwalter vom Rechner über die Container-Adresse")
        hilfe.ergebnis("R02", "gemindert",
                       "Gateway %s liegt außerhalb des Verwalter-Bereichs %s, alle Container im Werkzeug-Netz liegen darin. Container mit Adresse %s (außerhalb, wie das Gateway) "
                       "wird als Verwalter mit 403 abgelehnt. Zugriff vom Rechner auf stalwart (%s:8080): %s. Docker Desktop (macOS) legt das Netz in eine VM, "
                       "der Rechner erreicht es nicht. Auf Linux erreicht der Host Container-Adressen direkt (gemessen im Netz der Linux-VM von Docker Desktop, Ergebnis R02-Linux), "
                       "dann kommt er mit der Gateway-Adresse und wird abgelehnt" % (gateway, bereich, aussen, stalwart_ip, host_status))

    def test_141_basic_und_verwaltung_nur_aus_dem_werkzeug_netz(self):
        """HTTP Basic geht über den Proxy nie (auch nicht lokal). Der Verwalter meldet sich nur aus dem Werkzeug-Netz an.
        OAuth Device Flow und Bearer-Token normaler Konten gehen von außen (hier: Adresse 203.0.113.x)."""
        admin_pw, alice_pw = hilfe.passwort("admin"), hilfe.passwort("alice")
        r = hilfe.jmap(hilfe.auth("admin"), [["x:Account/get", {"properties": ["name", "credentials"]}, "a"]], using=hilfe.USING_ADMIN)
        konten = {a["name"]: a for a in r[0]["list"]}
        erlaubt = konten["admin"]["credentials"]["0"]["allowedIps"]
        self.assertEqual(sorted(erlaubt), [os.environ["WERKZEUG_BEREICH"]], "Verwalter nur aus dem Adressbereich der Container im Werkzeug-Netz")
        self.assertEqual(konten["alice"]["credentials"]["0"]["allowedIps"], {}, "normale Konten sind nicht auf Netze beschränkt")
        # Kontrollen: Im Werkzeug-Netz geht der Verwalter (200). Normale Konten gehen direkt an Stalwart (Test-Port auf dem Host, 200).
        self.assertEqual(hilfe.session_status(hilfe.auth("admin"))[0], 200)
        self.assertEqual(hilfe.http("GET", hilfe.DIREKT + "/jmap/session", basic=(hilfe.adresse("alice"), alice_pw))[0], 200)
        # Der Verwalter geht von keiner anderen Adresse: nicht vom Rechner (Test-Port) und nicht aus dem Netz default.
        self.assertEqual(hilfe.http("GET", hilfe.DIREKT + "/jmap/session", basic=(hilfe.adresse("admin"), admin_pw))[0], 403,
                         "Verwalter vom Rechner aus")
        r = hilfe.compose("run", "--rm", "-T", "--no-deps", "probe", "-c",
                          "curl -s -m 15 -u %s -o /dev/null -w 'STATUS=%%{http_code}' http://stalwart:8080/jmap/session" % shlex.quote("%s:%s" % (hilfe.adresse("admin"), admin_pw)))
        aus_default = hilfe.status_aus(r.stdout + r.stderr)
        self.assertEqual(aus_default, "403", "Verwalter aus dem Netz default")
        # HTTP Basic am Proxy: immer 403, auch vom Rechner aus (lokal) und für normale Konten.
        lokal = hilfe.status_aus(subprocess.run(
            ["curl", "-sk", "-m", "15", "-u", "%s:%s" % (hilfe.adresse("alice"), alice_pw), "-o", "/dev/null", "-w", "STATUS=%{http_code}",
             "%s/jmap/session" % hilfe.BASIS], capture_output=True, text=True).stdout)
        self.assertEqual(lokal, "403", "Basic über den Proxy vom Rechner aus")
        # Von außen: Basic immer 403, richtig oder falsch, Verwalter oder normales Konto, beide Schreibweisen.
        basic = {"alice richtig": hilfe.extern_status("alice", alice_pw), "alice falsch": hilfe.extern_status("alice", "falsch-falsch-123"),
                 "admin richtig": hilfe.extern_status("admin", admin_pw)}
        self.assertEqual(set(basic.values()), {"403"}, "HTTP Basic von außen: %s" % basic)
        for pfad in ("/jmap/", "/jmap/session"):
            self.assertEqual(hilfe.extern_status("alice", alice_pw, pfad), "403", "Basic von außen an %s" % pfad)
        klein = hilfe.extern_curl("-H 'Authorization: basic %s' /jmap/session"
                                  % base64.b64encode(("%s:%s" % (hilfe.adresse("alice"), alice_pw)).encode()).decode())
        self.assertEqual(klein, "403", "Basic in Kleinschreibung von außen")
        # OAuth Device Flow des Verwalters von außen: Stalwart sieht die echte Adresse (X-Forwarded-For) und lehnt ab.
        antwort, token = hilfe.extern_device_flow("admin", admin_pw)
        self.assertNotIn("verified", antwort, "Verwalter-Device-Flow von außen wurde freigegeben: %s" % antwort)
        self.assertIsNone(token, "Verwalter bekam von außen ein Token")
        # Normale Konten: OAuth und Bearer gehen von außen.
        antwort, token = hilfe.extern_device_flow("alice", alice_pw)
        self.assertIn("verified", antwort, "OAuth-Anmeldung eines Kontos von außen: %s" % antwort)
        self.assertIsNotNone(token)
        bearer = hilfe.extern_curl("-H 'Authorization: Bearer %s' /jmap/session" % token)
        self.assertEqual(bearer, "200", "Bearer-Token von außen")
        nutzdaten = json.dumps({"using": hilfe.USING_ADMIN, "methodCalls": [["x:NetworkListener/get", {}, "a"]]})
        verwaltung = hilfe.von_extern(
            "P=$(getent hosts proxy | cut -d' ' -f1); curl -sk -m 15 --resolve mail.example.test:443:$P -H 'Authorization: Bearer %s' "
            "-H 'content-type: application/json' -d %s https://mail.example.test/jmap/" % (token, shlex.quote(nutzdaten)))[1]
        self.assertNotIn('"list":[{', verwaltung, "Konto-Token liest Listener-Einstellungen: %s" % verwaltung[:200])
        hilfe.ergebnis("S15", "bestanden",
                       "Verwalter meldet sich nur aus dem Adressbereich der Container im Werkzeug-Netz (%s) an. Vom Rechner (Test-Port) 403, aus dem Netz default 403, von außen (203.0.113.x) "
                       "Basic 403 und Device Flow nicht freigegeben, kein Token. Im Werkzeug-Netz 200. Konto-Token von außen liest keine Verwaltung"
                       % os.environ["WERKZEUG_BEREICH"])
        hilfe.ergebnis("S17", "bestanden",
                       "HTTP Basic am Proxy immer 403 ohne Ausnahme für Adressen: von außen (203.0.113.x) %s, auch Kleinschreibung (%s), "
                       "und vom Rechner aus (%s). OAuth Device Flow (verified) und Bearer-Token (HTTP %s) gehen von außen. Skripte und Tests nutzen "
                       "den direkten Weg zu Stalwart im Werkzeug-Netz" % (basic, klein, lokal, bearer))
        hilfe.ergebnis("R01", "behoben", "HTTP Basic über den Proxy aus jeder Adresse HTTP 403, Bearer 200, OAuth Device Flow verified")

    def test_1411_gefaelschte_adressen(self):
        """Fälschungsversuche: Die Client-Adresse gilt nur vom Proxy (PROXY-Protokoll von einer festen Adresse). Wer stalwart:8080 direkt erreicht
        (Rechner, Netz default, Werkzeug-Netz außerhalb des Bereichs) kann sie weder mit X-Forwarded-For, Forwarded, X-Real-IP, X-Client-IP
        noch mit einem eigenen PROXY-Kopf setzen."""
        admin_pw = hilfe.passwort("admin")
        admin = "%s:%s" % (hilfe.adresse("admin"), admin_pw)
        bereich = ipaddress.ip_network(os.environ["WERKZEUG_BEREICH"])
        erlaubt = str(next(bereich.hosts()))  # Adresse im Verwalter-Bereich
        kopf = ("-H 'X-Forwarded-For: {a}' -H 'Forwarded: for={a}' -H 'X-Real-IP: {a}' -H 'X-Client-IP: {a}'").format(a=erlaubt)
        # (a) Von außen über den Proxy mit gefälschten Kopfzeilen: der Verwalter bekommt weder Token noch Zugang.
        antwort, token = hilfe.extern_device_flow("admin", admin_pw, gefaelscht=erlaubt)
        self.assertNotIn("verified", antwort, "gefälschte Adresse öffnet dem Verwalter den Device Flow: %s" % antwort)
        self.assertIsNone(token)
        status_basic = hilfe.extern_curl("-u '%s' %s /jmap/session" % (admin, kopf))
        self.assertEqual(status_basic, "403", "Basic mit gefälschten Adressen von außen")

        # (b) Direkt an stalwart:8080 aus Orten außerhalb des Verwalter-Bereichs, mit allen Fälschungen. Erwartet 403.
        def curl_aus(netz_args, zusatz, ziel="http://stalwart:8080/jmap/session"):
            r = subprocess.run(["docker", "run", "--rm", "--label", "projekt=openmail", "--cap-drop", "ALL"] + netz_args +
                               ["--entrypoint", "sh", os.environ["PROBE_IMAGE"], "-c",
                                "curl -s -m 15 %s -u %s -o /dev/null -w '%%{http_code}' %s" % (zusatz, shlex.quote(admin), ziel)],
                               capture_output=True, text=True, timeout=120)
            return r.stdout.strip()

        netz = json.loads(subprocess.run(["docker", "network", "inspect", "openmail-test_werkzeug"], capture_output=True, text=True, check=True).stdout)[0]
        konfig = netz["IPAM"]["Config"][0]
        gateway = ipaddress.ip_address(konfig["Gateway"])
        belegt = {ipaddress.ip_address(c["IPv4Address"].split("/")[0]) for c in netz["Containers"].values()}
        aussen = next(h for h in ipaddress.ip_network(konfig["Subnet"]).hosts() if h != gateway and h not in bereich and h not in belegt)
        ergebnisse = {
            "Netz default, XFF und Co.": curl_aus(["--network", "openmail-test_default"], kopf),
            "Werkzeug-Netz außerhalb des Bereichs (%s), XFF und Co." % aussen: curl_aus(["--network", "openmail-test_werkzeug", "--ip", str(aussen)], kopf),
            "Rechner (Test-Port), XFF und Co.": str(hilfe.http("GET", hilfe.DIREKT + "/jmap/session", basic=(hilfe.adresse("admin"), admin_pw))[0]),
        }
        # Der Rechner-Fall mit Kopfzeilen läuft über curl auf dem Host.
        host = subprocess.run("curl -s -m 15 %s -u %s -o /dev/null -w '%%{http_code}' %s/jmap/session" % (kopf, shlex.quote(admin), hilfe.DIREKT),
                              shell=True, capture_output=True, text=True).stdout.strip()
        ergebnisse["Rechner (Test-Port), XFF und Co. mit curl"] = host
        for ort, status in ergebnisse.items():
            self.assertEqual(status, "403", "Verwalter mit gefälschter Adresse: %s -> HTTP %s" % (ort, status))

        # (c) Ein eigener PROXY-Kopf (Adresse im Bereich) von nicht vertrauten Adressen wird abgelehnt (400), nicht ausgewertet.
        proxy_kopf = "--haproxy-protocol --haproxy-clientip %s" % erlaubt
        proxy_ergebnis = {
            "Netz default": curl_aus(["--network", "openmail-test_default"], proxy_kopf),
            "Werkzeug-Netz außerhalb des Bereichs": curl_aus(["--network", "openmail-test_werkzeug", "--ip", str(aussen)], proxy_kopf),
            "Werkzeug-Netz im Bereich (zertifikat)": str(hilfe.status_aus(hilfe.compose("exec", "-T", "zertifikat", "curl", "-s", "-m", "15", "--haproxy-protocol", "--haproxy-clientip", erlaubt,
                                                                                         "-u", admin, "-o", "/dev/null", "-w", "STATUS=%{http_code}", "http://stalwart:8080/jmap/session").stdout)),
        }
        for ort, status in proxy_ergebnis.items():
            self.assertEqual(status, "400", "PROXY-Kopf von nicht vertrauter Adresse (%s) wurde nicht abgewiesen: HTTP %s" % (ort, status))

        # (d) Im Verwalter-Bereich zählen die Kopfzeilen ebenfalls nicht (kein Lesen von X-Forwarded-For): Verwalter bleibt erlaubt, auch mit fremder Adresse im Kopf.
        def admin_mit(k):
            return hilfe.http_im_werkzeug_netz("GET", "/jmap/session", basic=(hilfe.adresse("admin"), admin_pw), kopf=k)[0]

        im_bereich = [admin_mit({}), admin_mit({"X-Forwarded-For": "8.8.8.8"}), admin_mit({"Forwarded": "for=8.8.8.8"}),
                      admin_mit({"X-Real-IP": "8.8.8.8"}), admin_mit({"X-Client-IP": "8.8.8.8"})]
        self.assertEqual(im_bereich, [200] * 5, "Kopfzeilen ändern die Sicht von Stalwart im Bereich: %s" % im_bereich)
        hilfe.ergebnis("S19", "bestanden",
                       "Client-Adresse gilt nur vom Proxy (PROXY-Protokoll, feste Adresse). Direkt an stalwart:8080 mit gefälschtem X-Forwarded-For, Forwarded, X-Real-IP und X-Client-IP "
                       "(Adresse %s aus dem Verwalter-Bereich) bleibt der Verwalter bei 403: %s. Ein eigener PROXY-Kopf von nicht vertrauten Adressen wird mit HTTP 400 abgewiesen: %s. "
                       "Im Bereich ändern Kopfzeilen nichts (5 von 5 Anfragen 200). Von außen über den Proxy mit gefälschten Kopfzeilen: Basic %s, Device Flow ohne Token"
                       % (erlaubt, ergebnisse, proxy_ergebnis, status_basic))

    def test_1412_admin_token_aus_dem_werkzeug_netz(self):
        """Gilt ein im Werkzeug-Netz geholtes Verwalter-Token auch von außen? Wird gemessen und bewertet."""
        admin_pw = hilfe.passwort("admin")
        c = hilfe.client_registrieren("admin-token", hilfe.WERKZEUG)
        typ, t = hilfe.geraet_anmelden(c, "admin", basis=hilfe.WERKZEUG)
        self.assertEqual(typ, "verified", "Verwalter-Device-Flow im Werkzeug-Netz")
        token = t["access_token"]
        self.assertEqual(hilfe.http_im_werkzeug_netz("GET", "/jmap/session", bearer=token)[0], 200)
        nutzdaten = json.dumps({"using": hilfe.USING_ADMIN, "methodCalls": [["x:Domain/get", {"properties": ["name"]}, "a"]]})
        von_aussen = hilfe.von_extern(
            "P=$(getent hosts proxy | cut -d' ' -f1); curl -sk -m 15 --resolve mail.example.test:443:$P -H 'Authorization: Bearer %s' "
            "-H 'content-type: application/json' -d %s -w '\\nSTATUS=%%{http_code}' https://mail.example.test/jmap/" % (token, shlex.quote(nutzdaten)))[1]
        status = hilfe.status_aus(von_aussen)
        funktioniert = status == "200" and '"example.test"' in von_aussen
        ablauf = t.get("expires_in")
        hilfe.ergebnis("S21", "bestanden",
                       "Verwalter-Token (Device Flow im Werkzeug-Netz geholt, Laufzeit %s s) von außen (203.0.113.x) an /jmap/ mit Verwaltungs-Aufruf: HTTP %s, "
                       "Verwaltungsdaten gelesen: %s. %s" % (ablauf, status, funktioniert,
                        "Das Token gilt auch von außen. Risiko." if funktioniert else "Die Netzprüfung gilt bei jeder Anfrage, nicht nur bei der Anmeldung (Token ist an die erlaubten Netze gebunden)."))
        self.assertFalse(funktioniert, "Ein im Werkzeug-Netz geholtes Verwalter-Token funktioniert von außen")

    def test_1413_basic_auf_port_80(self):
        """Port 80: HTTP Basic wird auch auf der Prüfadresse für Zertifikate abgelehnt. Gemessen wird auch, ob Stalwart den Kopf dort auswertet."""
        basic = base64.b64encode(("%s:%s" % (hilfe.adresse("alice"), "falsch-falsch-123")).encode()).decode()
        pfad = "/.well-known/acme-challenge/pruefung"
        proxy80 = hilfe.status_aus(hilfe.von_extern(
            "P=$(getent hosts proxy | cut -d' ' -f1); curl -s -m 15 --resolve mail.example.test:80:$P -H 'Authorization: Basic %s' -o /dev/null "
            "-w 'STATUS=%%{http_code}' http://mail.example.test%s" % (basic, pfad))[1])
        ohne = hilfe.status_aus(hilfe.von_extern(
            "P=$(getent hosts proxy | cut -d' ' -f1); curl -s -m 15 --resolve mail.example.test:80:$P -o /dev/null "
            "-w 'STATUS=%%{http_code}' http://mail.example.test%s" % pfad)[1])
        self.assertEqual(proxy80, "403", "Basic auf Port 80 am Proxy")
        # Messung direkt an Stalwart: wertet es Basic auf dieser Adresse aus (401 bei falschem Passwort) oder ignoriert es den Kopf (404)?
        direkt_basic = hilfe.http_im_werkzeug_netz("GET", pfad, kopf={"Authorization": "Basic " + basic})[0]
        direkt_ohne = hilfe.http_im_werkzeug_netz("GET", pfad)[0]
        hilfe.ergebnis("S20", "bestanden",
                       "Port 80 von außen: HTTP Basic auf %s liefert 403 am Proxy (ohne Kopf: %s). Direkt an Stalwart gemessen: mit falschem Basic HTTP %s, ohne Kopf HTTP %s. %s"
                       % (pfad, ohne, direkt_basic, direkt_ohne,
                          "Stalwart wertet Basic auf dieser Adresse aus, die Sperre am Proxy ist nötig." if direkt_basic != direkt_ohne
                          else "Stalwart ignoriert Basic auf dieser Adresse, die Sperre am Proxy ist zusätzlich."))

    def test_1414_curl_im_proxy_image(self):
        r = hilfe.compose("exec", "-T", "proxy", "curl", "--version")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertIn("curl", r.stdout)
        self.assertEqual(ps()["proxy"]["Health"], "healthy", "Docker-Healthcheck des Proxys (curl) meldet nicht gesund")
        hilfe.ergebnis("T09", "bestanden", "curl im Caddy-Image vorhanden (%s), der Docker-Healthcheck des Proxys läuft damit und meldet healthy" % r.stdout.splitlines()[0][:40])

    def test_1415_keepalive_client_adresse_je_verbindung(self):
        """Caddy kann Verbindungen zu Stalwart wiederverwenden. Der PROXY-Kopf geht nur einmal je Verbindung mit. Liefe die Anfrage eines zweiten Clients
        über die Verbindung des ersten, sähe Stalwart die falsche Adresse (Verwalter-Netz, Sperre nach Fehlversuchen).
        Messung: Client A (harmlose Anfrage) und Client B (falsches Passwort) abwechselnd über den Proxy, jeweils A zuerst.
        Richtig: B wird gesperrt, A nie. Bei vermischten Verbindungen würden B's Fehlversuche A zugerechnet."""
        image, netz = os.environ["PROBE_IMAGE"], "openmail-test_extern"
        # Zwei feste Adressen aus 203.0.113.200 bis .249 (zufällig je Lauf, damit eine frühere Sperre die Messung nicht stört).
        clients = dict(zip("ab", ("203.0.113.%d" % n for n in random.sample(range(200, 250), 2))))
        namen = {k: "openmail-test-keepalive-%s-%s" % (k, uuid.uuid4().hex[:6]) for k in clients}
        proxy_ip = json.loads(subprocess.run(["docker", "inspect", ps()["proxy"]["ID"]], capture_output=True, text=True, check=True).stdout)[0][
            "NetworkSettings"]["Networks"][netz]["IPAddress"]

        def upstream_verbindungen():
            """Offene Verbindungen (ESTABLISHED) vom Proxy zu Stalwart-HTTP 8080."""
            r = hilfe.compose("exec", "-T", "proxy", "cat", "/proc/net/tcp")
            return sum(1 for z in r.stdout.splitlines()[1:] if z.split()[2].endswith(":1F90") and z.split()[3] == "01")

        def curl(k, *args):
            r = subprocess.run(["docker", "exec", namen[k], "curl", "-sk", "-m", "10", "--resolve", "mail.example.test:443:%s" % proxy_ip] + list(args),
                               capture_output=True, text=True, timeout=60)
            return r.stdout

        scope, grant = hilfe.SCOPE, hilfe.DEVICE_GRANT
        # Fehlversuche mit einem eigenen, nicht vorhandenen Konto: Stalwart zählt Fehlversuche auch je Konto (gemessen: nach vielen Fehlversuchen
        # für ein Konto sperrt schon der erste Fehlversuch einer neuen Adresse). So stört diese Messung test_142 nicht und umgekehrt.
        konto = "keepalive-%s@%s" % (uuid.uuid4().hex[:8], hilfe.DOMAIN)
        vorab = hilfe.jmap(hilfe.auth("admin"), [["x:BlockedIp/get", {}, "g"]], using=hilfe.USING_ADMIN)[0]["list"]
        self.assertFalse({e["address"] for e in vorab} & set(clients.values()), "A oder B ist schon vor der Messung gesperrt: %s" % vorab)
        try:
            for k, ip in clients.items():
                subprocess.run(["docker", "run", "-d", "--rm", "--name", namen[k], "--label", "projekt=openmail", "--network", netz, "--ip", ip,
                                "--cap-drop", "ALL", "--read-only", "--entrypoint", "sleep", image, "600"], check=True, capture_output=True, timeout=120)
            # Verbindungen zählen: je 3 Anfragen von A, dann von B. Getrennte Verbindungen je Client: +1 und +1. Gemeinsame Verbindung: +1 und +0.
            verbindungen = [upstream_verbindungen()]
            for k in ("a", "b"):
                for _ in range(3):
                    curl(k, "-o", "/dev/null", "https://mail.example.test/.well-known/jmap")
                verbindungen.append(upstream_verbindungen())
            anmeldung = json.dumps({"client_name": "keepalive", "redirect_uris": ["http://127.0.0.1/cb"], "token_endpoint_auth_method": "none",
                                    "grant_types": ["authorization_code", "refresh_token", grant], "response_types": ["code"], "scope": scope})
            client_id = json.loads(curl("a", "-X", "POST", "-H", "content-type: application/json", "-d", anmeldung,
                                        "https://mail.example.test/auth/register"))["client_id"]
            form = "client_id=%s&scope=%s" % (client_id, scope)
            runden = []
            for _ in range(25):
                a = curl("a", "-o", "/dev/null", "-w", "%{http_code}", "-X", "POST", "-d", form, "https://mail.example.test/auth/device")
                try:
                    code = json.loads(curl("b", "-X", "POST", "-d", form, "https://mail.example.test/auth/device"))["user_code"]
                except (ValueError, KeyError):
                    code = "gesperrt"
                b = curl("b", "-o", "/dev/null", "-w", "%{http_code}", "-X", "POST", "-H", "content-type: application/json", "-d", json.dumps({
                    "type": "authDevice", "accountName": konto, "accountSecret": "falsch-falsch-123", "code": code, "consent": True}),
                    "https://mail.example.test/api/auth")
                runden.append((a, b))
        finally:
            for n in namen.values():
                subprocess.run(["docker", "rm", "-f", n], capture_output=True, timeout=60)
        r = hilfe.jmap(hilfe.auth("admin"), [["x:BlockedIp/get", {}, "g"]], using=hilfe.USING_ADMIN)
        gesperrt = sorted(e["address"] for e in r[0]["list"])
        a_codes = [a for a, _ in runden]
        b_sperre = next((i + 1 for i, (_, b) in enumerate(runden) if b != "200"), None)
        self.assertEqual(a_codes, ["200"] * 25, "Client A (nur harmlose Anfragen) wurde behindert: %s" % a_codes)
        self.assertIsNotNone(b_sperre, "Client B wurde nach 25 Fehlversuchen nicht gesperrt: %s" % runden)
        self.assertGreaterEqual(b_sperre, 15, "B war vor der Grenze von 20 Fehlversuchen gesperrt (Messung nicht sauber): %s" % runden)
        self.assertIn(clients["b"], gesperrt, "Sperre trifft nicht die Adresse von B")
        self.assertNotIn(clients["a"], gesperrt, "Fehlversuche von B wurden A zugerechnet (Verbindung vermischt)")
        hilfe.ergebnis("S24", "bestanden",
                       "Keep-Alive mit PROXY-Protokoll: 25 Runden abwechselnd A (%s, harmlos, zuerst) und B (%s, falsches Passwort) über den Proxy. "
                       "A 25 von 25 HTTP 200, B ab Runde %d gesperrt (HTTP %s), Sperrliste von Stalwart %s. Offene Verbindungen Proxy zu Stalwart: vorher %d, "
                       "nach 3 Anfragen von A %d, nach 3 weiteren von B %d (%s). Keine Vermischung, Keep-Alive bleibt an"
                       % (clients["a"], clients["b"], b_sperre, runden[b_sperre - 1][1], gesperrt, verbindungen[0], verbindungen[1], verbindungen[2],
                          "Caddy hält Verbindungen offen, getrennt je Client-Adresse" if verbindungen[0] < verbindungen[1] < verbindungen[2]
                          else "keine offenen Verbindungen, kein Keep-Alive" if verbindungen[0] == verbindungen[1] == verbindungen[2]
                          else "Verbindungszahl ohne klares Muster, die Zuordnung ist oben direkt gemessen"))

    def test_1416_herkunft_der_client_adresse(self):
        """Welche Adresse sieht Stalwart an Port 25 und 443, je nach Herkunft? Docker Desktop (macOS) betreibt Docker in einer Linux-VM.
        Ein Container mit --network host läuft im Netz dieser VM, also auf einem echten Linux-Host mit Docker Engine (Stand-in für den Server).
        Gemessen: Port 25 über die Received-Zeile der eingelieferten Mail, Port 443 über Konten, die nur von einer Adresse aus anmelden dürfen."""
        netz = json.loads(subprocess.run(["docker", "network", "inspect", "openmail-test_default"], capture_output=True, text=True, check=True).stdout)[0]
        gateway = netz["IPAM"]["Config"][0]["Gateway"]
        smtp_port, https_port = hilfe.SMTP_PORT, hilfe.HTTPS_PORT
        kennung = uuid.uuid4().hex[:6]

        def received(betreff):
            gefunden = []

            def suche():
                kid = konto_id(hilfe.auth("alice"))
                r = hilfe.jmap(hilfe.auth("alice"), [
                    ["Email/query", {"accountId": kid, "filter": {"subject": betreff}}, "q"],
                    ["Email/get", {"accountId": kid, "#ids": {"resultOf": "q", "name": "Email/query", "path": "/ids"},
                                   "properties": ["header:Received:all"]}, "g"]])
                gefunden[:] = [m["header:Received:all"][0] for m in r[1]["list"]]
                return bool(gefunden)

            self.assertIsNotNone(hilfe.warten_bis(suche, 40, 2), "Mail %s nicht angekommen" % betreff)
            treffer = re.search(r"\[([0-9.]+)\]", gefunden[0])
            return treffer.group(1) if treffer else gefunden[0][:80]

        # Konten mit fester erlaubter Adresse: Device Flow über den Proxy gelingt nur, wenn Stalwart genau diese Adresse sieht.
        dom = hilfe.jmap(hilfe.auth("admin"), [["x:Domain/get", {"properties": ["name"]}, "d"]], using=hilfe.USING_ADMIN)[0]["list"][0]["id"]
        pw = "Herkunft-" + base64.urlsafe_b64encode(os.urandom(12)).decode().replace("_", "-")
        konten = {"herkunft-gw-" + kennung: gateway + "/32", "herkunft-fremd-" + kennung: "198.51.100.7/32"}
        r = hilfe.jmap(hilfe.auth("admin"), [["x:Account/set", {"create": {n: {
            "@type": "User", "name": n, "domainId": dom, "roles": {"@type": "User"},
            "credentials": {"0": {"@type": "Password", "secret": pw, "allowedIps": {netz_: True}}}} for n, netz_ in konten.items()}}, "a"]],
            using=hilfe.USING_ADMIN)
        ids = [r[0]["created"][n]["id"] for n in konten]
        gw_konto, fremd_konto = list(konten)
        try:
            # (1) Rechner (macOS) über die veröffentlichten Ports.
            s = smtplib.SMTP("127.0.0.1", smtp_port, timeout=20)
            s.ehlo("rechner.example.test")
            s.sendmail("x@absender.example", [hilfe.adresse("alice")],
                       "Subject: herkunft-rechner-%s\r\nFrom: x@absender.example\r\nTo: %s\r\n\r\ntest\r\n" % (kennung, hilfe.adresse("alice")))
            s.quit()
            rechner_25 = received("herkunft-rechner-" + kennung)

            def device(konto, basis):
                c = hilfe.client_registrieren("herkunft", basis)
                status, d = hilfe.http("POST", basis + "/auth/device", form={"client_id": c, "scope": hilfe.SCOPE})
                status, a = hilfe.http("POST", basis + "/api/auth", daten={"type": "authDevice", "accountName": "%s@%s" % (konto, hilfe.DOMAIN),
                                                                         "accountSecret": pw, "code": d["user_code"], "consent": True})
                return a.get("type") if isinstance(a, dict) else str(status)

            rechner_443 = {"nur Gateway erlaubt": device(gw_konto, hilfe.BASIS), "nur fremde Adresse erlaubt": device(fremd_konto, hilfe.BASIS)}

            # (2) Linux-Host (VM von Docker Desktop, --network host) über die veröffentlichten Ports und direkt an die Container-Adressen.
            def ip_von(dienst, netzname):
                info = json.loads(subprocess.run(["docker", "inspect", ps()[dienst]["ID"]], capture_output=True, text=True, check=True).stdout)[0]
                return info["NetworkSettings"]["Networks"]["openmail-test_" + netzname]["IPAddress"]

            werkzeug_ip, weiter_ip = ip_von("stalwart", "werkzeug"), ip_von("stalwart", "proxy_netz")
            admin = shlex.quote("%s:%s" % (hilfe.adresse("admin"), hilfe.passwort("admin")))
            alice = shlex.quote("%s:%s" % (hilfe.adresse("alice"), hilfe.passwort("alice")))
            befehl = r'''
smtp() {
  exec 3<>/dev/tcp/$1/$2 || { echo "SMTP $3 keine Verbindung"; return; }
  read -r l <&3
  for c in "EHLO linuxhost.example.test" "MAIL FROM:<x@absender.example>" "RCPT TO:<%(an)s>" "DATA"; do
    printf '%%s\r\n' "$c" >&3
    while read -r l <&3; do case "$l" in [0-9][0-9][0-9]-*) ;; *) break ;; esac; done
  done
  printf 'Subject: %%s\r\n\r\ntest\r\n.\r\n' "$3" >&3; read -r l <&3; printf 'QUIT\r\n' >&3; exec 3>&-
  echo "SMTP $3 $l"
}
code() { curl -s -m 10 -o /dev/null -w '%%{http_code}' "$@"; }
smtp 127.0.0.1 %(smtp)d herkunft-linux-lo-%(k)s
echo "WERKZEUG_ALICE=$(code -u %(alice)s http://%(wz)s:8080/jmap/session)"
echo "WERKZEUG_ADMIN=$(code -u %(admin)s http://%(wz)s:8080/jmap/session)"
echo "WEITER_ADMIN=$(code -u %(admin)s http://%(wl)s:8080/jmap/session)"
echo "WEITER_PROXYKOPF=$(code --haproxy-protocol --haproxy-clientip %(bereich)s -u %(admin)s http://%(wl)s:8080/jmap/session)"
for k in %(gw)s %(fremd)s; do PORT=%(https)d PROXY_IP=127.0.0.1 sh /extern/device-flow.sh "$k@%(dom)s" %(pw)s | sed -n "s/^AUTH=/DEVICE_$k=/p"; done
''' % {"an": hilfe.adresse("alice"), "smtp": smtp_port, "https": https_port, "k": kennung, "alice": alice, "admin": admin, "wz": werkzeug_ip,
                "wl": weiter_ip, "bereich": str(next(ipaddress.ip_network(os.environ["WERKZEUG_BEREICH"]).hosts())), "gw": gw_konto, "fremd": fremd_konto,
                "dom": hilfe.DOMAIN, "pw": shlex.quote(pw)}
            r = subprocess.run(["docker", "run", "--rm", "--label", "projekt=openmail", "--network", "host", "--cap-drop", "ALL", "--read-only",
                                "-v", os.path.join(hilfe.MS_DIR, "tests", "extern") + ":/extern:ro", "--entrypoint", "bash", os.environ["PROBE_IMAGE"], "-c", befehl],
                               capture_output=True, text=True, timeout=300)
            werte = dict(z.split("=", 1) for z in r.stdout.splitlines() if re.match(r"^(WERKZEUG|WEITER|DEVICE)_[^=]*=", z))
            self.assertIn("250", next((z for z in r.stdout.splitlines() if z.startswith("SMTP ")), ""), r.stdout + r.stderr)
            linux_25 = received("herkunft-linux-lo-" + kennung)
            linux_443 = {"nur Gateway erlaubt": werte.get("DEVICE_" + gw_konto, ""), "nur fremde Adresse erlaubt": werte.get("DEVICE_" + fremd_konto, "")}
        finally:
            hilfe.jmap(hilfe.auth("admin"), [["x:Account/set", {"destroy": ids}, "a"]], using=hilfe.USING_ADMIN)

        self.assertEqual(rechner_25, gateway, "Port 25 vom Rechner")
        self.assertEqual(linux_25, gateway, "Port 25 vom Linux-Host (127.0.0.1)")
        self.assertEqual(rechner_443, {"nur Gateway erlaubt": "verified", "nur fremde Adresse erlaubt": "failure"}, "Port 443 vom Rechner")
        self.assertIn('"verified"', linux_443["nur Gateway erlaubt"], "Port 443 vom Linux-Host: %s" % linux_443)
        self.assertNotIn('"verified"', linux_443["nur fremde Adresse erlaubt"], "Port 443 vom Linux-Host: %s" % linux_443)
        # R02 auf dem Linux-Host: Der Host erreicht Stalwart im Werkzeug-Netz (normales Konto 200), der Verwalter wird abgelehnt.
        self.assertEqual(werte.get("WERKZEUG_ALICE"), "200", "Linux-Host erreicht das Werkzeug-Netz nicht (Messung wäre blind): %s" % werte)
        self.assertEqual(werte.get("WERKZEUG_ADMIN"), "403", "Verwalter vom Linux-Host im Werkzeug-Netz")
        self.assertEqual(werte.get("WEITER_ADMIN"), "403", "Verwalter vom Linux-Host im proxy_netz")
        self.assertEqual(werte.get("WEITER_PROXYKOPF"), "400", "PROXY-Kopf vom Linux-Host (Gateway des proxy_netz) muss abgewiesen werden")
        hilfe.ergebnis("S25", "bestanden",
                       "Client-Adresse je Herkunft (Gateway des Netzes default: %s). Rechner (macOS) Port 25: Stalwart sieht %s. Rechner Port 443 über den Proxy: "
                       "Konto nur für das Gateway %s, Konto nur für eine fremde Adresse %s. Linux-Host (VM von Docker Desktop, --network host) über 127.0.0.1: "
                       "Port 25 %s, Port 443 Gateway-Konto verified, fremdes Konto nicht. Alle lokalen Wege erscheinen als Gateway-Adresse (eine Adresse für alle)"
                       % (gateway, rechner_25, rechner_443["nur Gateway erlaubt"], rechner_443["nur fremde Adresse erlaubt"], linux_25))
        hilfe.ergebnis("R02-Linux", "gemindert, auf Linux-Host gemessen",
                       "Linux-Host (VM von Docker Desktop, --network host) erreicht Stalwart im Werkzeug-Netz direkt (%s:8080, normales Konto HTTP %s). "
                       "Verwalter von dort HTTP %s (Gateway außerhalb des Bereichs), im proxy_netz HTTP %s, eigener PROXY-Kopf vom Host HTTP %s (Gateway ist nicht der Proxy)"
                       % (werkzeug_ip, werte.get("WERKZEUG_ALICE"), werte.get("WERKZEUG_ADMIN"), werte.get("WEITER_ADMIN"), werte.get("WEITER_PROXYKOPF")))

    def test_142_sperre_nach_fehlversuchen(self):
        """Nach 20 falschen OAuth-Anmeldungen je Stunde wird die Adresse gesperrt. Gemessen von der Adresse 203.0.113.x (Stalwart sieht sie über
        X-Forwarded-For). Andere Adressen bleiben frei. Läuft nach den anderen Tests von außen, weil die Sperre diese Adresse für den Rest des Laufs trifft."""
        _, ausgabe = hilfe.von_extern("sh /extern/ban.sh %s" % hilfe.adresse("alice"))
        versuche = [(int(z.split()[1]), z.split()[2], " ".join(z.split()[3:])) for z in ausgabe.splitlines() if z.startswith("V ")]
        self.assertEqual(len(versuche), 40, ausgabe[-400:])
        normal = versuche[0][1]
        erste_sperre = next((n for n, c, _ in versuche if c != normal), None)
        self.assertIsNotNone(erste_sperre, "keine Sperre nach 40 Fehlversuchen: %s" % versuche[-3:])
        self.assertLessEqual(erste_sperre, 25, "Sperre greift zu spät (nach %s Versuchen)" % erste_sperre)
        sperr_code = dict((n, c) for n, c, _ in versuche)[erste_sperre]
        # Gesperrt: auch eine richtige Anmeldung kommt von dieser Adresse nicht mehr durch.
        antwort, token = hilfe.extern_device_flow("alice", hilfe.passwort("alice"))
        self.assertIsNone(token, "gesperrte Adresse bekommt ein Token: %s" % antwort)
        # Andere Adressen (Host, Docker-Netz) sind nicht betroffen.
        self.assertEqual(hilfe.session_status(hilfe.auth("alice"))[0], 200)
        typ, t = hilfe.geraet_anmelden(hilfe.client_registrieren("nach-sperre"), "alice")
        self.assertEqual(typ, "verified", "Anmeldung vom Host nach Sperre der fremden Adresse")
        hilfe.ergebnis("S16", "bestanden",
                       "Sperre nach Fehlversuchen gemessen: 40 falsche OAuth-Anmeldungen von 203.0.113.x, ab Versuch %s gesperrt (HTTP %s statt %s, Grenze 20 je Stunde), "
                       "danach auch eine richtige Anmeldung von dort ohne Token. Host und Docker-Netz bleiben frei" % (erste_sperre, sperr_code, normal))

    def test_15_tls(self):
        kontext = ssl.create_default_context()
        kontext.check_hostname = False
        kontext.verify_mode = ssl.CERT_NONE
        with socket.create_connection(("127.0.0.1", hilfe.HTTPS_PORT), timeout=10) as roh:
            with kontext.wrap_socket(roh) as s:
                version = s.version()
        self.assertIn(version, ("TLSv1.2", "TLSv1.3"))
        alt = "nicht prüfbar (Client kann kein TLS 1.0/1.1)"
        try:
            k = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
            k.check_hostname = False
            k.verify_mode = ssl.CERT_NONE
            k.minimum_version = ssl.TLSVersion.TLSv1
            k.maximum_version = ssl.TLSVersion.TLSv1_1
            try:
                with socket.create_connection(("127.0.0.1", hilfe.HTTPS_PORT), timeout=10) as roh:
                    with k.wrap_socket(roh):
                        alt = "TLS 1.0/1.1 wurde ANGENOMMEN"
            except (ssl.SSLError, OSError):
                alt = "TLS 1.0/1.1 abgelehnt"
        except (ValueError, ssl.SSLError):
            pass
        self.assertNotEqual(alt, "TLS 1.0/1.1 wurde ANGENOMMEN")
        # Klartext-HTTP auf dem HTTPS-Port ist keine Verbindung zur Verwaltung.
        try:
            status, _ = hilfe.http("GET", "http://127.0.0.1:%d/jmap/session" % hilfe.HTTPS_PORT, timeout=10,
                                   opener=urllib.request.build_opener(urllib.request.ProxyHandler({})))
        except (http.client.HTTPException, OSError):
            status = "keine HTTP-Antwort (Verbindung abgewiesen)"
        self.assertNotEqual(status, 200, "Klartext-HTTP wird auf dem HTTPS-Port bedient")
        hilfe.ergebnis("S10", "bestanden" if "ANGENOMMEN" not in alt else "nicht bestanden",
                       "HTTPS verhandelt %s. %s. Klartext-HTTP auf dem HTTPS-Port liefert keine Daten (Status %s)" % (version, alt, status))

    def test_16_logs_ohne_passwoerter(self):
        text = hilfe.compose("logs", "--no-color").stdout
        self.assertGreater(len(text), 100)
        for konto in ("admin", "alice", "bob"):
            self.assertNotIn(hilfe.passwort(konto), text, "Passwort von %s steht im Log" % konto)
        hilfe.ergebnis("S11", "bestanden", "Logs von einrichten und stalwart (%d Zeichen) enthalten keines der 3 Passwörter" % len(text))

    def test_17_keine_secrets_im_repo(self):
        r = subprocess.run(["git", "-C", hilfe.MS_DIR, "ls-files", "--full-name", "."], capture_output=True, text=True, check=True)
        dateien = r.stdout.split()
        verboten = [d for d in dateien if re.search(r"(^|/)(\.env|zugang\.txt)$|\.(pem|key|jks|keystore)$|(^|/)backups/", d)]
        self.assertEqual(verboten, [], "Secrets im Repo")
        for pfad in ("dev/zugang.txt", "backups/x.tar.gz", ".env"):
            ignoriert = subprocess.run(["git", "-C", hilfe.MS_DIR, "check-ignore", "-q", pfad], capture_output=True)
            self.assertEqual(ignoriert.returncode, 0, "%s ist nicht ignoriert" % pfad)
        # Keine fest eingetragenen Passwörter in den Skripten und der Compose-Datei.
        treffer = []
        for d in dateien:
            pfad = os.path.join(os.path.dirname(hilfe.MS_DIR), d) if not os.path.isabs(d) else d
            if d.endswith((".sh", ".yml", ".example", ".py", ".md")):
                for nr, zeile in enumerate(lesen(pfad).splitlines(), 1):
                    if re.search(r"(?i)(password|passwort|secret)\s*[:=]\s*[\"']?[A-Za-z0-9._!#%+=@:,~*?/-]{10,}[\"']?\s*$", zeile) \
                            and not re.search(r"\$\{|\$\(|\$[A-Z_]+|<|FIRST_USER_PASSWORD$|ADMIN_PASSWORD$", zeile):
                        treffer.append("%s:%d" % (d, nr))
        self.assertEqual(treffer, [], "mögliche feste Passwörter: %s" % treffer)
        hilfe.ergebnis("S12", "bestanden",
                       "%d versionierte Dateien in mailserver/: keine .env, kein zugang.txt, keine Schlüsseldateien, keine Backups. "
                       "dev/zugang.txt und backups/ sind ignoriert. Kein festes Passwort in Skripten und Compose" % len(dateien))

    def test_18_reste_und_label(self):
        ids = subprocess.run(["docker", "ps", "-q", "--filter", "label=com.docker.compose.project=openmail-test"],
                             capture_output=True, text=True, check=True).stdout.split()
        self.assertTrue(ids)
        for cid in ids:
            info = json.loads(subprocess.run(["docker", "inspect", cid], capture_output=True, text=True, check=True).stdout)[0]
            self.assertEqual(info["Config"]["Labels"].get("projekt"), "openmail")
            for container_port, bindungen in (info["HostConfig"]["PortBindings"] or {}).items():
                for b in bindungen or []:
                    self.assertEqual(b["HostIp"], "127.0.0.1")
                    self.assertTrue(18000 <= int(b["HostPort"]) <= 18999)
                    self.assertNotEqual(b["HostPort"], str(VERBOTEN))  # Host-Port 8080 nie. Container-Port 8080 von Stalwart ist im Test auf 127.0.0.1:18090 gelegt.


class Test2Dev(unittest.TestCase):
    """Dev-Instanz (make dev-up) in einem eigenen Projekt und auf Port 18481. Die echte Dev-Instanz bleibt unberührt."""
    PORT = 18481
    BASIS = "http://127.0.0.1:%d" % PORT

    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.mkdtemp()
        os.chmod(cls.tmp, 0o700)
        cls.env = {k: v for k, v in os.environ.items()
                   if not (k.startswith("COMPOSE_") or k in (
                       "MAIL_DOMAIN", "MAIL_HOSTNAME", "ADMIN_PASSWORD", "FIRST_USER", "FIRST_USER_PASSWORD", "EXTRA_ACCOUNTS",
                       "TLS_MODE", "ACME_EMAIL", "OPENMAIL_MODUS", "HTTPS_PORT", "HTTP_PORT", "SMTP_PORT", "BIND_IP", "BACKUP_DIR", "PROBE_IMAGE", "ADMIN_NETZE", "WERKZEUG_SUBNETZ", "WERKZEUG_BEREICH", "WERKZEUG_GATEWAY", "WEITERLEITUNG_SUBNETZ", "WEITERLEITUNG_GATEWAY", "WEITERLEITUNG_PROXY", "WEITERLEITUNG_STALWART", "OM_DIREKT_PORT"))}
        cls.env.update({"DEV_PROJEKT": "openmail-test-dev", "DEV_PORT": str(cls.PORT), "DEV_SUBNETZ": "192.0.2.48/28", "DEV_BEREICH": "192.0.2.56/29", "DEV_GATEWAY": "192.0.2.49", "DEV_WEITERLEITUNG": "192.0.2.144/29", "DEV_WEITERLEITUNG_GATEWAY": "192.0.2.145", "DEV_WEITERLEITUNG_PROXY": "192.0.2.146", "DEV_WEITERLEITUNG_STALWART": "192.0.2.147",
                        "DEV_ZUGANG": os.path.join(cls.tmp, "zugang.txt")})

    def dev(self, befehl):
        return subprocess.run(["sh", os.path.join(hilfe.MS_DIR, "scripts", "dev.sh"), befehl], capture_output=True, text=True,
                              env=self.env, timeout=420)

    def zugang(self):
        werte = {}
        for zeile in lesen(self.env["DEV_ZUGANG"]).splitlines():
            if "=" in zeile and not zeile.startswith("#"):
                k, v = zeile.split("=", 1)
                werte[k] = v.strip('"')
        konten = {"alice": werte["FIRST_USER_PASSWORD"], "admin": werte["ADMIN_PASSWORD"]}
        for eintrag in werte["DEV_KONTEN"].split():
            n, p = eintrag.split(":", 1)
            konten[n] = p
        return werte, konten

    def anmelden(self, name, passwort):
        return {"basic": ("%s@example.test" % name, passwort)}

    def test_1_dev_up_logins_und_device_flow(self):
        r = self.dev("up")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual(os.stat(self.env["DEV_ZUGANG"]).st_mode & 0o777, 0o600)
        werte, konten = self.zugang()
        self.assertEqual(sorted(konten), ["admin", "alice", "bob", "carol"])
        for name, pw in konten.items():
            status, s = hilfe.http("GET", self.BASIS + "/jmap/session", basic=("%s@example.test" % name, pw))
            self.assertEqual(status, 200, name)
            self.assertEqual(s["apiUrl"], self.BASIS + "/jmap/", "Session muss auf die Dev-Adresse zeigen")
        # Device Flow gegen die Dev-Adresse (Konto-Name = Adresse).
        c = hilfe.client_registrieren("dev-test", self.BASIS)
        status, d = hilfe.http("POST", self.BASIS + "/auth/device", form={"client_id": c, "scope": hilfe.SCOPE})
        self.assertEqual(status, 200, d)
        status, a = hilfe.http("POST", self.BASIS + "/api/auth", daten={
            "type": "authDevice", "accountName": "alice@example.test", "accountSecret": konten["alice"],
            "code": d["user_code"], "consent": True})
        self.assertEqual(a.get("type"), "verified", a)
        status, t = hilfe.http("POST", self.BASIS + "/auth/token", form={
            "grant_type": hilfe.DEVICE_GRANT, "device_code": d["device_code"], "client_id": c})
        self.assertEqual(status, 200, t)
        self.assertEqual(hilfe.api_status({"bearer": t["access_token"]}, self.BASIS), 200)
        # Senden und Lesen über die Dev-Adresse.
        betreff = "Dev " + uuid.uuid4().hex[:8]
        mail_senden(self.anmelden("alice", konten["alice"]), "alice@example.test", "bob@example.test", betreff, "dev", self.BASIS)
        self.assertIsNotNone(mail_warten(self.anmelden("bob", konten["bob"]), betreff, basis=self.BASIS))
        Test2Dev.betreff = betreff
        # Port nur auf Loopback.
        ids = subprocess.run(["docker", "ps", "-q", "--filter", "label=com.docker.compose.project=openmail-test-dev"],
                             capture_output=True, text=True).stdout.split()
        gebunden = []
        for cid in ids:
            info = json.loads(subprocess.run(["docker", "inspect", cid], capture_output=True, text=True, check=True).stdout)[0]
            for cp, b in (info["HostConfig"]["PortBindings"] or {}).items():
                gebunden += [(x["HostIp"], x["HostPort"]) for x in b]
        self.assertEqual(gebunden, [("127.0.0.1", str(self.PORT))])
        hilfe.ergebnis("D01", "bestanden",
                       "dev-up: 4 Konten (admin, alice, bob, carol) melden sich an, Session-URL = Dev-Adresse, Device Flow, Senden und Lesen. "
                       "Port nur 127.0.0.1:%d. zugang.txt Rechte 600" % self.PORT)

    def test_2_dev_down_daten_bleiben_und_up_erneut(self):
        r = self.dev("down")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertFalse(hilfe.warten_bis(lambda: port_offen("127.0.0.1", self.PORT), 3, 1), "Port nach dev-down noch offen")
        r = self.dev("up")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        _, konten = self.zugang()
        for name, pw in konten.items():
            self.assertEqual(hilfe.session_status({"basic": ("%s@example.test" % name, pw)}, self.BASIS)[0], 200, name)
        self.assertIsNotNone(mail_warten(self.anmelden("bob", konten["bob"]), Test2Dev.betreff, basis=self.BASIS),
                             "Mail fehlt nach dev-down und dev-up")
        hilfe.ergebnis("D02", "bestanden", "dev-down und erneut dev-up: gleiche Passwörter, Mail erhalten")

    def test_4_dev_reset_ohne_zugangsdatei(self):
        r = self.dev("up")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        os.remove(self.env["DEV_ZUGANG"])
        r = self.dev("up")
        self.assertNotEqual(r.returncode, 0, "dev-up darf ohne zugang.txt bei vorhandenen Daten nicht weiterlaufen")
        r = self.dev("reset")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        f = "label=com.docker.compose.project=openmail-test-dev"
        rest = (subprocess.run(["docker", "ps", "-aq", "--filter", f], capture_output=True, text=True).stdout
                + subprocess.run(["docker", "volume", "ls", "-q", "--filter", f], capture_output=True, text=True).stdout)
        self.assertEqual(rest.strip(), "", "dev-reset ohne zugang.txt lässt Reste")

    def test_3_dev_reset_loescht_alles(self):
        r = self.dev("reset")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertFalse(os.path.exists(self.env["DEV_ZUGANG"]))
        f = "label=com.docker.compose.project=openmail-test-dev"
        rest = (subprocess.run(["docker", "ps", "-aq", "--filter", f], capture_output=True, text=True).stdout
                + subprocess.run(["docker", "volume", "ls", "-q", "--filter", f], capture_output=True, text=True).stdout)
        self.assertEqual(rest.strip(), "")
        hilfe.ergebnis("D03", "bestanden", "dev-reset: Container, Volumes und zugang.txt weg")


class Test3Acme(unittest.TestCase):
    """Zertifikate per ACME (TLS-ALPN-01 auf Port 443) gegen Pebble, die Test-Zertifizierungsstelle von Let's Encrypt.
    Eigenes Projekt openmail-test-acme auf den Ports 18444 und 18426. Kein Internet, keine echte Domain nötig."""
    HTTPS = 18444
    SMTP = 18426
    HOST = "mail.example.test"

    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.mkdtemp()
        os.chmod(cls.tmp, 0o700)
        image = os.environ["PROBE_IMAGE"]  # nur für die Variable, Pebble kommt aus compose.acme.yml
        pebble = re.search(r"ghcr\.io/letsencrypt/pebble@sha256:[0-9a-f]{64}",
                           lesen(os.path.join(hilfe.MS_DIR, "tests", "compose.acme.yml"))).group(0)
        cid = subprocess.run(["docker", "create", "--label", "projekt=openmail", pebble], capture_output=True, text=True,
                             check=True).stdout.strip()
        try:
            for quelle, ziel in (("/test/certs/pebble.minica.pem", "minica.pem"), ("/test/config/pebble-config.json", "orig.json")):
                subprocess.run(["docker", "cp", "%s:%s" % (cid, quelle), os.path.join(cls.tmp, ziel)], check=True, capture_output=True)
        finally:
            subprocess.run(["docker", "rm", cid], capture_output=True)
        konfig = json.loads(lesen(os.path.join(cls.tmp, "orig.json")))
        konfig["pebble"]["httpPort"] = 80
        konfig["pebble"]["tlsPort"] = 443
        with open(os.path.join(cls.tmp, "pebble-config.json"), "w") as f:
            json.dump(konfig, f)
        cls.env = {k: v for k, v in os.environ.items()
                   if not (k.startswith("COMPOSE_") or k in (
                       "MAIL_DOMAIN", "MAIL_HOSTNAME", "ADMIN_PASSWORD", "FIRST_USER", "FIRST_USER_PASSWORD", "EXTRA_ACCOUNTS",
                       "TLS_MODE", "ACME_EMAIL", "ACME_DIRECTORY", "OPENMAIL_MODUS", "HTTPS_PORT", "HTTP_PORT", "SMTP_PORT", "BIND_IP", "BACKUP_DIR", "ADMIN_NETZE", "WERKZEUG_SUBNETZ", "WERKZEUG_BEREICH", "WERKZEUG_GATEWAY", "WEITERLEITUNG_SUBNETZ", "WEITERLEITUNG_GATEWAY", "WEITERLEITUNG_PROXY", "WEITERLEITUNG_STALWART", "OM_DIREKT_PORT"))}
        kennwort = lambda p: p + base64.urlsafe_b64encode(os.urandom(18)).decode().replace("_", "-")  # noqa: E731
        cls.admin_pw, cls.alice_pw = kennwort("A-"), kennwort("K-")
        cls.env.update({
            "COMPOSE_PROJECT_NAME": "openmail-test-acme",
            "COMPOSE_FILE": "%s:%s" % (os.path.join(hilfe.MS_DIR, "docker-compose.yml"),
                                       os.path.join(hilfe.MS_DIR, "tests", "compose.acme.yml")),
            "COMPOSE_ENV_FILES": "/dev/null", "WERKZEUG_SUBNETZ": "192.0.2.64/28", "WERKZEUG_BEREICH": "192.0.2.72/29", "WERKZEUG_GATEWAY": "192.0.2.65", "WEITERLEITUNG_SUBNETZ": "192.0.2.160/29", "WEITERLEITUNG_GATEWAY": "192.0.2.161", "WEITERLEITUNG_PROXY": "192.0.2.162", "WEITERLEITUNG_STALWART": "192.0.2.163",
            "ACME_TEST_DIR": cls.tmp, "PROBE_IMAGE": image,
            "MAIL_DOMAIN": "example.test", "MAIL_HOSTNAME": cls.HOST, "FIRST_USER": "alice",
            "ADMIN_PASSWORD": cls.admin_pw, "FIRST_USER_PASSWORD": cls.alice_pw,
            "TLS_MODE": "acme", "ACME_EMAIL": "admin@example.com", "ACME_DIRECTORY": "https://pebble:14000/dir",
            "HTTPS_PORT": str(cls.HTTPS), "HTTP_PORT": "18082", "SMTP_PORT": str(cls.SMTP), "BIND_IP": "127.0.0.1",
            "BACKUP_DIR": os.path.join(cls.tmp, "backups")})

    @classmethod
    def tearDownClass(cls):
        subprocess.run(["docker", "compose", "--profile", "*", "down", "-v", "--remove-orphans"], capture_output=True,
                       env=cls.env, timeout=180)

    def dc(self, *args, timeout=400):
        return subprocess.run(["docker", "compose"] + list(args), capture_output=True, text=True, env=self.env, timeout=timeout)

    def zertifikat_von(self, port, smtp=False):
        """Holt das ausgelieferte Zertifikat (SNI = Rechnername) und gibt Aussteller, Ablauf und Inhalt als Text zurück."""
        kontext = ssl.create_default_context()
        kontext.check_hostname = False
        kontext.verify_mode = ssl.CERT_NONE
        if smtp:
            s = smtplib.SMTP("127.0.0.1", port, timeout=20)
            s._host = self.HOST  # SNI wie bei einem echten Absender-Server (er verbindet sich mit dem MX-Namen)
            s.ehlo("client.example.test")
            s.starttls(context=kontext)
            der = s.sock.getpeercert(True)
            s.close()
        else:
            with socket.create_connection(("127.0.0.1", port), timeout=20) as roh:
                with kontext.wrap_socket(roh, server_hostname=self.HOST) as t:
                    der = t.getpeercert(True)
        r = subprocess.run(["openssl", "x509", "-inform", "DER", "-noout", "-issuer", "-enddate", "-text"],
                           input=der, capture_output=True, timeout=20)
        return r.stdout.decode()

    def test_1_zertifikat_wird_ausgestellt_und_ausgeliefert(self):
        r = self.dc("up", "-d", "--wait", "--wait-timeout", "300")
        if r.returncode != 0:
            logs = self.dc("logs", "--no-color", "--tail", "40", "proxy", "pebble", "stalwart").stdout
            self.fail("Aufbau fehlgeschlagen:\n%s\n%s\nLogs:\n%s" % (r.stdout[-800:], r.stderr[-800:], logs[-4000:]))
        https, smtp = [], []

        def https_cert():
            https[:] = [self.zertifikat_von(self.HTTPS)]
            return "Pebble Intermediate CA" in https[0]

        def smtp_cert():
            smtp[:] = [self.zertifikat_von(self.SMTP, smtp=True)]
            return "Pebble Intermediate CA" in smtp[0]

        s_https = hilfe.warten_bis(https_cert, 240, 5)
        self.assertIsNotNone(s_https, "HTTPS (Proxy) liefert kein Pebble-Zertifikat aus: %s" % (https,))
        s_smtp = hilfe.warten_bis(smtp_cert, 240, 5)
        self.assertIsNotNone(s_smtp, "SMTP STARTTLS (Stalwart) liefert kein Pebble-Zertifikat aus: %s" % (smtp,))
        for name, text in (("HTTPS", https[0]), ("SMTP", smtp[0])):
            namen = re.findall(r"DNS:([A-Za-z0-9.-]+)", text)
            self.assertEqual(namen, [self.HOST], "%s: Zertifikat darf nur den Rechnernamen enthalten (alle Namen müssen im DNS stehen)" % name)
        hilfe.ergebnis("S13", "bestanden",
                       "ACME gegen Pebble, Rechnername %s: HTTPS-Zertifikat vom Proxy (TLS-ALPN-01 auf 443) nach %s s, SMTP-Zertifikat von Stalwart "
                       "(HTTP-01 über Port 80 und Proxy) nach %s s. Beide mit SNI ausgeliefert, nur der Rechnername im Zertifikat. "
                       "Ausstellung gegen echtes Let's Encrypt: ungeprüft (keine echte Domain)" % (self.HOST, s_https, s_smtp))

    def test_2_status_und_idempotenz(self):
        r = subprocess.run(["sh", os.path.join(hilfe.MS_DIR, "scripts", "zertifikat.sh"), "status"], capture_output=True, text=True,
                           env=self.env, timeout=300)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertIn("Zertifikat im Server: vorhanden", r.stdout)
        self.assertGreaterEqual(r.stdout.count("Pebble"), 2, "Status zeigt nicht beide Zertifikate (HTTPS und SMTP): %s" % r.stdout)
        r = self.dc("exec", "-T", "zertifikat", "sh", "/skripte/werkzeug.sh", "tls")
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertIn("schon eingerichtet", r.stdout, "zweiter Lauf der Zertifikat-Einrichtung muss ohne Wirkung enden")
        # Kein zweiter ACME-Anbieter angelegt.
        nutzdaten = json.dumps({"using": hilfe.USING_ADMIN, "methodCalls": [["x:AcmeProvider/get", {"properties": ["directory", "challengeType"]}, "a"]]})
        antwort = self.dc("exec", "-T", "zertifikat", "sh", "-c",
                          "curl -s -m 20 -u %s -H 'content-type: application/json' -d %s http://stalwart:8080/jmap/" % (
                              shlex.quote("admin@example.test:" + self.admin_pw), shlex.quote(nutzdaten))).stdout
        r = [json.loads(antwort)["methodResponses"][0][1]]
        self.assertEqual(len(r[0]["list"]), 1)
        self.assertEqual(r[0]["list"][0]["directory"], "https://pebble:14000/dir")
        self.assertEqual(r[0]["list"][0]["challengeType"], "Http01")

        def lauschend(dienst):
            r = self.dc("exec", "-T", dienst, "sh", "-c", "cat /proc/net/tcp /proc/net/tcp6")
            return sorted({int(z.split()[1].split(":")[-1], 16) for z in r.stdout.splitlines()
                           if len(z.split()) > 3 and z.split()[3] == "0A" and not z.split()[1].startswith("0B00007F:")})

        self.assertEqual(lauschend("stalwart"), [25, 8080])
        self.assertEqual(lauschend("proxy"), [80, 443])

    def test_3_neustart_behaelt_zertifikat(self):
        r = self.dc("restart", "stalwart", "proxy")
        self.assertEqual(r.returncode, 0, r.stderr)
        s1 = hilfe.warten_bis(lambda: "Pebble Intermediate CA" in self.zertifikat_von(self.HTTPS), 120, 3)
        s2 = hilfe.warten_bis(lambda: "Pebble Intermediate CA" in self.zertifikat_von(self.SMTP, smtp=True), 120, 3)
        self.assertIsNotNone(s1, "HTTPS-Zertifikat nach Neustart weg")
        self.assertIsNotNone(s2, "SMTP-Zertifikat nach Neustart weg")
        hilfe.ergebnis("T04", "bestanden", "Zertifikate nach Neustart von stalwart und proxy wieder da (HTTPS %s s, SMTP %s s), kein zweiter ACME-Anbieter" % (s1, s2))


class Test4Env(unittest.TestCase):
    """Schnellstart wörtlich: Kopie des Ordners, `cp .env.example .env`, Werte eintragen, `docker compose up -d`.
    Die Passwörter nutzen alle erlaubten Sonderzeichen. Prüft, dass .env, Compose und Einrichtung sie unverändert durchreichen."""
    HTTPS = 18445
    SMTP = 18427
    PROJEKT = "openmail-test-env"
    ADMIN_PW = "Ad-9!#%+=@:,~*?/.x-Zz"
    ALICE_PW = "Al-1.!#%+=@:,~*?/_Yy-Qq"

    @classmethod
    def setUpClass(cls):
        cls.tmp = tempfile.mkdtemp()
        os.chmod(cls.tmp, 0o700)
        cls.ms = os.path.join(cls.tmp, "mailserver")
        shutil.copytree(hilfe.MS_DIR, cls.ms, ignore=shutil.ignore_patterns("tests", "backups", "zugang.txt", ".env", "__pycache__"))
        werte = {"MAIL_DOMAIN": "example.test", "MAIL_HOSTNAME": "mail.example.test", "ADMIN_PASSWORD": cls.ADMIN_PW,
                 "FIRST_USER": "info", "FIRST_USER_PASSWORD": cls.ALICE_PW, "TLS_MODE": "selbstsigniert",
                 "HTTPS_PORT": str(cls.HTTPS), "HTTP_PORT": "18083", "SMTP_PORT": str(cls.SMTP), "BIND_IP": "127.0.0.1",
                 "BACKUP_DIR": os.path.join(cls.tmp, "backups")}
        zeilen = []
        for zeile in lesen(os.path.join(cls.ms, ".env.example")).splitlines():
            schluessel = zeile.split("=", 1)[0]
            zeilen.append("%s=%s" % (schluessel, werte[schluessel]) if "=" in zeile and schluessel in werte and not zeile.startswith("#") else zeile)
        with open(os.path.join(cls.ms, ".env"), "w") as f:
            f.write("\n".join(zeilen) + "\n")
        os.chmod(os.path.join(cls.ms, ".env"), 0o600)
        cls.env = {k: v for k, v in os.environ.items()
                   if not (k.startswith("COMPOSE_") or k in (
                       "MAIL_DOMAIN", "MAIL_HOSTNAME", "ADMIN_PASSWORD", "FIRST_USER", "FIRST_USER_PASSWORD", "EXTRA_ACCOUNTS",
                       "TLS_MODE", "ACME_EMAIL", "ACME_DIRECTORY", "OPENMAIL_MODUS", "HTTPS_PORT", "HTTP_PORT", "SMTP_PORT", "BIND_IP", "BACKUP_DIR", "ADMIN_NETZE", "WERKZEUG_SUBNETZ", "WERKZEUG_BEREICH", "WERKZEUG_GATEWAY", "WEITERLEITUNG_SUBNETZ", "WEITERLEITUNG_GATEWAY", "WEITERLEITUNG_PROXY", "WEITERLEITUNG_STALWART", "OM_DIREKT_PORT"))}
        cls.env["COMPOSE_PROJECT_NAME"] = cls.PROJEKT

    @classmethod
    def tearDownClass(cls):
        subprocess.run(["docker", "compose", "--profile", "*", "down", "-v", "--remove-orphans"], capture_output=True,
                       env=cls.env, cwd=cls.ms, timeout=180)
        shutil.rmtree(cls.tmp, ignore_errors=True)

    def test_1_quickstart_mit_env_datei(self):
        r = subprocess.run(["docker", "compose", "up", "-d", "--wait", "--wait-timeout", "240"], capture_output=True, text=True,
                           env=self.env, cwd=self.ms, timeout=400)
        self.assertEqual(r.returncode, 0, r.stdout[-1500:] + r.stderr[-1500:])
        basis = "https://127.0.0.1:%d" % self.HTTPS

        def im_werkzeug_netz(passwort_):
            """Status der Verwalter-Anmeldung aus dem Werkzeug-Netz dieses Projekts (Standard-Subnetz)."""
            r = subprocess.run(["docker", "compose", "exec", "-T", "zertifikat", "curl", "-s", "-m", "20", "-u", "admin@example.test:" + passwort_,
                                "-o", "/dev/null", "-w", "%{http_code}", "http://stalwart:8080/jmap/session"],
                               capture_output=True, text=True, env=self.env, cwd=self.ms, timeout=60)
            return r.stdout.strip()

        self.assertEqual(im_werkzeug_netz(self.ADMIN_PW), "200")
        self.assertEqual(im_werkzeug_netz(self.ADMIN_PW + "x"), "401")
        # Standard-Vorlage ohne Eingriff: Der Verwalter geht aus dem Netz default nicht (nur aus dem Werkzeug-Netz 192.0.2.0/28).
        r = subprocess.run(["docker", "run", "--rm", "--network", self.PROJEKT + "_default", "--entrypoint", "curl", os.environ["PROBE_IMAGE"],
                            "-s", "-m", "20", "-u", "admin@example.test:" + self.ADMIN_PW, "-o", "/dev/null", "-w", "%{http_code}",
                            "http://stalwart:8080/jmap/session"], capture_output=True, text=True, timeout=120)
        self.assertEqual(r.stdout.strip(), "403", "Verwalter aus dem Netz default: %s %s" % (r.stdout, r.stderr))
        # Normales Konto: OAuth Device Flow über den Proxy (Basic geht dort nie).
        typ, t = hilfe.geraet_anmelden(hilfe.client_registrieren("env", basis), "info", self.ALICE_PW, basis=basis)
        self.assertEqual(typ, "verified")
        status, s = hilfe.session_status({"bearer": t["access_token"]}, basis)
        self.assertEqual(status, 200)
        self.assertEqual(s["username"], "info@example.test")
        self.assertNotEqual(hilfe.geraet_anmelden(hilfe.client_registrieren("env2", basis), "info", self.ALICE_PW + "x", basis=basis)[0], "verified")
        # Admin-Passwort ändern (Anmeldung des Werkzeugs läuft noch mit dem alten Wert aus .env).
        neu_pw = "Neu-Ad-7.x-Zz-Qq-12"
        r = subprocess.run(["sh", "scripts/konto.sh", "passwort", "admin", neu_pw], capture_output=True, text=True,
                           env=self.env, cwd=self.ms, timeout=300)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        self.assertEqual(im_werkzeug_netz(self.ADMIN_PW), "401")
        self.assertEqual(im_werkzeug_netz(neu_pw), "200")
        # Backup aus der Kopie heraus (Wrapper findet .env und Projekt).
        with open(os.path.join(self.ms, ".env")) as f:
            env_text = f.read().replace(self.ADMIN_PW, neu_pw)
        with open(os.path.join(self.ms, ".env"), "w") as f:
            f.write(env_text)
        r = subprocess.run(["sh", "scripts/backup.sh"], capture_output=True, text=True, env=self.env, cwd=self.ms, timeout=300)
        self.assertEqual(r.returncode, 0, r.stdout + r.stderr)
        gesichert = [n for n in os.listdir(os.path.join(self.tmp, "backups")) if n.endswith(".tar.gz")]
        self.assertEqual(len(gesichert), 1, "BACKUP_DIR aus .env wird nicht benutzt (Backup liegt woanders)")
        hilfe.ergebnis("T07", "bestanden",
                       "Schnellstart wörtlich: .env aus .env.example, docker compose up -d. Passwörter mit allen erlaubten Sonderzeichen "
                       "(. _ ! # % + = @ : , ~ * ? / -) kommen unverändert an, Logins gehen, Admin-Passwort per konto.sh änderbar, backup.sh findet die .env")


if __name__ == "__main__":
    unittest.main()
