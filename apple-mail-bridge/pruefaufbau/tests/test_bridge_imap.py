"""Bridge-Test für die IMAP-Befehle, die ein echtes Mail-Programm braucht (Aufruf über make test-bridge).
Client ist Python imaplib und smtplib. Die Abläufe folgen dem, was Apple Mail, Thunderbird und Outlook senden:
Ordnerliste mit Sonderordnern, Kopfzeilen für die Liste, BODYSTRUCTURE und einzelne Teile, Markierungen,
Verschieben in den Papierkorb, Entwurf ablegen, Senden mit Kopie in "Gesendet", NOOP und IDLE für neue Mails.
Gegenprobe jeweils direkt am Server per JMAP. Die Tests laufen in der Reihenfolge ihrer Nummern."""
import base64
import email
import email.message
import email.policy
import imaplib
import os
import re
import smtplib
import socket
import time
import unittest
import uuid

import hilfe
from bridge_start import IMAP_PORT, SMTP_PORT, bridge_starten
from test_pruefaufbau import konto_id, mail_senden

GERAET = "bridge-imap-test"
ALICE, BOB = hilfe.adresse("alice"), hilfe.adresse("bob")
LISTE = re.compile(rb'\((?P<attr>[^)]*)\) "(?P<trenner>.)" "?(?P<name>.*?)"?$')


def utf7(name):
    """Ordnername in modified UTF-7 (RFC 3501), nur für den Test."""
    aus, warte = "", ""

    def leeren():
        nonlocal aus, warte
        if warte:
            aus += "&" + base64.b64encode(warte.encode("utf-16-be")).decode().rstrip("=").replace("/", ",") + "-"
            warte = ""
    for c in name:
        if " " <= c <= "~":
            leeren()
            aus += "&-" if c == "&" else c
        else:
            warte += c
    leeren()
    return aus


def q(name):
    return '"%s"' % utf7(name).replace("\\", "\\\\").replace('"', '\\"')


def uid_aus(zeile):
    return int(re.search(rb"UID (\d+)", zeile).group(1))


