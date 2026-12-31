"""Bridge-Test mit fertigen IMAP-Programmen statt Python: mbsync (isync) gleicht ein lokales Maildir ab, curl liest.
Beide sind eigenständige IMAP-Clients mit eigenem Parser. Aufruf über make test-bridge-programme (braucht mbsync und curl).
Kein Ersatz für Apple Mail, Outlook oder Thunderbird: die bleiben von Hand zu prüfen."""
import email
import email.policy
import os
import shutil
import subprocess
import tempfile
import unittest
import uuid

import hilfe
from bridge_start import IMAP_PORT, bridge_starten
from test_pruefaufbau import konto_id, mail_senden

ALICE, BOB = hilfe.adresse("alice"), hilfe.adresse("bob")


class BridgeProgramme(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        for programm in ("mbsync", "curl"):
            assert shutil.which(programm), "%s fehlt (unter Ubuntu: apt-get install isync curl)" % programm
        bridge_starten(cls, "bridge-programme-test")
        cls.bob = {"bearer": hilfe.geraet_anmelden(hilfe.client_registrieren("pruef-prog-bob"), "bob")[1]["access_token"]}
        cls.alice = {"bearer": hilfe.geraet_anmelden(hilfe.client_registrieren("pruef-prog-alice"), "alice")[1]["access_token"]}
        cls.kid = konto_id(cls.alice)
        cls.kennung = uuid.uuid4().hex[:8]
        arbeit = tempfile.TemporaryDirectory(prefix="mailbridge-mbsync-")
        cls.addClassCleanup(arbeit.cleanup)
        cls.arbeit = arbeit.name
        cls.maildir = os.path.join(cls.arbeit, "mail")
        os.makedirs(cls.maildir)
        cls.konfig = os.path.join(cls.arbeit, "mbsyncrc")
        # Das lokale Passwort steht nicht in der Datei: mbsync holt es aus der Umgebung dieses Tests.
        with open(cls.konfig, "w") as f:
            f.write("""IMAPAccount bridge
Host 127.0.0.1
Port %d
User %s
PassCmd "printenv PA_LOKALES_PASSWORT"
SSLType None
AuthMechs LOGIN

IMAPStore fern
Account bridge

MaildirStore lokal
Path %s/
Inbox %s/INBOX
SubFolders Verbatim

Channel alles
Far :fern:
Near :lokal:
Patterns *
Create Near
Expunge Both
Sync All
SyncState *
""" % (IMAP_PORT, ALICE, cls.maildir, cls.maildir))

    def mbsync(self):
        r = subprocess.run(["mbsync", "-c", self.konfig, "-a"], capture_output=True, text=True, timeout=180,
                           env=dict(os.environ, PA_LOKALES_PASSWORT=self.passwort))
        self.assertEqual(r.returncode, 0, "mbsync: %s %s" % (r.stdout, r.stderr))
        return r.stdout + r.stderr

    def curl(self, pfad, befehl=None):
        argv = ["curl", "-sS", "-m", "30", "-K", "-", "--url", "imap://127.0.0.1:%d/%s" % (IMAP_PORT, pfad)]
        if befehl:
            argv += ["-X", befehl]
        r = subprocess.run(argv, input='user = "%s:%s"\n' % (ALICE, self.passwort), capture_output=True, text=True, timeout=60)
        self.assertEqual(r.returncode, 0, "curl: %s" % r.stderr)
        return r.stdout

    def lokale_mails(self, ordner):
        """Betreff -> Pfad aller Mails eines lokalen Maildir-Ordners."""
        aus = {}
        for unter in ("cur", "new"):
            verzeichnis = os.path.join(self.maildir, ordner, unter)
            for name in os.listdir(verzeichnis) if os.path.isdir(verzeichnis) else []:
                pfad = os.path.join(verzeichnis, name)
                with open(pfad, "rb") as f:
                    aus[email.message_from_binary_file(f, policy=email.policy.default)["Subject"]] = pfad
        return aus

    def jmap_mails(self, betreff):
        r = hilfe.jmap(self.alice, [
            ["Email/query", {"accountId": self.kid, "limit": 500}, "q"],
            ["Email/get", {"accountId": self.kid, "#ids": {"resultOf": "q", "name": "Email/query", "path": "/ids"},
                           "properties": ["subject", "keywords", "mailboxIds"]}, "g"]])
        return [m for m in r[1]["list"] if m["subject"] == betreff]

    def rolle_ordner(self, rolle):
        r = hilfe.jmap(self.alice, [["Mailbox/get", {"accountId": self.kid}, "m"]])
        return next(m for m in r[0]["list"] if m.get("role") == rolle)

    def test_01_mbsync_gleicht_ab(self):
        b1, b2 = "mbsync eins %s" % self.kennung, "mbsync zwei %s" % self.kennung
        for b in (b1, b2):
            mail_senden(self.bob, BOB, ALICE, b, "Text zu " + b)
            self.assertIsNotNone(hilfe.warten_bis(lambda: bool(self.jmap_mails(b)), 30, 1))
        self.mbsync()
        lokal = self.lokale_mails("INBOX")
        self.assertIn(b1, lokal)
        self.assertIn(b2, lokal)
        with open(lokal[b1], "rb") as f:
            self.assertIn(b"Text zu " + b1.encode(), f.read())
        entwuerfe = self.rolle_ordner("drafts")["name"]
        self.assertTrue(os.path.isdir(os.path.join(self.maildir, entwuerfe)), "Ordner %s fehlt lokal: %s"
                        % (entwuerfe, os.listdir(self.maildir)))
        # Zweiter Lauf ohne Änderung: nichts wird neu geladen (UIDs und UIDVALIDITY sind stabil).
        dateien = sorted(self.lokale_mails("INBOX").values())
        self.mbsync()
        self.assertEqual(sorted(self.lokale_mails("INBOX").values()), dateien)
        # Lokal als gelesen markieren (Maildir-Flag S) -> STORE am Server.
        neu = os.path.join(self.maildir, "INBOX", "cur", os.path.basename(lokal[b1]).split(":2,")[0] + ":2,S")
        os.rename(lokal[b1], neu)
        # Lokal einen Entwurf anlegen -> APPEND am Server.
        b3 = "mbsync Entwurf %s" % self.kennung
        with open(os.path.join(self.maildir, entwuerfe, "new", "%s.test" % uuid.uuid4().hex), "w", newline="") as f:
            f.write("From: %s\r\nTo: %s\r\nSubject: %s\r\nMessage-ID: <%s@example.test>\r\n\r\nEntwurf.\r\n"
                    % (ALICE, BOB, b3, uuid.uuid4().hex))
        # Lokal löschen (Maildir-Flag T) -> \\Deleted und EXPUNGE am Server.
        os.rename(lokal[b2], os.path.join(self.maildir, "INBOX", "cur", os.path.basename(lokal[b2]).split(":2,")[0] + ":2,T"))
        self.mbsync()
        self.assertTrue(self.jmap_mails(b1)[0]["keywords"].get("$seen"), "gelesen-Markierung kam nicht am Server an")
        entwurf = self.jmap_mails(b3)
        self.assertEqual(len(entwurf), 1, "Entwurf kam nicht am Server an")
        self.assertEqual(list(entwurf[0]["mailboxIds"]), [self.rolle_ordner("drafts")["id"]])
        self.assertEqual(self.jmap_mails(b2), [], "gelöschte Mail ist am Server noch da")
        # Änderung am Server -> lokal: Markierung per JMAP setzen, mbsync holt sie.
        hilfe.jmap(self.alice, [["Email/set", {"accountId": self.kid, "update": {
            self.jmap_mails(b1)[0]["id"]: {"keywords/$flagged": True}}}, "u"]])
        self.mbsync()
        self.assertRegex(os.path.basename(self.lokale_mails("INBOX")[b1]), r":2,FS$")
        self.mbsync()
        self.assertEqual(len(self.jmap_mails(b3)), 1, "erneuter Lauf darf nichts doppelt anlegen")
        hilfe.ergebnis("Bridge mit mbsync", "bestanden", "mbsync (isync) gleicht alle Ordner in ein Maildir ab: neue Mails, "
                       "zweiter Lauf ohne Neuladen, \\Seen und Löschen zum Server, neuer Entwurf per APPEND, "
                       "Markierung vom Server zurück; Gegenprobe per JMAP", "make test-bridge-programme (test_01)")

    def test_02_curl_liest(self):
        betreff = "curl %s" % self.kennung
        mail_senden(self.bob, BOB, ALICE, betreff, "Text für curl")
        self.assertIsNotNone(hilfe.warten_bis(lambda: bool(self.jmap_mails(betreff)), 30, 1))
        self.assertIn("INBOX", self.curl(""))
        self.assertIn("EXISTS", self.curl("INBOX", "EXAMINE INBOX"))
        gefunden = []

        def suchen():
            gefunden[:] = self.curl("INBOX", "UID SEARCH SUBJECT \"%s\"" % betreff).replace("* SEARCH", "").split()
            return bool(gefunden)
        self.assertIsNotNone(hilfe.warten_bis(suchen, 30, 1), "curl findet die Mail nicht")
        mail = email.message_from_string(self.curl("INBOX;UID=%s" % gefunden[0]), policy=email.policy.default)
        self.assertEqual(mail["Subject"], betreff)
        self.assertIn("Text für curl", mail.get_body(("plain",)).get_content())
        hilfe.ergebnis("Bridge mit curl", "bestanden", "curl listet Ordner, sucht und lädt eine Mail über IMAP",
                       "make test-bridge-programme (test_02)")


if __name__ == "__main__":
    unittest.main()
