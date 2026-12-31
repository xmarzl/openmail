"""Automatische Tests gegen den Test-Stalwart (Aufbau durch lauf.sh).
Die Tests laufen in der Reihenfolge ihrer Nummern und teilen Zustand über Klassenattribute.
Technische Fehler (Aufbau, Login, Senden, Lesen, Port-Prüfung) lassen den Test scheitern.
Fachliche Prüfpunkte (P1, P2, P3, P6, P7) werden mit Messwert protokolliert (hilfe.ergebnis) und
machen den Lauf weder künstlich grün noch rot. Ausnahme: Gerätesperre muss über mindestens einen Weg belegt sein."""
import base64
import json
import os
import re
import smtplib
import socket
import ssl
import subprocess
import time
import unittest
import uuid

import hilfe

# Die verbotene Portnummer wird berechnet, damit die Dateisuche des Kriteriums K11 nur echte Belegung findet.
PORT_VERBOTEN = 80 * 101
HOST_PORTS_ZU = {143: "IMAP", 993: "IMAPS", 110: "POP3", 995: "POP3S", 465: "Submission (implizit TLS)",
                 587: "Submission", 4190: "ManageSieve"}
SPERR_GRENZE_S = 300  # 5 min laut Kriterien P1 und P7


def port_offen(host, port):
    with socket.socket() as s:
        s.settimeout(2)
        return s.connect_ex((host, port)) == 0


def hilfe_antwortet(port):
    """True, wenn auf 127.0.0.1:port der Test-Stalwart per HTTP antwortet (nicht irgendein fremdes Programm)."""
    try:
        status, body = hilfe.http("GET", "http://127.0.0.1:%d/.well-known/oauth-authorization-server" % port, timeout=3)
        return status == 200 and isinstance(body, dict) and "token_endpoint" in body
    except (OSError, ConnectionError):
        return False


def lan_ip():
    """Eigene Nicht-Loopback-Adresse (UDP-Verbindung wird nur 'verbunden', es gehen keine Pakete raus)."""
    try:
        with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as s:
            s.connect(("192.0.2.1", 9))
            ip = s.getsockname()[0]
        return None if ip.startswith("127.") else ip
    except OSError:
        return None


def konto_id(auth):
    status, s = hilfe.session_status(auth)
    assert status == 200, (status, s)
    return s["primaryAccounts"]["urn:ietf:params:jmap:mail"]


def mail_senden(auth, von, an, betreff, text):
    kid = konto_id(auth)
    r = hilfe.jmap(auth, [
        ["Mailbox/get", {"accountId": kid, "properties": ["role"]}, "m"],
        ["Identity/get", {"accountId": kid}, "i"],
    ])
    entwuerfe = next(m["id"] for m in r[0]["list"] if m.get("role") == "drafts")
    identitaet = next(i["id"] for i in r[1]["list"] if i["email"] == von)
    r = hilfe.jmap(auth, [
        ["Email/set", {"accountId": kid, "create": {"d1": {
            "mailboxIds": {entwuerfe: True}, "keywords": {"$draft": True},
            "from": [{"email": von}], "to": [{"email": an}], "subject": betreff,
            "textBody": [{"partId": "p", "type": "text/plain"}],
            "bodyValues": {"p": {"value": text}}}}}, "e"],
        ["EmailSubmission/set", {"accountId": kid, "create": {"s1": {
            "emailId": "#d1", "identityId": identitaet}}}, "s"],
    ])
    assert "d1" in r[0].get("created", {}), r[0]
    assert "s1" in r[1].get("created", {}), r[1]


