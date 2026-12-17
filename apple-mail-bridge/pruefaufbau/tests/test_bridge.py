"""Bridge-Test (M2b) gegen den Test-Stalwart (Aufbau durch lauf.sh, Aufruf über make test-bridge).
Die Bridge läuft als Hintergrundprozess mit Ablage im Arbeitsspeicher (nie Schlüsselbund).
Der Device Flow wird ohne Browser über /api/auth bestätigt. Die Tests laufen in der Reihenfolge ihrer Nummern."""
import email
import email.policy
import imaplib
import os
import queue
import re
import smtplib
import socket
import subprocess
import threading
import time
import unittest
import uuid

import hilfe
from test_pruefaufbau import PORT_VERBOTEN, konto_id, lan_ip, mail_finden, mail_senden, port_offen

BIN = os.environ.get("PA_BRIDGE_BIN", "")
IMAP_PORT = int(os.environ.get("PA_BRIDGE_IMAP_PORT", "18143"))
SMTP_PORT = int(os.environ.get("PA_BRIDGE_SMTP_PORT", "18125"))
GERAET = "bridge-test"
ALICE, BOB = hilfe.adresse("alice"), hilfe.adresse("bob")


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


class Bridge(unittest.TestCase):
    fakten = {}

    @classmethod
    def setUpClass(cls):
        assert BIN and os.path.exists(BIN), "PA_BRIDGE_BIN fehlt (Aufruf über make test-bridge)"
        p = subprocess.Popen([BIN, "starten", "--server", hilfe.BASIS, "--erlaube-http", "--ablage", "speicher",
                              "--geraet", GERAET, "--imap-port", str(IMAP_PORT), "--smtp-port", str(SMTP_PORT)],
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
                geraet_bestaetigen(z.split(": ", 1)[1], "alice")
            elif z.startswith("Lokales Passwort"):
                cls.passwort = z.rsplit(": ", 1)[1]  # nur im Speicher dieses Tests
            elif z == "Bereit":
                break
        assert cls.passwort, "Bridge hat kein lokales Passwort angezeigt"
        cls.prozess = p
        # Eigene Anmeldungen des Tests (nicht der Bridge) für Senden von bob und Prüfen bei bob.
        cls.bob = {"bearer": hilfe.geraet_anmelden(hilfe.client_registrieren("pruef-bridge-bob"), "bob")[1]["access_token"]}

    def imap(self):
        m = imaplib.IMAP4("127.0.0.1", IMAP_PORT, timeout=30)
        m.login(ALICE, self.passwort)
        return m

    def test_01_lesen_ueber_imap(self):
        betreff = "Bridge lesen " + uuid.uuid4().hex[:8]
        text = "Hallo Alice " + uuid.uuid4().hex
        mail_senden(self.bob, BOB, ALICE, betreff, text)
        m = self.imap()
        try:
            gefunden = []

            def da():
                typ, daten = m.select("INBOX", readonly=True)  # EXAMINE: die Bridge ist nur lesend
                self.assertEqual(typ, "OK", daten)
                n = int(daten[0])
                if n == 0:
                    return False
                typ, daten = m.fetch(str(n), "(ENVELOPE BODY.PEEK[])")
                self.assertEqual(typ, "OK", daten)
                gefunden[:] = [daten[0][0], daten[0][1]]
                return betreff.encode() in daten[0][0]

            self.assertIsNotNone(hilfe.warten_bis(da, 30, 2), "Mail nicht über die Bridge sichtbar")
            umschlag, roh = gefunden
            mail = email.message_from_bytes(roh, policy=email.policy.default)
            self.assertIn(b'"bob" "example.test"', umschlag)
            self.assertEqual(mail["Subject"], betreff)
            self.assertEqual(mail.get_body(("plain",)).get_content().strip(), text)
            self.assertEqual(m.noop()[0], "OK")
            self.assertEqual(m.list()[0], "OK")
            self.assertEqual(m.store("1", "+FLAGS", "\\Seen")[0], "NO")  # sauber abgelehnt, nicht unterstützt
        finally:
            m.logout()
        hilfe.ergebnis("Bridge lesen", "bestanden", "Mail bob an alice per JMAP, über Bridge-IMAP gelesen; Betreff, "
                       "Absender im ENVELOPE und Text stimmen", "make test-bridge (test_01_lesen_ueber_imap)")

    def test_02_senden_ueber_smtp(self):
        betreff = "Bridge senden " + uuid.uuid4().hex[:8]
        text = "Hallo Bob " + uuid.uuid4().hex
        roh = "From: %s\r\nTo: %s\r\nSubject: %s\r\nMessage-ID: <%s@example.test>\r\n\r\n%s\r\n" % (
            ALICE, BOB, betreff, uuid.uuid4().hex, text)
        with smtplib.SMTP("127.0.0.1", SMTP_PORT, timeout=60) as s:
            s.login(ALICE, self.passwort)
            self.assertEqual(s.sendmail(ALICE, [BOB], roh), {})
        mail = mail_finden(self.bob, betreff)
        self.assertIsNotNone(mail, "Mail kam nicht bei bob an")
        self.assertEqual((mail[0], mail[1].strip()), (betreff, text))
        hilfe.ergebnis("Bridge senden", "bestanden", "über Bridge-SMTP (AUTH PLAIN, lokales Passwort) gesendet, "
                       "bei bob per JMAP gefunden; Betreff und Text stimmen", "make test-bridge (test_02_senden_ueber_smtp)")

    def test_03_falsches_passwort(self):
        m = imaplib.IMAP4("127.0.0.1", IMAP_PORT, timeout=30)
        with self.assertRaises(imaplib.IMAP4.error):
            m.login(ALICE, "falsch-" + uuid.uuid4().hex)
        m.shutdown()
        with smtplib.SMTP("127.0.0.1", SMTP_PORT, timeout=30) as s:
            with self.assertRaises(smtplib.SMTPAuthenticationError):
                s.login(ALICE, "falsch-" + uuid.uuid4().hex)
        with smtplib.SMTP("127.0.0.1", SMTP_PORT, timeout=30) as s:
            s.ehlo("client.example.test")
            code, _ = s.mail(ALICE)
            self.assertEqual(code, 530, "MAIL ohne Anmeldung muss abgelehnt werden")
        # Roh, ohne imaplib (das prüft den Zustand schon im Client): Datenbefehle und große Literale vor LOGIN.
        with socket.create_connection(("127.0.0.1", IMAP_PORT), timeout=10) as k:
            f = k.makefile("rb")
            f.readline()
            k.sendall(b"a1 SELECT INBOX\r\n")
            self.assertTrue(f.readline().startswith(b"a1 BAD"), "SELECT vor LOGIN muss abgelehnt werden")
            k.sendall(b"a2 FETCH 1 (BODY[])\r\n")
            self.assertTrue(f.readline().startswith(b"a2 BAD"), "FETCH vor LOGIN muss abgelehnt werden")
            k.sendall(b"a3 LOGIN {100000}\r\n")
            self.assertTrue(f.readline().startswith(b"a3 BAD"), "großes Literal vor LOGIN muss abgelehnt werden")
        # Überlange SMTP-Zeile: 500, danach schließt die Bridge die Verbindung.
        with socket.create_connection(("127.0.0.1", SMTP_PORT), timeout=10) as k:
            f = k.makefile("rb")
            f.readline()
            k.sendall(b"A" * 200000 + b"\r\n")
            self.assertTrue(f.readline().startswith(b"500 "))

    def test_04_nur_loopback(self):
        for port in (IMAP_PORT, SMTP_PORT):
            self.assertTrue(port_offen("127.0.0.1", port))
        lan = lan_ip()
        if lan:
            self.assertFalse(any(port_offen(lan, p) for p in (IMAP_PORT, SMTP_PORT)), "Bridge auf LAN-Adresse erreichbar")
        # Lauschende Sockets des Bridge-Prozesses: nur 127.0.0.1, nur die zwei Ports, nie der verbotene Port.
        r = subprocess.run(["lsof", "-nP", "-a", "-p", str(self.prozess.pid), "-iTCP", "-sTCP:LISTEN", "-Fn"],
                           capture_output=True, text=True)
        adressen = sorted(z[1:] for z in r.stdout.splitlines() if z.startswith("n"))
        self.assertEqual(adressen, sorted("127.0.0.1:%d" % p for p in (IMAP_PORT, SMTP_PORT)), r.stdout + r.stderr)
        self.assertNotIn(str(PORT_VERBOTEN), " ".join(adressen))
        hilfe.ergebnis("Bridge nur Loopback", "bestanden", "lauschende Sockets laut lsof: %s; LAN-Adresse %s: zu"
                       % (", ".join(adressen), lan or "nicht ermittelbar"), "make test-bridge (test_04_nur_loopback)")

    def test_05_geraet_gesperrt(self):
        # Admin löscht die Anmeldung der Bridge am Server (x:OAuthGrant/set destroy), andere Anmeldungen bleiben.
        alice = {"bearer": hilfe.geraet_anmelden(hilfe.client_registrieren("pruef-bridge-alice"), "alice")[1]["access_token"]}
        kid = konto_id(alice)
        r = hilfe.jmap(hilfe.admin(), [
            ["x:OAuthGrant/query", {"accountId": kid}, "q"],
            ["x:OAuthGrant/get", {"accountId": kid, "#ids": {"resultOf": "q", "name": "x:OAuthGrant/query", "path": "/ids"},
                                  "properties": ["clientName"]}, "g"]], using=hilfe.USING_ADMIN)
        ids = [g["id"] for g in r[1]["list"] if g.get("clientName") == GERAET]
        self.assertEqual(len(ids), 1, r[1])
        r = hilfe.jmap(hilfe.admin(), [["x:OAuthGrant/set", {"accountId": kid, "destroy": ids}, "d"]],
                       using=hilfe.USING_ADMIN)
        self.assertEqual(r[0].get("destroyed"), ids)
        fehler = []

        def gesperrt():
            m = self.imap()  # lokale Anmeldung bleibt möglich, der Server-Zugriff nicht
            try:
                typ, daten = m.select("INBOX", readonly=True)  # EXAMINE: die Bridge ist nur lesend
                fehler[:] = [b" ".join(daten).decode(errors="replace")]
                return typ == "NO"
            finally:
                m.logout()

        sekunden = hilfe.warten_bis(gesperrt, 60, 2)
        self.assertIsNotNone(sekunden, "Lesen über die Bridge geht nach der Sperre weiter")
        self.assertIn("gesperrt", fehler[0])
        with smtplib.SMTP("127.0.0.1", SMTP_PORT, timeout=60) as s:
            s.login(ALICE, self.passwort)
            with self.assertRaises(smtplib.SMTPDataError) as e:
                s.sendmail(ALICE, [BOB], "Subject: gesperrt\r\n\r\nx\r\n")
            self.assertEqual(e.exception.smtp_code, 554)
        self.assertEqual(hilfe.api_status(alice), 200, "andere Anmeldung von alice muss gültig bleiben")
        hilfe.ergebnis("Bridge Sperre", "bestanden", "Anmeldung der Bridge am Server gelöscht; IMAP-SELECT abgelehnt nach "
                       "%s s mit: %s; SMTP DATA 554; andere Anmeldung von alice weiter gültig" % (sekunden, fehler[0][:120]),
                       "make test-bridge (test_05_geraet_gesperrt)")


if __name__ == "__main__":
    unittest.main()
