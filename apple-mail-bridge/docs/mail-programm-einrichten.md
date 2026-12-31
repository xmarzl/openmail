# Mail-Programm mit der Bridge einrichten

Stand: 31.12.2026. Gilt für macOS und Windows.
Wichtig: Mit Apple Mail, Outlook und Thunderbird ist die Bridge noch **ungeprüft**. Geprüft ist sie mit Python (imaplib, smtplib), mbsync und curl gegen einen Test-Server (`pruefergebnisse.md`). Die Schritte unten folgen den Einstellungen, die diese Programme üblicherweise anbieten. Abweichungen bitte melden.

## Das Prinzip
- Die Bridge läuft auf dem eigenen Rechner. Das Mail-Programm spricht nur mit ihr (Server `127.0.0.1`).
- Die Bridge meldet sich am Mail-Server an. Das Passwort des Postfachs steht in keinem Mail-Programm.
- Das Mail-Programm bekommt ein eigenes, zufälliges Passwort. Es gilt nur auf diesem Rechner.

## Schritt 1: Bridge anmelden
1. Programm holen: Artefakt `mailbridge-macos-arm64` oder `mailbridge-windows-x64` aus dem CI-Lauf „Bridge“ (noch kein Installationspaket, nicht signiert).
2. Terminal (macOS) oder Eingabeaufforderung (Windows) im Ordner des Programms öffnen.
3. `mailbridge anmelden --server https://ADRESSE-DES-MAIL-SERVERS`
   - Die Bridge zeigt einen Code und öffnet den Browser.
   - Im Browser am Postfach anmelden und den Code bestätigen.
   - Die Bridge zeigt danach das lokale Passwort.
4. `mailbridge start` startet die Bridge. Das Fenster bleibt offen, solange sie läuft.
5. `mailbridge einrichtung` (in einem zweiten Fenster) zeigt alle Werte für das Mail-Programm noch einmal.

## Schritt 2: Werte für jedes Mail-Programm
| Feld | Wert |
|---|---|
| Kontotyp | IMAP |
| Benutzername | die Mail-Adresse des Postfachs |
| Passwort | das lokale Passwort aus `mailbridge einrichtung` |
| Server für eingehende Mail (IMAP) | `127.0.0.1`, Port `18143` |
| Server für ausgehende Mail (SMTP) | `127.0.0.1`, Port `18125` |
| Verschlüsselung (beide) | keine (kein SSL/TLS, kein STARTTLS) |
| Anmeldung (beide) | Passwort, normal |

- Die Verbindung bleibt auf dem Rechner. Zum Mail-Server spricht die Bridge immer verschlüsselt (HTTPS).
- Automatische Suche nach Servereinstellungen schlägt fehl. Die Werte von Hand eintragen.

## Apple Mail (macOS) — ungeprüft
1. Mail > Accounts hinzufügen > „Anderer Mail-Account“.
2. Name, Mail-Adresse und das lokale Passwort eintragen. Die automatische Prüfung scheitert, dann erscheinen die Felder für die Server.
3. Accounttyp IMAP. Server für eintreffende und ausgehende Mails: `127.0.0.1`.
4. Danach in Mail > Einstellungen > Accounts > Servereinstellungen: „Verbindungseinstellungen automatisch verwalten“ ausschalten, Ports `18143` und `18125` eintragen, „TLS/SSL verwenden“ ausschalten, Authentifizierung „Passwort“.
5. Erwartet: Apple Mail warnt, dass das Passwort unverschlüsselt gesendet wird. Das betrifft nur die Strecke auf dem eigenen Rechner.
- Offen: ob Apple Mail ein Konto ohne TLS auf 127.0.0.1 ohne weitere Hürden annimmt.

## Outlook (Windows) — ungeprüft
1. Klassisches Outlook: Datei > Konto hinzufügen > „Erweiterte Optionen“ > „Ich möchte mein Konto manuell einrichten“ > IMAP.
2. Eingehend `127.0.0.1`, Port `18143`, Verschlüsselung „Keine“. Ausgehend `127.0.0.1`, Port `18125`, Verschlüsselung „Keine“.
3. „Anmeldung mithilfe der gesicherten Kennwortauthentifizierung (SPA)“ ausgeschaltet lassen.
4. Das lokale Passwort eintragen.
- Offen: Das neue Outlook für Windows holt Mails über die Cloud von Microsoft. Es erreicht `127.0.0.1` voraussichtlich nicht. Dann nur das klassische Outlook oder Thunderbird nutzen.

## Thunderbird (macOS und Windows) — ungeprüft
1. Konten-Einstellungen > Konto hinzufügen > Mail-Konto. Name, Adresse, lokales Passwort.
2. „Manuell einrichten“.
3. Posteingang: IMAP, Hostname `127.0.0.1`, Port `18143`, Verbindungssicherheit „Keine“, Authentifizierung „Passwort, normal“.
4. Postausgang: Hostname `127.0.0.1`, Port `18125`, Verbindungssicherheit „Keine“, Authentifizierung „Passwort, normal“.
5. Benutzername in beiden Feldern: die Mail-Adresse.
6. Thunderbird warnt vor der unverschlüsselten Verbindung. Bestätigen.

## Schritt 3: Bridge bei der Anmeldung am Rechner starten
- `mailbridge autostart an` richtet den Start ein. `mailbridge autostart aus` entfernt ihn.
- macOS: Datei `~/Library/LaunchAgents/de.openmail.bridge.plist`.
- Windows: Eintrag „OpenMail Bridge“ unter Autostart des Benutzers. Gestartet wird `mailbridge-dienst.exe` ohne Fenster. Die Datei muss neben `mailbridge.exe` liegen.
- Meldungen der Bridge im Hintergrund: Datei `bridge.log` im Datenordner (`mailbridge status` nennt den Ordner).
- Im CI geprüft: Eintrag anlegen und entfernen. Ungeprüft: der Start bei einer echten Anmeldung.

## Was sonst nützlich ist
- `mailbridge status`: angemeldet ja/nein, Server, Ports, läuft die Bridge, Autostart.
- `mailbridge passwort-neu`: neues lokales Passwort. Danach im Mail-Programm ändern. Vorher die Bridge beenden.
- `mailbridge abmelden`: meldet das Gerät am Server ab und löscht alles Lokale.
- Gerät verloren: Der Administrator sperrt das Gerät am Server. Die Bridge lehnt dann jeden Zugriff ab und löscht ihre Anmeldung. Danach neu `anmelden`. Das Mail-Programm braucht dann das neue lokale Passwort.
- Andere Ports: `mailbridge anmelden --server ... --imap-port N --smtp-port M` merkt sie sich.

## Bekannte Grenzen
- Die Bridge muss laufen, sonst meldet das Mail-Programm einen Verbindungsfehler.
- Neue Mails erscheinen im Mail-Programm nach bis zu 5 Sekunden (IDLE) oder beim nächsten Abruf.
- Beim ersten Abgleich lädt das Mail-Programm alle Kopfzeilen. Große Postfächer brauchen Zeit (ungemessen).
- Kopie in „Gesendet“: Die Bridge legt jede gesendete Mail dort ab. Legt das Mail-Programm dieselbe Mail auch ab, entsteht kein Doppel. Eine Bcc-Zeile fehlt dann in der Kopie.
- Löschen im Mail-Programm löscht am Server. Endgültig, sobald das Mail-Programm den Papierkorb leert.
- Alle Ordner gelten als abonniert. Abbestellen geht nicht.
- Suche im Text läuft am Server. Dessen Index hinkt neuen Mails einige Sekunden nach.
- Nur ein Postfach je Benutzer des Rechners.