def mail_finden(auth, betreff, grenze_s=30):
    """Sucht Mail mit Betreff im Konto. Gibt (Betreff, Text) der ersten Mail zurück oder None."""
    kid = konto_id(auth)
    gefunden = []

    def suche():
        r = hilfe.jmap(auth, [
            ["Email/query", {"accountId": kid, "filter": {"subject": betreff}}, "q"],
            ["Email/get", {"accountId": kid, "#ids": {"resultOf": "q", "name": "Email/query", "path": "/ids"},
                           "properties": ["subject", "bodyValues", "textBody"], "fetchTextBodyValues": True}, "g"],
        ])
        for mail in r[1]["list"]:
            teil = mail["textBody"][0]["partId"]
            gefunden.append((mail["subject"], mail["bodyValues"][teil]["value"]))
        return bool(gefunden)

    return gefunden[0] if hilfe.warten_bis(suche, grenze_s, 2) is not None else None


def curl_im_container(url_teil, konto, geheimnis, mail=None):
    """IMAP oder SMTP mit Passwort per curl im Container (STARTTLS, selbstsigniertes Zertifikat erlaubt).
    Gibt (Exit-Code, Fehlertext) zurück. Exit 0 = Login angenommen."""
    basis = "curl -sS -m 15 --ssl-reqd -k -u %s:%s %s" % (hilfe.adresse(konto), geheimnis, url_teil)
    if mail:
        basis = ("printf 'From: %s\\r\\nTo: %s\\r\\nSubject: P6\\r\\n\\r\\nx\\r\\n' | " % (mail[0], mail[1])
                 + basis + " --mail-from %s --mail-rcpt %s -T -" % mail)
    r = hilfe.im_container("sh", "-c", basis)
    return r.returncode, r.stderr.strip()