class BridgeImap(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        bridge_starten(cls, GERAET)
        # Eigene Anmeldungen des Tests (nicht der Bridge) für die Gegenprobe per JMAP.
        cls.bob = {"bearer": hilfe.geraet_anmelden(hilfe.client_registrieren("pruef-imap-bob"), "bob")[1]["access_token"]}
        cls.alice = {"bearer": hilfe.geraet_anmelden(hilfe.client_registrieren("pruef-imap-alice"), "alice")[1]["access_token"]}
        cls.kid = konto_id(cls.alice)
        cls.kennung = uuid.uuid4().hex[:8]

    # ---- Hilfen ---------------------------------------------------------
    def imap(self):
        m = imaplib.IMAP4("127.0.0.1", IMAP_PORT, timeout=60)
        m.login(ALICE, self.passwort)
        self.addCleanup(self.schliessen, m)
        return m

    @staticmethod
    def schliessen(m):
        try:
            m.logout()
        except Exception:  # Verbindung schon zu
            pass

    def ordner(self, m):
        """Ordner laut LIST: Name -> Attribute (Kleinbuchstaben)."""
        typ, daten = m.list('""', '"*"')
        self.assertEqual(typ, "OK", daten)
        aus = {}
        for z in daten:
            t = LISTE.match(z)
            self.assertIsNotNone(t, z)
            aus[t.group("name").decode()] = t.group("attr").decode().lower().split()
        return aus

    def sonderordner(self, m, attribut):
        namen = [n for n, a in self.ordner(m).items() if attribut in a]
        self.assertEqual(len(namen), 1, "genau ein Ordner mit %s erwartet: %s" % (attribut, namen))
        return namen[0]

    def jmap_mails(self, betreff):
        """Mails von alice mit diesem Betreff direkt am Server. Ohne Textsuche: deren Index hinkt nach."""
        r = hilfe.jmap(self.alice, [
            ["Email/query", {"accountId": self.kid, "limit": 500}, "q"],
            ["Email/get", {"accountId": self.kid, "#ids": {"resultOf": "q", "name": "Email/query", "path": "/ids"},
                           "properties": ["subject", "keywords", "mailboxIds", "messageId", "receivedAt"]}, "g"]])
        return [m for m in r[1]["list"] if m["subject"] == betreff]

    def jmap_ordner(self):
        r = hilfe.jmap(self.alice, [["Mailbox/get", {"accountId": self.kid}, "m"]])
        return {m["id"]: m for m in r[0]["list"]}

    def von_bob(self, betreff, text="Text"):
        mail_senden(self.bob, BOB, ALICE, betreff, text)
        self.assertIsNotNone(hilfe.warten_bis(lambda: bool(self.jmap_mails(betreff)), 30, 1), "Mail von bob kam nicht an")

    def uids(self, m, kriterium):
        typ, daten = m.uid("SEARCH", None, *kriterium.split(" "))
        self.assertEqual(typ, "OK", daten)
        return [int(x) for x in daten[0].split()] if daten and daten[0] else []

    def uid_von(self, m, betreff):
        """UID der einen Mail mit diesem Betreff im offenen Ordner. SUBJECT sucht der Server über seinen
        Textindex; der hinkt einer neuen Mail kurz nach, deshalb mit Wartezeit."""
        gefunden = []

        def suchen():
            typ, daten = m.uid("SEARCH", "CHARSET", "UTF-8", "SUBJECT", '"%s"' % betreff)
            self.assertEqual(typ, "OK", daten)
            gefunden[:] = daten[0].split()
            return bool(gefunden)
        hilfe.warten_bis(suchen, 30, 1)
        self.assertEqual(len(gefunden), 1, "genau eine Mail mit Betreff %s erwartet: %s" % (betreff, gefunden))
        return int(gefunden[0])

    def teil(self, m, uid, was):
        """Ein Literal aus UID FETCH, z. B. BODY.PEEK[1]."""
        typ, daten = m.uid("FETCH", str(uid), "(%s)" % was)
        self.assertEqual(typ, "OK", daten)
        self.assertIsInstance(daten[0], tuple, "kein Literal in der Antwort auf %s: %r" % (was, daten))
        return daten[0][1]

    def flags(self, m, uid):
        typ, daten = m.uid("FETCH", str(uid), "(FLAGS)")
        self.assertEqual(typ, "OK", daten)
        # $hasattachment und $hasnoattachment setzt Stalwart selbst.
        return sorted(f.decode().lower() for f in imaplib.ParseFlags(daten[0]) if not f.lower().startswith(b"$has"))

    # ---- Tests ----------------------------------------------------------
    def test_01_faehigkeiten_und_ordner(self):
        m = self.imap()
        typ, daten = m.capability()
        faehig = daten[0].decode().split()
        for f in ("IMAP4rev1", "IDLE", "UIDPLUS", "MOVE", "SPECIAL-USE", "CHILDREN", "UNSELECT", "NAMESPACE", "AUTH=PLAIN"):
            self.assertIn(f, faehig)
        for f in ("STARTTLS", "LITERAL+", "CONDSTORE", "QRESYNC", "ESEARCH", "SORT", "THREAD"):
            self.assertNotIn(f, faehig, "nicht umgesetzt, darf nicht angeboten werden")
        self.assertEqual(m.namespace()[0], "OK")
        alle = self.ordner(m)
        self.assertIn("INBOX", alle)
        rollen = {m["role"] for m in self.jmap_ordner().values() if m.get("role")}
        for rolle, attribut in (("drafts", "\\drafts"), ("sent", "\\sent"), ("trash", "\\trash"), ("junk", "\\junk")):
            if rolle in rollen:
                self.sonderordner(m, attribut)
        for pflicht in ("drafts", "sent", "trash"):
            self.assertIn(pflicht, rollen, "Test-Server hat keinen Ordner mit Rolle %s" % pflicht)
        self.assertEqual(len(alle), len(self.jmap_ordner()), "LIST zeigt nicht alle Ordner des Servers")
        typ, daten = m.lsub('""', '"*"')
        self.assertEqual((typ, len(daten)), ("OK", len(alle)))
        # LIST "" "" nennt nur den Trenner.
        typ, daten = m.list('""', '""')
        self.assertIn(b'\\Noselect', daten[0])
        # Ordner mit Umlaut und Unterordner anlegen, umbenennen, löschen. Gegenprobe am Server.
        name = "Prüfung %s" % self.kennung
        self.assertEqual(m.create(q(name + "/Unter"))[0], "OK")
        alle = self.ordner(m)
        self.assertIn(utf7(name), alle)
        self.assertIn("\\haschildren", alle[utf7(name)])
        self.assertIn("\\hasnochildren", alle[utf7(name + "/Unter")])
        self.assertIn(name, [o["name"] for o in self.jmap_ordner().values()])
        self.assertEqual(m.create(q(name))[0], "NO", "doppeltes Anlegen muss scheitern")
        self.assertEqual(m.rename(q(name + "/Unter"), q(name + "/Neu & alt"))[0], "OK")
        self.assertIn("Neu & alt", [o["name"] for o in self.jmap_ordner().values()])
        typ, daten = m.status(q(name + "/Neu & alt"), "(MESSAGES UIDNEXT UIDVALIDITY UNSEEN RECENT)")
        self.assertEqual(typ, "OK", daten)
        self.assertRegex(daten[0], rb"MESSAGES 0 UIDNEXT 1 UIDVALIDITY [1-9]\d* UNSEEN 0 RECENT 0")
        self.assertEqual(m.delete(q(name))[0], "NO", "Ordner mit Unterordner darf nicht gelöscht werden")
        self.assertEqual(m.delete(q(name + "/Neu & alt"))[0], "OK")
        self.assertEqual(m.delete(q(name))[0], "OK")
        self.assertNotIn(name, [o["name"] for o in self.jmap_ordner().values()])
        self.assertEqual(m.delete("INBOX")[0], "NO")
        self.assertEqual(m.delete(q(self.sonderordner(m, "\\trash")))[0], "NO", "Systemordner bleibt")
        self.assertEqual(m.select(q("gibt es nicht " + self.kennung))[0], "NO")
        hilfe.ergebnis("Bridge Ordner", "bestanden", "LIST zeigt alle %d Ordner des Servers mit SPECIAL-USE; CREATE, RENAME, "
                       "DELETE, STATUS mit Umlaut und Unterordner; Gegenprobe per JMAP" % len(alle),
                       "make test-bridge (test_bridge_imap test_01)")

    def test_02_uids_bleiben(self):
        b1, b2 = "UID eins " + self.kennung, "UID zwei " + self.kennung
        self.von_bob(b1)
        self.von_bob(b2)
        m = self.imap()
        typ, daten = m.select("INBOX")
        self.assertEqual(typ, "OK", daten)
        self.assertGreaterEqual(int(daten[0]), 2)
        uv = m.response("UIDVALIDITY")[1][0]
        naechste = int(m.response("UIDNEXT")[1][0])
        self.assertIn(b"\\*", m.response("PERMANENTFLAGS")[1][0])
        u1, u2 = self.uid_von(m, b1), self.uid_von(m, b2)
        self.assertLess(u1, u2)
        self.assertLess(u2, naechste)
        # Zweite Verbindung und erneutes SELECT: gleiche UIDVALIDITY, gleiche UIDs.
        n = self.imap()
        n.select("INBOX")
        self.assertEqual(n.response("UIDVALIDITY")[1][0], uv)
        self.assertEqual((self.uid_von(n, b1), self.uid_von(n, b2)), (u1, u2))
        m.select("INBOX")
        self.assertEqual(m.response("UIDVALIDITY")[1][0], uv)
        typ, daten = m.status("INBOX", "(UIDNEXT UIDVALIDITY MESSAGES)")
        self.assertIn(b"UIDVALIDITY " + uv, daten[0])
        self.assertIn(b"UIDNEXT %d" % naechste, daten[0])
        # Nummern und UIDs passen zusammen: UID FETCH und FETCH liefern dieselbe Mail.
        typ, daten = m.uid("FETCH", str(u2), "(UID RFC822.SIZE)")
        nummer = int(daten[0].split()[0])
        typ, daten = m.fetch(str(nummer), "(UID)")
        self.assertEqual(uid_aus(daten[0]), u2)
        # Die Zuordnung liegt im Datenordner und enthält weder Passwort noch Token noch Betreff.
        pfad = os.path.join(self.datenordner, "uids.json")
        self.assertTrue(os.path.exists(pfad))
        for name in os.listdir(self.datenordner):
            with open(os.path.join(self.datenordner, name), "rb") as f:
                inhalt = f.read()
            for geheim in (self.passwort.encode(), self.alice["bearer"].encode(), b1.encode(), b"refresh", b"Bearer"):
                self.assertNotIn(geheim, inhalt, "Geheimnis oder Mailinhalt in %s" % name)
        hilfe.ergebnis("Bridge UIDs", "bestanden", "UIDVALIDITY %s und UIDs gleich über zwei Verbindungen und erneutes SELECT; "
                       "Dateien im Datenordner (%s) ohne Passwort, Token, Betreff"
                       % (uv.decode(), ", ".join(sorted(os.listdir(self.datenordner)))),
                       "make test-bridge (test_bridge_imap test_02)")

    def test_03_fetch_wie_mail_programme(self):
        betreff = "Anhang %s" % self.kennung
        mail = email.message.EmailMessage(policy=email.policy.SMTP)
        mail["From"], mail["To"], mail["Subject"] = BOB, ALICE, betreff
        mail["Message-ID"] = "<%s@example.test>" % uuid.uuid4().hex
        mail["Date"] = "Tue, 08 Dec 2026 12:00:00 +0100"
        mail.set_content("Hallo Alice,\r\nGrüße mit Umlaut.\r\n")
        mail.add_alternative("<p>Hallo <b>Alice</b></p>\r\n", subtype="html")
        anhang = bytes(range(256)) * 20
        mail.add_attachment(anhang, maintype="application", subtype="octet-stream", filename="daten ä.bin")
        roh = mail.as_bytes()
        m = self.imap()
        m.select("INBOX")
        typ, daten = m.append("INBOX", None, imaplib.Time2Internaldate(time.time()), roh)
        self.assertEqual(typ, "OK", daten)
        uid = int(re.search(rb"APPENDUID \d+ (\d+)", daten[0]).group(1))
        self.assertEqual(m.noop()[0], "OK")
        self.assertEqual(self.uid_von(m, betreff), uid)
        # Thunderbird: Kopfzeilen für die Liste, ohne die Mail zu laden.
        typ, daten = m.uid("FETCH", "1:*", "(UID RFC822.SIZE FLAGS BODY.PEEK[HEADER.FIELDS (From To Cc Bcc Subject Date "
                           "Message-ID Priority X-Priority References Newsgroups In-Reply-To Content-Type Reply-To)])")
        self.assertEqual(typ, "OK", daten)
        koepfe = {uid_aus(d[0]): d for d in daten if isinstance(d, tuple)}
        self.assertGreaterEqual(len(koepfe), 3)
        kopf = email.message_from_bytes(koepfe[uid][1], policy=email.policy.default)
        self.assertEqual((kopf["Subject"], kopf["From"], kopf["To"], kopf["Message-ID"]),
                         (betreff, BOB, ALICE, mail["Message-ID"]))
        self.assertTrue(kopf["Content-Type"].startswith("multipart/mixed"))
        self.assertTrue(koepfe[uid][1].endswith(b"\r\n\r\n"))
        self.assertIn(b"RFC822.SIZE %d" % len(roh), koepfe[uid][0])
        # Apple Mail: INTERNALDATE dazu, Namen klein geschrieben.
        typ, daten = m.uid("FETCH", str(uid), "(INTERNALDATE UID RFC822.SIZE FLAGS BODY.PEEK[HEADER.FIELDS (date subject from "
                           "to cc message-id in-reply-to references content-type x-priority list-id)])")
        self.assertEqual(typ, "OK", daten)
        self.assertIsNotNone(imaplib.Internaldate2tuple(daten[0][0]), daten[0][0])
        self.assertAlmostEqual(time.mktime(imaplib.Internaldate2tuple(daten[0][0])), time.time(), delta=300)
        self.assertEqual(email.message_from_bytes(daten[0][1], policy=email.policy.default)["subject"], betreff)
        # Ganze Mail: Byte für Byte gleich, RFC822.SIZE stimmt.
        self.assertEqual(self.teil(m, uid, "BODY.PEEK[]"), roh)
        self.assertEqual(self.teil(m, uid, "RFC822.HEADER") + self.teil(m, uid, "BODY.PEEK[TEXT]"), roh)
        self.assertEqual(self.teil(m, uid, "BODY.PEEK[HEADER]"), roh[:roh.index(b"\r\n\r\n") + 4])
        # Große Mails holen Mail-Programme in Stücken.
        stuecke = b"".join(self.teil(m, uid, "BODY.PEEK[]<%d.1000>" % a) for a in range(0, len(roh), 1000))
        self.assertEqual(stuecke, roh)
        typ, daten = m.uid("FETCH", str(uid), "(BODY.PEEK[]<10.20>)")
        self.assertIn(b"BODY[]<10> {20}", daten[0][0])
        # BODYSTRUCTURE und einzelne Teile.
        typ, daten = m.uid("FETCH", str(uid), "(BODYSTRUCTURE)")
        self.assertEqual(typ, "OK", daten)
        struktur = b" ".join(d if isinstance(d, bytes) else b" ".join(d) for d in daten).lower()
        for wort in (b'"text" "plain"', b'"text" "html"', b'"alternative"', b'"mixed"', b'"application" "octet-stream"',
                     b'"base64"', b'"attachment"', b'"boundary"'):
            self.assertIn(wort, struktur)
        self.assertEqual(self.teil(m, uid, "BODY.PEEK[1.1]").decode(mail.get_body(("plain",)).get_content_charset() or "utf-8")
                         .replace("=\r\n", ""), mail.get_body(("plain",)).as_bytes().split(b"\r\n\r\n", 1)[1].decode().replace("=\r\n", ""))
        self.assertIn(b"<p>Hallo <b>Alice</b></p>", self.teil(m, uid, "BODY.PEEK[1.2]"))
        self.assertEqual(base64.b64decode(self.teil(m, uid, "BODY.PEEK[2]")), anhang)
        mime = self.teil(m, uid, "BODY.PEEK[2.MIME]")
        self.assertIn(b"application/octet-stream", mime)
        self.assertTrue(mime.endswith(b"\r\n\r\n"))
        typ, daten = m.uid("FETCH", str(uid), "(BODY.PEEK[7])")
        self.assertIn(b"BODY[7] NIL", daten[0])
        # ENVELOPE.
        typ, daten = m.uid("FETCH", str(uid), "(ENVELOPE)")
        self.assertIn(betreff.encode(), daten[0])
        self.assertIn(b'"bob" "example.test"', daten[0])
        # BODY.PEEK lässt die Mail ungelesen, BODY[] markiert sie als gelesen (auch am Server).
        self.assertNotIn("\\seen", self.flags(m, uid))
        typ, daten = m.uid("FETCH", str(uid), "(BODY[1.2])")
        self.assertIn(b"\\Seen", b" ".join(d if isinstance(d, bytes) else d[0] for d in daten))
        self.assertIn("\\seen", self.flags(m, uid))
        self.assertTrue(self.jmap_mails(betreff)[0]["keywords"].get("$seen"))
        # Nur lesend geöffnet: BODY[] markiert nicht.
        b2 = "Nur lesen %s" % self.kennung
        self.von_bob(b2)
        m.select("INBOX", readonly=True)
        u2 = self.uid_von(m, b2)
        self.assertIn(b2.encode(), self.teil(m, u2, "BODY[]"))
        self.assertFalse(self.jmap_mails(b2)[0]["keywords"].get("$seen"))
        self.assertEqual(m.uid("STORE", str(u2), "+FLAGS", "(\\Seen)")[0], "NO")
        hilfe.ergebnis("Bridge FETCH", "bestanden", "Mail mit Text, HTML und Anhang (%d Byte): Kopfzeilen-Abruf wie Thunderbird "
                       "und Apple Mail, BODY[] byte-gleich, Stücke, BODYSTRUCTURE, Teile 1.1, 1.2, 2, 2.MIME, ENVELOPE, "
                       "INTERNALDATE; \\Seen nur ohne PEEK" % len(roh), "make test-bridge (test_bridge_imap test_03)")

    def test_04_markieren_und_suchen(self):
        b1, b2 = "Suche A %s" % self.kennung, "Suche B %s" % self.kennung
        self.von_bob(b1, "Inhalt mit Kennwort Leuchtturm")
        self.von_bob(b2)
        m = self.imap()
        m.select("INBOX")
        u1, u2 = self.uid_von(m, b1), self.uid_von(m, b2)
        self.assertEqual(m.uid("STORE", "%d,%d" % (u1, u2), "+FLAGS", "(\\Flagged)")[0], "OK")
        typ, daten = m.uid("STORE", str(u1), "+FLAGS", "(\\Seen \\Answered $Forwarded)")
        self.assertEqual(typ, "OK", daten)
        self.assertIn(b"\\Seen", daten[0])
        self.assertEqual(self.flags(m, u1), ["$forwarded", "\\answered", "\\flagged", "\\seen"])
        kw = self.jmap_mails(b1)[0]["keywords"]
        self.assertEqual({k for k, v in kw.items() if v and not k.startswith("$has")},
                         {"$flagged", "$seen", "$answered", "$forwarded"})
        # .SILENT antwortet ohne FETCH.
        typ, daten = m.uid("STORE", str(u2), "-FLAGS.SILENT", "(\\Flagged)")
        self.assertEqual((typ, daten), ("OK", [None]))
        self.assertNotIn("$flagged", self.jmap_mails(b2)[0]["keywords"])
        self.assertNotIn("\\flagged", self.flags(m, u2))
        # FLAGS ersetzt alles.
        self.assertEqual(m.uid("STORE", str(u2), "FLAGS", "(\\Draft)")[0], "OK")
        self.assertEqual(self.flags(m, u2), ["\\draft"])
        self.assertEqual(m.uid("STORE", str(u2), "FLAGS", "()")[0], "OK")
        self.assertEqual([k for k in self.jmap_mails(b2)[0]["keywords"] if not k.startswith("$has")], [])
        # Suche: Markierungen und Mengen wertet die Bridge aus, Text der Server.
        self.assertIn(u1, self.uids(m, "FLAGGED"))
        self.assertNotIn(u2, self.uids(m, "FLAGGED"))
        self.assertIn(u2, self.uids(m, "UNSEEN"))
        self.assertNotIn(u1, self.uids(m, "UNSEEN"))
        self.assertIn(u1, self.uids(m, "SEEN ANSWERED KEYWORD $Forwarded"))
        self.assertEqual(self.uids(m, "UID %d:%d NOT SEEN" % (u1, u2)), [u2])
        self.assertEqual(self.uids(m, "UID %d,%d OR SEEN DELETED" % (u1, u2)), [u1])
        self.assertEqual(self.uids(m, "DELETED UID %d:%d" % (u1, u2)), [])
        alle = self.uids(m, "ALL")
        self.assertEqual(alle, sorted(alle))
        self.assertEqual(self.uids(m, "UID 1:*"), alle)
        self.assertEqual(self.uids(m, "UNDELETED"), alle)
        self.assertEqual(self.uids(m, "SINCE 1-Jan-2020 BEFORE 1-Jan-2100 LARGER 1 SMALLER 100000000"), alle)
        self.assertEqual(self.uids(m, "BEFORE 1-Jan-2020"), [])
        typ, daten = m.uid("SEARCH", "CHARSET", "UTF-8", "BODY", "Leuchtturm")
        self.assertEqual([int(x) for x in daten[0].split()], [u1])
        typ, daten = m.uid("SEARCH", None, "FROM", '"bob@example.test"', "SUBJECT", '"%s"' % b2)
        self.assertEqual([int(x) for x in daten[0].split()], [u2])
        # Ohne UID: Nachrichtennummern.
        typ, daten = m.search(None, "FLAGGED")
        nummern = [int(x) for x in daten[0].split()]
        typ, daten = m.fetch(",".join(map(str, nummern)), "(UID)")
        self.assertIn(u1, [uid_aus(d) for d in daten])
        self.assertEqual(m.uid("SEARCH", "CHARSET", "KOI8-R", "ALL")[0], "NO")
        hilfe.ergebnis("Bridge STORE und SEARCH", "bestanden", "\\Seen, \\Flagged, \\Answered, \\Draft und $Forwarded gesetzt und "
                       "gelöscht, am Server als Keywords gefunden; SEARCH nach Markierung, UID, Datum, Größe, Text, Absender",
                       "make test-bridge (test_bridge_imap test_04)")

    def test_05_kopieren_verschieben_loeschen(self):
        betreff = "Ablage %s" % self.kennung
        self.von_bob(betreff)
        m = self.imap()
        ziel = "Archiv %s" % self.kennung
        self.assertEqual(m.create(q(ziel))[0], "OK")
        m.select("INBOX")
        uid = self.uid_von(m, betreff)
        self.assertEqual(m.uid("COPY", str(uid), q("fehlt " + self.kennung))[0], "NO")
        typ, daten = m.uid("COPY", str(uid), q(ziel))
        self.assertEqual(typ, "OK", daten)
        kopie = re.search(rb"(\d+) (\d+) (\d+)", m.response("COPYUID")[1][0])
        self.assertIsNotNone(kopie, daten)
        self.assertEqual(int(kopie.group(2)), uid)
        self.assertEqual(len(self.jmap_mails(betreff)), 2, "COPY muss eine zweite Mail anlegen")
        # Die Kopie hat eigene Markierungen.
        self.assertEqual(m.uid("STORE", str(uid), "+FLAGS", "(\\Flagged)")[0], "OK")
        n = self.imap()
        typ, daten = n.select(q(ziel))
        self.assertEqual((typ, daten), ("OK", [b"1"]))
        self.assertEqual(n.response("UIDVALIDITY")[1][0], kopie.group(1))
        self.assertEqual(self.uid_von(n, betreff), int(kopie.group(3)))
        self.assertNotIn("\\flagged", self.flags(n, int(kopie.group(3))))
        # Löschen wie ein Mail-Programm ohne MOVE: \Deleted setzen, UID EXPUNGE.
        self.assertEqual(n.uid("STORE", kopie.group(3).decode(), "+FLAGS", "(\\Deleted)")[0], "OK")
        self.assertEqual(self.uids(n, "DELETED"), [int(kopie.group(3))])
        typ, daten = n.uid("EXPUNGE", kopie.group(3).decode())
        self.assertEqual(typ, "OK", daten)
        self.assertEqual(n.response("EXPUNGE")[1], [b"1"])
        self.assertEqual(len(self.jmap_mails(betreff)), 1, "EXPUNGE muss die Kopie am Server löschen")
        self.assertEqual(n.select(q(ziel))[1], [b"0"])
        # Verschieben in den Papierkorb (MOVE, so machen es Apple Mail und Thunderbird).
        papierkorb = self.sonderordner(m, "\\trash")
        typ, daten = m.uid("MOVE", str(uid), '"%s"' % papierkorb)
        self.assertEqual(typ, "OK", daten)
        self.assertTrue(m.response("EXPUNGE")[1])
        self.assertEqual(self.uids(m, "UID %d" % uid), [])
        mails = self.jmap_mails(betreff)
        rollen = [self.jmap_ordner()[o].get("role") for o in mails[0]["mailboxIds"]]
        self.assertEqual((len(mails), rollen), (1, ["trash"]))
        # Im Papierkorb: die Markierung ist mitgekommen, \Deleted nicht. Endgültig löschen mit EXPUNGE.
        m.select('"%s"' % papierkorb)
        u = self.uid_von(m, betreff)
        self.assertEqual(self.flags(m, u), ["\\flagged"])
        self.assertEqual(m.uid("STORE", str(u), "+FLAGS.SILENT", "(\\Deleted)")[0], "OK")
        self.assertEqual(m.expunge()[0], "OK")
        self.assertEqual(self.jmap_mails(betreff), [])
        # CLOSE entfernt gelöschte Mails ohne Meldung, EXAMINE lässt sie stehen.
        b2 = "Schliessen %s" % self.kennung
        self.von_bob(b2)
        m.select("INBOX", readonly=True)
        u2 = self.uid_von(m, b2)
        m.select("INBOX")
        self.assertEqual(m.uid("STORE", str(u2), "+FLAGS", "(\\Deleted)")[0], "OK")
        m.select("INBOX", readonly=True)
        self.assertEqual(m.close()[0], "OK")
        self.assertEqual(len(self.jmap_mails(b2)), 1, "CLOSE nach EXAMINE darf nichts löschen")
        m.select("INBOX")
        self.assertEqual(m.close()[0], "OK")
        self.assertEqual(self.jmap_mails(b2), [])
        self.assertEqual(m.delete(q(ziel))[0], "OK")
        hilfe.ergebnis("Bridge COPY, MOVE, EXPUNGE", "bestanden", "COPY legt eine eigene Mail an (COPYUID), MOVE in den "
                       "Papierkorb, UID EXPUNGE, EXPUNGE und CLOSE löschen am Server; Gegenprobe per JMAP",
                       "make test-bridge (test_bridge_imap test_05)")

    def test_06_entwurf_ablegen(self):
        betreff = "Entwurf %s" % self.kennung
        roh = ("From: %s\r\nTo: %s\r\nSubject: %s\r\nMessage-ID: <%s@example.test>\r\n\r\nNoch nicht fertig.\r\n"
               % (ALICE, BOB, betreff, uuid.uuid4().hex)).encode()
        m = self.imap()
        entwuerfe = self.sonderordner(m, "\\drafts")
        typ, daten = m.append('"%s"' % entwuerfe, "(\\Draft \\Seen)", '"08-Dec-2026 12:00:00 +0100"', roh)
        self.assertEqual(typ, "OK", daten)
        treffer = re.search(rb"APPENDUID (\d+) (\d+)", daten[0])
        m.select('"%s"' % entwuerfe)
        self.assertEqual(m.response("UIDVALIDITY")[1][0], treffer.group(1))
        uid = int(treffer.group(2))
        self.assertEqual(self.teil(m, uid, "BODY.PEEK[]"), roh)
        self.assertEqual(self.flags(m, uid), ["\\draft", "\\seen"])
        typ, daten = m.uid("FETCH", str(uid), "(INTERNALDATE)")
        self.assertIn(b'"08-Dec-2026 11:00:00 +0000"', daten[0])
        mail = self.jmap_mails(betreff)[0]
        self.assertEqual(mail["receivedAt"], "2026-12-08T11:00:00Z")
        self.assertEqual([self.jmap_ordner()[o].get("role") for o in mail["mailboxIds"]], ["drafts"])
        # Mail-Programme ersetzen einen Entwurf: neue Fassung ablegen, alte löschen.
        typ, daten = m.append('"%s"' % entwuerfe, "(\\Draft)", None, roh.replace(b"Noch nicht", b"Jetzt"))
        neu = int(re.search(rb"APPENDUID \d+ (\d+)", daten[0]).group(1))
        self.assertGreater(neu, uid)
        self.assertEqual(m.response("EXISTS")[1][-1], b"2", "APPEND in den offenen Ordner meldet EXISTS")
        m.uid("STORE", str(uid), "+FLAGS.SILENT", "(\\Deleted)")
        self.assertEqual(m.uid("EXPUNGE", str(uid))[0], "OK")
        self.assertEqual(self.uids(m, "ALL"), [neu])
        self.assertEqual(m.append(q("fehlt " + self.kennung), None, None, roh)[0], "NO")
        m.uid("STORE", str(neu), "+FLAGS.SILENT", "(\\Deleted)")
        m.expunge()
        hilfe.ergebnis("Bridge APPEND", "bestanden", "Entwurf mit Markierungen und Datum abgelegt (APPENDUID), byte-gleich "
                       "zurückgelesen, ersetzt und gelöscht; Gegenprobe per JMAP", "make test-bridge (test_bridge_imap test_06)")

    def gesendet(self, betreff):
        ordner = self.jmap_ordner()
        return [m for m in self.jmap_mails(betreff) if [ordner[o].get("role") for o in m["mailboxIds"]] == ["sent"]]

    def test_07_senden_ohne_doppel(self):
        m = self.imap()
        gesendet = self.sonderordner(m, "\\sent")

        def mail(betreff):
            return ("From: %s\r\nTo: %s\r\nSubject: %s\r\nMessage-ID: <%s@example.test>\r\n\r\nHallo Bob.\r\n"
                    % (ALICE, BOB, betreff, uuid.uuid4().hex))

        def kam_an(betreff):
            def da():
                r = hilfe.jmap(self.bob, [["Email/query", {"accountId": konto_id(self.bob), "filter": {"subject": betreff}}, "q"]])
                return len(r[0]["ids"]) == 1
            return hilfe.warten_bis(da, 30, 1) is not None

        # Reihenfolge 1 (Apple Mail, Thunderbird, Outlook): erst SMTP, dann Kopie per APPEND in "Gesendet".
        b1 = "Senden A %s" % self.kennung
        roh = mail(b1)
        with smtplib.SMTP("127.0.0.1", SMTP_PORT, timeout=60) as s:
            s.ehlo("client.example.test")
            self.assertIn("LOGIN", s.esmtp_features["auth"])
            s.user, s.password = ALICE, self.passwort
            s.auth("LOGIN", s.auth_login)  # AUTH LOGIN, wie Outlook
            self.assertEqual(s.sendmail(ALICE, [BOB], roh), {})
        self.assertTrue(kam_an(b1))
        self.assertEqual(len(self.gesendet(b1)), 1, "die Bridge legt die gesendete Mail in Gesendet ab")
        typ, daten = m.append('"%s"' % gesendet, "(\\Seen)", None, roh.encode())
        self.assertEqual(typ, "OK", daten)
        self.assertEqual(len(self.gesendet(b1)), 1, "APPEND derselben Mail darf kein Doppel anlegen")
        m.select('"%s"' % gesendet)
        self.assertEqual(self.uid_von(m, b1), int(re.search(rb"APPENDUID \d+ (\d+)", daten[0]).group(1)))
        # Reihenfolge 2: erst APPEND, dann SMTP.
        b2 = "Senden B %s" % self.kennung
        roh = mail(b2)
        self.assertEqual(m.append('"%s"' % gesendet, "(\\Seen)", None, roh.encode())[0], "OK")
        with smtplib.SMTP("127.0.0.1", SMTP_PORT, timeout=60) as s:
            s.login(ALICE, self.passwort)
            self.assertEqual(s.sendmail(ALICE, [BOB], roh), {})
        self.assertTrue(kam_an(b2))
        self.assertEqual(len(self.gesendet(b2)), 1)
        # Eine andere Mail mit gleichem Betreff bleibt eine eigene Mail.
        self.assertEqual(m.append('"%s"' % gesendet, "(\\Seen)", None, mail(b2).encode())[0], "OK")
        self.assertEqual(len(self.gesendet(b2)), 2)
        # Fremder Absender wird abgelehnt und nicht abgelegt.
        b3 = "Senden C %s" % self.kennung
        with smtplib.SMTP("127.0.0.1", SMTP_PORT, timeout=60) as s:
            s.login(ALICE, self.passwort)
            with self.assertRaises(smtplib.SMTPDataError) as e:
                s.sendmail(BOB, [ALICE], mail(b3))
            self.assertEqual(e.exception.smtp_code, 550)
        self.assertEqual(self.jmap_mails(b3), [])
        hilfe.ergebnis("Bridge Senden ohne Doppel", "bestanden", "SMTP mit AUTH LOGIN und AUTH PLAIN; Kopie in Gesendet "
                       "genau einmal, egal ob das Mail-Programm vor oder nach dem Senden per APPEND ablegt",
                       "make test-bridge (test_bridge_imap test_07)")

    def test_08_neue_mail_noop_und_idle(self):
        m = self.imap()
        typ, daten = m.select("INBOX")
        vorher = int(daten[0])
        m.response("EXISTS")
        # NOOP meldet neue Mails.
        b1 = "Neu per NOOP %s" % self.kennung
        self.von_bob(b1)

        def gemeldet():
            m.noop()
            typ, daten = m.response("EXISTS")
            return bool(daten and daten[0] and int(daten[-1]) == vorher + 1)
        self.assertIsNotNone(hilfe.warten_bis(gemeldet, 20, 1), "NOOP meldet die neue Mail nicht")
        u1 = self.uid_von(m, b1)
        # IDLE roh über Socket: neue Mail, Markierung von anderer Verbindung, Löschen von anderer Verbindung.
        with socket.create_connection(("127.0.0.1", IMAP_PORT), timeout=60) as k:
            f = k.makefile("rb")

            def bis(muster, grenze=60):
                ende, zeilen = time.monotonic() + grenze, []
                while time.monotonic() < ende:
                    z = f.readline()
                    zeilen.append(z)
                    if re.search(muster, z):
                        return z
                self.fail("nicht empfangen: %r, stattdessen %r" % (muster, zeilen))

            f.readline()
            k.sendall(b'a1 LOGIN "%s" "%s"\r\n' % (ALICE.encode(), self.passwort.encode()))
            bis(rb"^a1 OK")
            k.sendall(b"a2 SELECT INBOX\r\n")
            bis(rb"^a2 OK \[READ-WRITE\]")
            k.sendall(b"a3 IDLE\r\n")
            bis(rb"^\+ ")
            start = time.monotonic()
            b2 = "Neu per IDLE %s" % self.kennung
            mail_senden(self.bob, BOB, ALICE, b2, "Text")
            bis(rb"^\* %d EXISTS" % (vorher + 2))
            sekunden = round(time.monotonic() - start, 1)
            self.assertEqual(m.uid("STORE", str(u1), "+FLAGS", "(\\Flagged)")[0], "OK")
            z = bis(rb"^\* \d+ FETCH \(UID %d FLAGS \(" % u1)
            self.assertIn(b"\\Flagged", z)
            m.uid("STORE", str(u1), "+FLAGS.SILENT", "(\\Deleted)")
            self.assertEqual(m.uid("EXPUNGE", str(u1))[0], "OK")
            bis(rb"^\* \d+ EXPUNGE")
            k.sendall(b"DONE\r\n")
            bis(rb"^a3 OK")
            k.sendall(b"a4 NOOP\r\n")
            bis(rb"^a4 OK")
            k.sendall(b"a5 UID SEARCH UID %d\r\n" % u1)
            self.assertEqual(bis(rb"^\* SEARCH").strip(), b"* SEARCH")
            k.sendall(b"a6 LOGOUT\r\n")
            bis(rb"^a6 OK")
        hilfe.ergebnis("Bridge NOOP und IDLE", "bestanden", "NOOP meldet neue Mail (EXISTS); IDLE meldet neue Mail nach %s s, "
                       "geänderte Markierung (FETCH FLAGS) und Löschen (EXPUNGE) von anderer Verbindung" % sekunden,
                       "make test-bridge (test_bridge_imap test_08)")

    def test_09_anmeldung_und_grenzen(self):
        # AUTHENTICATE PLAIN mit lokalem Passwort.
        m = imaplib.IMAP4("127.0.0.1", IMAP_PORT, timeout=30)
        self.addCleanup(self.schliessen, m)
        typ, daten = m.authenticate("PLAIN", lambda _: ("\0%s\0%s" % (ALICE, self.passwort)).encode())
        self.assertEqual(typ, "OK", daten)
        self.assertEqual(m.select("INBOX")[0], "OK")
        n = imaplib.IMAP4("127.0.0.1", IMAP_PORT, timeout=30)
        with self.assertRaises(imaplib.IMAP4.error):
            n.authenticate("PLAIN", lambda _: ("\0%s\0falsch" % ALICE).encode())
        n.shutdown()
        # Das Postfach-Passwort von alice gilt an der Bridge nicht.
        n = imaplib.IMAP4("127.0.0.1", IMAP_PORT, timeout=30)
        with self.assertRaises(imaplib.IMAP4.error):
            n.login(ALICE, hilfe.passwort("alice"))
        n.shutdown()
        # Drei Fehlversuche: die Bridge beendet die Verbindung.
        with socket.create_connection(("127.0.0.1", IMAP_PORT), timeout=30) as k:
            f = k.makefile("rb")
            f.readline()
            start = time.monotonic()
            for i in range(3):
                k.sendall(b'f%d LOGIN "%s" "falsch"\r\n' % (i, ALICE.encode()))
                self.assertTrue(f.readline().startswith(b"f%d NO" % i))
            self.assertGreaterEqual(time.monotonic() - start, 3, "Fehlversuche müssen gebremst werden")
            self.assertTrue(f.readline().startswith(b"* BYE"))
            self.assertEqual(f.readline(), b"")
        # Zu viel Eingabe vor der Anmeldung: Ende.
        with socket.create_connection(("127.0.0.1", IMAP_PORT), timeout=30) as k:
            f = k.makefile("rb")
            f.readline()
            k.sendall(b"a1 LOGIN " + b"x" * 40000)
            self.assertTrue(f.readline().startswith(b"* BYE"))
        # Zu großes Literal nach der Anmeldung: abgelehnt, die Verbindung bleibt nutzbar.
        with socket.create_connection(("127.0.0.1", IMAP_PORT), timeout=30) as k:
            f = k.makefile("rb")
            f.readline()
            k.sendall(b'a1 LOGIN "%s" "%s"\r\n' % (ALICE.encode(), self.passwort.encode()))
            self.assertTrue(f.readline().startswith(b"a1 OK"))
            k.sendall(b"a2 APPEND INBOX {99999999}\r\n")
            self.assertTrue(f.readline().startswith(b"a2 BAD"))
            k.sendall(b"a3 NOOP\r\n")
            self.assertTrue(f.readline().startswith(b"a3 OK"))
            k.sendall(b"a4 FETCH 1 (FLAGS)\r\n")
            self.assertTrue(f.readline().startswith(b"a4 BAD"), "FETCH ohne ausgewählten Ordner")
            k.sendall(b"a5 UNBEKANNT\r\n")
            self.assertTrue(f.readline().startswith(b"a5 BAD"))
        # Mehr Verbindungen als erlaubt: die überzähligen werden abgewiesen, danach geht es wieder.
        offen, abgewiesen = [], 0
        try:
            for _ in range(48):
                k = socket.create_connection(("127.0.0.1", IMAP_PORT), timeout=30)
                offen.append(k)
                if k.makefile("rb").readline().startswith(b"* BYE"):
                    abgewiesen += 1
        finally:
            for k in offen:
                k.close()
        self.assertGreaterEqual(abgewiesen, 1, "Zahl der Verbindungen ist nicht begrenzt")
        self.assertLess(abgewiesen, 48)

        def wieder_frei():
            try:
                x = imaplib.IMAP4("127.0.0.1", IMAP_PORT, timeout=10)
                x.logout()
                return True
            except imaplib.IMAP4.error:
                return False
        self.assertIsNotNone(hilfe.warten_bis(wieder_frei, 20, 1))
        hilfe.ergebnis("Bridge Anmeldung und Grenzen", "bestanden", "AUTHENTICATE PLAIN; Postfach-Passwort an der Bridge "
                       "abgelehnt; 3 Fehlversuche gebremst, dann Ende; Eingabe vor Anmeldung und Literal begrenzt; "
                       "%d von 48 gleichzeitigen Verbindungen abgewiesen" % abgewiesen,
                       "make test-bridge (test_bridge_imap test_09)")


if __name__ == "__main__":
    unittest.main()