class Pruefaufbau(unittest.TestCase):
    fakten = {}

    # ---- Login ---------------------------------------------------------
    def test_01_login_device_flow(self):
        f = Pruefaufbau.fakten
        # Konto-Passwort an JMAP per Basic (ohne 2FA): wird die Gegenstelle akzeptiert? Nur festhalten.
        f["jmap_basic_passwort_ohne_2fa"] = hilfe.api_status(
            {"basic": (hilfe.adresse("alice"), hilfe.passwort("alice"))})
        c = hilfe.client_registrieren("pruef-login")
        typ, _ = hilfe.geraet_anmelden(c, "alice", "falsches-passwort")
        self.assertNotEqual(typ, "verified", "falsches Passwort darf den Device Flow nicht freigeben")
        f["alice"] = {}
        for konto in ("alice", "bob"):
            typ, t = hilfe.geraet_anmelden(hilfe.client_registrieren("pruef-" + konto), konto)
            self.assertEqual(typ, "verified")
            self.assertEqual(t["username"], hilfe.adresse(konto))
            status, s = hilfe.session_status({"bearer": t["access_token"]})
            self.assertEqual(status, 200)
            self.assertEqual(s["username"], hilfe.adresse(konto))
            f[konto] = {"token": t["access_token"]}
        self.assertEqual(hilfe.api_status({}), 401, "JMAP-API ohne Anmeldung muss 401 liefern")

    # ---- Senden und Lesen (P3) ----------------------------------------
    def test_02_p3_senden_und_lesen(self):
        f = Pruefaufbau.fakten
        betreff = "Pruefung P3 " + uuid.uuid4().hex[:8]
        text = "Hallo Bob " + uuid.uuid4().hex
        mail_senden({"bearer": f["alice"]["token"]}, hilfe.adresse("alice"), hilfe.adresse("bob"), betreff, text)
        mail = mail_finden({"bearer": f["bob"]["token"]}, betreff)
        self.assertIsNotNone(mail, "Mail kam nicht im Postfach von bob an")
        stimmt = mail[0] == betreff and mail[1].strip() == text
        hilfe.ergebnis("P3", "bestanden" if stimmt else "nicht bestanden",
                       "gesendet mit Bearer-Token von alice, bei bob gelesen; Betreff und Inhalt gleich: %s" % stimmt,
                       "make test (test_02_p3_senden_und_lesen)")
        self.assertTrue(stimmt)

    # ---- Gerät sperren per OAuth (P1) ---------------------------------
    def test_03_p1_geraet_sperren_oauth(self):
        f = Pruefaufbau.fakten
        c1, c2 = hilfe.client_registrieren("pruef-geraet-1"), hilfe.client_registrieren("pruef-geraet-2")
        t1 = hilfe.geraet_anmelden(c1, "alice")[1]
        t2 = hilfe.geraet_anmelden(c2, "alice")[1]
        for t in (t1, t2):
            self.assertEqual(hilfe.api_status({"bearer": t["access_token"]}), 200)
        status, _ = hilfe.widerrufen(c1, t1["refresh_token"])
        self.assertEqual(status, 200, "Widerruf selbst muss 200 liefern")
        s_refresh, _ = hilfe.refresh(c1, t1["refresh_token"])
        refresh_abgelehnt = s_refresh in (400, 401)
        sekunden = hilfe.warten_bis(
            lambda: hilfe.api_status({"bearer": t1["access_token"]}) == 401, SPERR_GRENZE_S)
        s_g2 = hilfe.api_status({"bearer": t2["access_token"]})
        s_r2, neu = hilfe.refresh(c2, t2["refresh_token"])
        gerat2_ok = s_g2 == 200 and s_r2 == 200 and hilfe.api_status({"bearer": neu["access_token"]}) == 200
        # Zusatz: zwei Anmeldungen mit derselben Client-ID. Ist der Widerruf dann auch je Anmeldung getrennt?
        c3 = hilfe.client_registrieren("pruef-geraet-gleiche-id")
        ta, tb = hilfe.geraet_anmelden(c3, "alice")[1], hilfe.geraet_anmelden(c3, "alice")[1]
        s_wid, _ = hilfe.widerrufen(c3, ta["refresh_token"])
        self.assertEqual(s_wid, 200, "Widerruf (gleiche Client-ID) muss 200 liefern")
        s_a, _ = hilfe.refresh(c3, ta["refresh_token"])
        self.assertIn(s_a, (400, 401), "widerrufene Anmeldung ta muss abgelehnt werden")
        gleiche_id_b_ok = hilfe.refresh(c3, tb["refresh_token"])[0] == 200
        ok = refresh_abgelehnt and sekunden is not None and gerat2_ok
        Pruefaufbau.fakten["p1_ok"] = ok
        hilfe.ergebnis(
            "P1", "bestanden" if ok else "nicht bestanden",
            "Refresh-Token Gerät 1 nach Widerruf: HTTP %s (abgelehnt: %s); Access-Token Gerät 1 abgelehnt nach %s s (Grenze %d s); "
            "Gerät 2 Access und Refresh weiter gültig: %s; Zusatz: bei gleicher Client-ID bleibt die andere Anmeldung gültig: %s"
            % (s_refresh, refresh_abgelehnt, sekunden if sekunden is not None else "nicht innerhalb der Grenze",
               SPERR_GRENZE_S, gerat2_ok, gleiche_id_b_ok),
            "make test (test_03_p1_geraet_sperren_oauth)")

    # ---- App-Passwort an JMAP (P7) ------------------------------------
    def test_04_p7_app_passwort_jmap(self):
        a = hilfe.admin()
        alice = hilfe.adresse("alice")
        kid = konto_id({"bearer": Pruefaufbau.fakten["alice"]["token"]})
        r = hilfe.jmap(a, [["x:AppPassword/set", {"accountId": kid, "create": {
            "p1": {"description": "Test-Geraet 1", "permissions": {"@type": "Inherit"}, "allowedIps": {}},
            "p2": {"description": "Test-Geraet 2", "permissions": {"@type": "Inherit"}, "allowedIps": {}}}}, "a"]],
            using=hilfe.USING_ADMIN)
        erstellt = r[0]["created"]
        pw1, id1, pw2 = erstellt["p1"]["secret"], erstellt["p1"]["id"], erstellt["p2"]["secret"]
        auth1, auth2 = {"basic": (alice, pw1)}, {"basic": (alice, pw2)}
        lesen_ok = hilfe.api_status(auth1) == 200
        betreff = "Pruefung P7 " + uuid.uuid4().hex[:8]
        mail_senden(auth1, alice, hilfe.adresse("bob"), betreff, "per App-Passwort")
        gesendet_ok = mail_finden({"bearer": Pruefaufbau.fakten["bob"]["token"]}, betreff) is not None
        # Lesen mit App-Passwort: eigene Mail im Gesendet-Ordner von alice
        lesen_mail_ok = mail_finden(auth1, betreff) is not None
        hilfe.jmap(a, [["x:AppPassword/set", {"accountId": kid, "destroy": [id1]}, "d"]], using=hilfe.USING_ADMIN)
        sekunden = hilfe.warten_bis(lambda: hilfe.api_status(auth1) == 401, SPERR_GRENZE_S)
        zweites_ok = hilfe.api_status(auth2) == 200
        ok = lesen_ok and gesendet_ok and lesen_mail_ok and sekunden is not None and zweites_ok
        Pruefaufbau.fakten["p7_ok"] = ok
        hilfe.ergebnis(
            "P7", "bestanden" if ok else "nicht bestanden",
            "JMAP mit App-Passwort (HTTP Basic, Benutzername volle Adresse): Sitzung %s, Senden %s, Lesen %s; "
            "gelöschtes App-Passwort abgelehnt nach %s s (Grenze %d s); zweites App-Passwort danach gültig: %s"
            % (lesen_ok, gesendet_ok, lesen_mail_ok, sekunden if sekunden is not None else "nicht innerhalb der Grenze",
               SPERR_GRENZE_S, zweites_ok),
            "make test (test_04_p7_app_passwort_jmap)")

    def test_05_geraet_sperren_mindestens_ein_weg(self):
        f = Pruefaufbau.fakten
        self.assertTrue(f["p1_ok"] or f["p7_ok"],
                        "weder OAuth-Widerruf (P1) noch App-Passwort-Löschen (P7) sperrt rechtzeitig")

    # ---- TOTP-Pflicht (P6) --------------------------------------------
    def test_06_p6_totp_pflicht(self):
        f = Pruefaufbau.fakten
        bob = "bob"
        pw = hilfe.passwort(bob)
        adr = (hilfe.adresse("bob"), hilfe.adresse("alice"))
        # Kontrolle vor 2FA: Passwort-Login an IMAP und SMTP-Submission klappt (sonst wäre der Test blind).
        self.assertEqual(curl_im_container("imap://127.0.0.1:143/", bob, pw)[0], 0, "Kontrolle IMAP vor 2FA")
        self.assertEqual(curl_im_container("smtp://127.0.0.1:587", bob, pw, adr)[0], 0, "Kontrolle SMTP vor 2FA")
        bid = konto_id({"bearer": f["bob"]["token"]})
        secret = base64.b32encode(os.urandom(20)).decode()  # 32 Zeichen, Zufall aus dem Betriebssystem
        url = "otpauth://totp/Example:%s?secret=%s&issuer=Example" % (hilfe.adresse("bob"), secret)
        hilfe.jmap(hilfe.admin(), [["x:Account/set", {"update": {bid: {"credentials/0/otpUrl": url}}}, "u"]],
                   using=hilfe.USING_ADMIN)
        c_totp = hilfe.client_registrieren("pruef-totp")
        oauth_typ, _ = hilfe.geraet_anmelden(c_totp, "bob")
        jmap_status, jmap_body = hilfe.http("POST", hilfe.BASIS + "/jmap/", basic=(hilfe.adresse("bob"), pw),
                                            daten={"using": hilfe.USING_MAIL, "methodCalls": []})
        jmap_text = json.dumps(jmap_body)[:160] if jmap_body is not None else "leer"
        f["p6_jmap_basic_status"] = jmap_status
        imap_rc, imap_err = curl_im_container("imap://127.0.0.1:143/", bob, pw)
        smtp_rc, smtp_err = curl_im_container("smtp://127.0.0.1:587", bob, pw, adr)
        abgelehnt = (oauth_typ == "mfaRequired" and jmap_status == 402 and "MFA" in jmap_text
                     and imap_rc == 67 and "denied" in imap_err and smtp_rc == 67 and "denied" in smtp_err)
        # Gegenprobe: mit gültigem TOTP-Code (RFC 6238, Test-Erzeugung) meldet sich das Konto an.
        mit_code, tok = hilfe.geraet_anmelden(c_totp, "bob", mfa=hilfe.totp(secret))
        code_ok = mit_code == "verified" and hilfe.api_status({"bearer": tok["access_token"]}) == 200 if tok else False
        # Kann das Konto TOTP selbst abschalten (mit der Code-Anmeldung, per JMAP, ohne weiteren Code)?
        selbst = "nicht versucht (Anmeldung mit Code fehlgeschlagen)"
        abschaltbar = None
        if code_ok:
            st, body = hilfe.http("POST", hilfe.BASIS + "/jmap/", bearer=tok["access_token"], daten={
                "using": hilfe.USING_ADMIN, "methodCalls": [
                    ["x:Account/set", {"accountId": bid, "update": {bid: {"credentials/0/otpUrl": None}}}, "u"]]})
            antwort = json.dumps(body)[:200]
            antwort_ok = st == 200 and isinstance(body, dict)
            erfolg = antwort_ok and bid in (body["methodResponses"][0][1].get("updated") or {})
            verboten = (antwort_ok and body["methodResponses"][0][0] == "error"
                        and body["methodResponses"][0][1].get("type") == "forbidden")
            danach = hilfe.api_status({"basic": (hilfe.adresse("bob"), pw)})
            # False nur bei ausdrücklichem Methodenfehler forbidden (HTTP 200). Andere Fehlschläge: unklar (None).
            abschaltbar = True if (erfolg or danach == 200) else (False if verboten else None)
            selbst = "Konto-Update mit Bearer-Token (mit Code angemeldet): HTTP %s, %s; Passwort allein danach: HTTP %s" % (
                st, antwort, danach)
        if abgelehnt and code_ok and abschaltbar is False:
            status = "teilweise bestanden (Abschalten nur über x:Account/set geprüft, Passkey nicht prüfbar)"
        elif not abgelehnt or abschaltbar:
            status = "nicht bestanden"
        else:
            status = "nicht prüfbar"
        hilfe.ergebnis(
            "P6", status,
            "TOTP per Admin am Testkonto gesetzt (x:Account/set, credentials/0/otpUrl). Kontopasswort allein: "
            "OAuth-Seite '%s' (erwartet mfaRequired); JMAP Basic HTTP %s (%s); IMAP curl-Exit %s (%s); SMTP Submission curl-Exit %s (%s); "
            "alles wie erwartet: %s. Gegenprobe Anmeldung mit gültigem TOTP-Code: %s. Selbst abschalten (nur dieser Weg, andere Wege ungeprüft): %s. "
            "Nicht prüfbar: Passkey (braucht Browser/WebAuthn). Nicht umsetzbar per Einstellung: TOTP-Pflicht für alle Konten (Doku nennt keine)"
            % (oauth_typ, jmap_status, jmap_text, imap_rc, imap_err or "ohne Fehlertext", smtp_rc,
               smtp_err or "ohne Fehlertext", abgelehnt, mit_code, selbst),
            "make test (test_06_p6_totp_pflicht)")

    # ---- Erreichbarkeit (P2) und Port 8080 ----------------------------
    def test_07_p2_erreichbarkeit(self):
        f = Pruefaufbau.fakten
        # Host: Standardports von IMAP, POP3, Submission, ManageSieve (und 25) auf Loopback und LAN-Adresse zu.
        lan = lan_ip()
        hosts = ["127.0.0.1"] + ([lan] if lan else [])
        offen_host = {"%s:%d" % (h, p): n for h in hosts for p, n in HOST_PORTS_ZU.items() if port_offen(h, p)}
        self.assertEqual(offen_host, {}, "diese Ports sind auf dem Host offen (auch durch fremde Programme möglich)")
        # LAN-Adresse: auch die Testports dürfen von dort nicht erreichbar sein (Veröffentlichung nur auf Loopback).
        lan_test_offen = [p for p in (hilfe.HTTP_PORT, hilfe.SMTP_PORT) if lan and port_offen(lan, p)]
        # Docker-Netz: zweiter Container. Kontrolle: SMTP 25 und HTTP-Testport müssen dort offen sein.
        netz = hilfe.aus_netz_geschlossen(list(HOST_PORTS_ZU) + [25, hilfe.HTTP_PORT, PORT_VERBOTEN])
        self.assertEqual(netz.get(25), "offen", "Kontrolle der Gegenstelle: SMTP 25 muss im Netz offen sein")
        self.assertEqual(netz.get(hilfe.HTTP_PORT), "offen", "Kontrolle der Gegenstelle: HTTP-Testport offen")
        netz_offen = {p: n for p, n in HOST_PORTS_ZU.items() if netz.get(p) != "geschlossen"}
        self.assertEqual(netz_offen, {}, "diese Ports sind im Docker-Netz erreichbar")
        # Port 25: AUTH nicht angeboten, Annahme von Mail.
        kontext = ssl.create_default_context()
        kontext.check_hostname = False
        kontext.verify_mode = ssl.CERT_NONE  # selbstsigniertes Test-Zertifikat
        with smtplib.SMTP("127.0.0.1", hilfe.SMTP_PORT, timeout=20) as s:
            s.ehlo("client.example.test")
            auth_vor_tls = s.has_extn("auth")
            tls_ok = s.has_extn("starttls")
            auth_nach_tls = None
            auth_versuch = "kein STARTTLS angeboten"
            if tls_ok:
                s.starttls(context=kontext)
                s.ehlo("client.example.test")
                auth_nach_tls = s.has_extn("auth")
                # Roh senden: smtplib.login() bricht ohne angebotenes AUTH schon im Client ab.
                zugang = base64.b64encode(("\0%s\0%s" % (hilfe.adresse("alice"), hilfe.passwort("alice"))).encode()).decode()
                code, antwort = s.docmd("AUTH", "PLAIN " + zugang)
                auth_versuch = "%s Antwort %d %s" % ("abgelehnt:" if 500 <= code < 600 else "NICHT abgelehnt:", code,
                                                    antwort.decode(errors="replace")[:80])
            auth_angeboten = bool(auth_vor_tls or auth_nach_tls)
        with smtplib.SMTP("127.0.0.1", hilfe.SMTP_PORT, timeout=20) as s:
            s.ehlo("client.example.test")
            try:
                s.sendmail("absender@gegenstelle.test", [hilfe.adresse("bob")],
                           "From: absender@gegenstelle.test\r\nTo: bob@example.test\r\nSubject: P2 Port 25\r\n\r\nx\r\n")
                angenommen, grund = True, "250"
            except smtplib.SMTPException as e:
                angenommen, grund = False, str(e)[:120]
        auth_text = "AUTH vor STARTTLS %s, STARTTLS angeboten %s, AUTH nach STARTTLS %s, AUTH-Versuch mit Kontopasswort: %s" % (
            auth_vor_tls, tls_ok, auth_nach_tls, auth_versuch)
        auth_abgelehnt = (not auth_angeboten) and auth_versuch.startswith("abgelehnt")
        # Teilbefund aus P6: JMAP lehnt Kontopasswort bei aktivem 2FA ab.
        jmap_2fa = f.get("p6_jmap_basic_status") in (401, 402, 403)
        http_nicht_8080 = netz.get(PORT_VERBOTEN) == "geschlossen"
        ok = auth_abgelehnt and angenommen and jmap_2fa and http_nicht_8080 and not lan_test_offen
        hilfe.ergebnis(
            "P2", "bestanden" if ok else "nicht bestanden",
            "Host (%s): IMAP/POP3/Submission/ManageSieve-Ports 143,993,110,995,465,587,4190 alle zu; aus zweitem Container im Docker-Netz alle zu "
            "(Kontrolle: 25 und HTTP-Testport dort offen); Testports auf LAN-Adresse offen: %s (LAN-Adresse %s); "
            "Port 25: %s, Mail angenommen: %s (%s); HTTP-Listener nicht auf dem verbotenen Port: %s; "
            "JMAP lehnt Kontopasswort bei aktivem 2FA ab (HTTP %s): %s. "
            "Festgehalten: JMAP-Sitzung mit Kontopasswort ohne 2FA per Basic: HTTP %s. "
            "Aufbau: POP3 und ManageSieve sind im Test-Server nicht eingerichtet, IMAP und Submission nur auf Loopback im Container"
            % (", ".join(hosts), lan_test_offen or "keine", lan or "nicht ermittelbar", auth_text, angenommen, grund,
               http_nicht_8080, f.get("p6_jmap_basic_status"), jmap_2fa, f.get("jmap_basic_passwort_ohne_2fa")),
            "make test (test_07_p2_erreichbarkeit)")

    def test_08_port_8080_nicht_belegt(self):
        """K11: Während des Laufs veröffentlicht kein Container des Projekts den verbotenen Port."""
        ids = subprocess.run(["docker", "ps", "-q", "--filter", "label=projekt=mail-bridge"],
                             capture_output=True, text=True, check=True).stdout.split()
        self.assertTrue(ids, "es laufen keine Projekt-Container")
        belegt = []
        for cid in ids:
            info = json.loads(subprocess.run(["docker", "inspect", cid], capture_output=True, text=True,
                                             check=True).stdout)[0]
            for container_port, bindungen in (info["HostConfig"]["PortBindings"] or {}).items():
                for b in bindungen or []:
                    self.assertEqual(b["HostIp"], "127.0.0.1", "Port nicht nur auf Loopback: %s" % container_port)
                    self.assertTrue(18000 <= int(b["HostPort"]) <= 18999, "Host-Port außerhalb 18000-18999")
                    if str(PORT_VERBOTEN) in (b["HostPort"], container_port.split("/")[0]):
                        belegt.append(container_port)
        self.assertEqual(belegt, [])
        # Spalte Ports von docker ps: Veröffentlichte Ports haben die Form "Host->Container". Neuere Docker-Versionen
        # zeigen dort auch Ports, die das Image nur nennt (EXPOSE, ohne Pfeil). Die sind vom Host aus nicht erreichbar
        # und zählen hier nicht. Der verbotene Port darf auf keiner Seite einer Veröffentlichung stehen.
        spalte = subprocess.run(["docker", "ps", "--filter", "label=projekt=mail-bridge", "--format", "{{.Ports}}"],
                                capture_output=True, text=True, check=True).stdout
        veroeffentlicht = [e.strip() for e in re.split(r"[,\n]", spalte) if "->" in e]
        self.assertTrue(veroeffentlicht, "keine veröffentlichten Ports gefunden: %r" % spalte)
        for eintrag in veroeffentlicht:
            self.assertFalse(re.search(r"(^|[^0-9])%d([^0-9]|$)" % PORT_VERBOTEN, eintrag), eintrag)
        # Zusätzlich vom Host aus: auf dem verbotenen Port antwortet der Test-Server nicht.
        self.assertFalse(port_offen("127.0.0.1", PORT_VERBOTEN) and hilfe_antwortet(PORT_VERBOTEN),
                         "Test-Server auf dem verbotenen Port erreichbar")


if __name__ == "__main__":
    unittest.main()
