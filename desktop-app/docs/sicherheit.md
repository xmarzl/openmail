# Sicherheits-Prüfliste Desktop-App

Stand: 30.12.2026. Ergebnis je Punkt mit Beleg. „Geprüft“ heißt: gesehen oder getestet, nicht angenommen.
Alle Prüfungen liefen unter Linux. Die Tests und der Paketbau laufen zusätzlich auf macOS und Windows (GitHub Actions, 30.12.2026: beide grün). „Ungeprüft (Gerät)“ heißt: braucht einen echten Mac oder Windows-Rechner.

| # | Punkt | Ergebnis | Beleg |
|---|---|---|---|
| 1 | Nur HTTPS | Geprüft | `ServerPolicy(allowCleartext = BuildInfo.ALLOW_CLEARTEXT)`. Der Wert ist nur mit `-PallowCleartext=true` wahr. Kern-Tests `ServerPolicyTest` laufen hier mit. Test: Klartext-Adresse zu fremdem Host wird abgelehnt. |
| 2 | Zertifikatsprüfung | Geprüft (Code) | Systemvertrauen von Java und OkHttp. Kein eigener TrustManager, kein `hostnameVerifier`, kein Pinning. Ungeprüft: Verbindung zu einem echten Server über HTTPS aus dem gebauten Paket. |
| 3 | Adressen aus Serverantworten werden geprüft | Geprüft | Gleicher Kern wie Android (`adopt()`), Tests laufen hier mit. |
| 4 | Kein Postfach-Passwort in der App | Geprüft | Kein Passwortfeld im Code. Anmeldung nur über den Browser (Device Flow). Test der Anmeldung gegen den Test-Server. |
| 5 | Tokens nur im Schlüsselbund | Geprüft (Code), Ungeprüft (Gerät) | `KeyringSecretStore` über `java-keyring`. Tests mit nachgebautem Schlüsselbund: Speichern, Lesen, Stückelung unter 1280 Zeichen, Löschen, kaputte Einträge. Die Einstellungsdatei enthält keine Tokens (Test). Ungeprüft: macOS Keychain und Windows Credential Manager selbst. |
| 6 | Ohne Schlüsselbund keine Token-Datei | Geprüft | Probelauf unter Linux ohne Secret Service: Hinweis auf der Anmeldeseite, Sitzung nur im Speicher. Im Datenordner liegt nur `instance.lock`. |
| 7 | Abmelden löscht Tokens | Geprüft | Test: nach „Abmelden“ ist die Ablage leer, ein Neustart bleibt abgemeldet. |
| 8 | Gerätesperre führt zur Anmeldung | Geprüft | Test gegen den Test-Server: Server lehnt alle Tokens ab, die App löscht lokal und zeigt die Anmeldung mit Hinweis. Ungeprüft: gegen echten Stalwart (dort für den Kern mit Android geprüft). |
| 9 | Refresh-Token-Rotation | Geprüft | Kern-Tests `SessionTokenSourceTest`. Zusätzlich Test: abgelaufenes Token wird still erneuert, die neue Fassung liegt in der Ablage. |
| 10 | Nur eine Instanz | Geprüft (Code) | Sperrdatei im Datenordner (`Main.kt`). Im Probelauf angelegt. Ungeprüft: zweiter Start auf einem Gerät. |
| 11 | Keine Logs mit Tokens oder Mailinhalt | Geprüft | Suche in `src/main`: kein `println`, `printStackTrace`, kein Logger. `StoredSession.toString()` maskiert (Test). Fehlermeldungen enthalten nur Statuscodes und Fehlerklassen (Kern). |
| 12 | HTML-Mail ohne Skripte und ohne Netz | Geprüft | Kein Browser in der App. `htmlToBlocks` zerlegt die Mail in Absätze, die die App selbst zeichnet. `script`, `style`, `iframe`, Formulare und versteckte Teile fallen weg, Bilder werden nie geladen (nur Ersatztext). Nur http, https und mailto werden Links (Tests mit `javascript:`, `file:`, `data:`). |
| 13 | Anhänge werden nie geöffnet | Geprüft | Die App kennt für Anhänge nur „speichern“. `openFile` wird allein für das geprüfte Update-Paket benutzt (Suche im Code). Test: Speichern in Downloads ohne Überschreiben. Dateiname bereinigt (`safeFileName` aus dem Kern). Download auf 50 MB begrenzt (Kern). |
| 14 | Anhänge als Download gekennzeichnet | Ungeprüft (Gerät) | `markAsDownloaded` schreibt `Zone.Identifier` (Windows) bzw. setzt die Quarantäne (macOS). Scheitert still. Wirkung auf den Systemen nicht geprüft. |
| 15 | Systemmeldung ohne Inhalt | Geprüft | Text nur „Neue Nachricht“ oder „n neue Nachrichten“ (Test mit geheimem Betreff). Ungeprüft: Anzeige der Meldung auf macOS und Windows. |
| 16 | Erste Prüfung meldet keine Altlasten | Geprüft | Test: der erste Lauf merkt nur den Zustand, derselbe Stand wird nie zweimal gemeldet. Gemerkt werden nur Mail-IDs im Arbeitsspeicher. |
| 17 | Browser öffnet nur geprüfte Adressen | Geprüft | Die Anmeldeseite läuft durch `policy.adopt`. Links aus Mails: ein Klick zeigt nur das volle Ziel mit Host, erst „Öffnen“ ruft den Browser. Erlaubt sind http (mit Warnung), https und mailto (`isAllowedLink` aus dem Kern). Test: `javascript:` und `file:` werden verworfen, ohne Bestätigung öffnet nichts, `mailto:` öffnet das eigene Schreiben-Fenster. |
| 18 | Automatische Update-Suche | Geprüft | Einmal am Tag und nur bei eingeschaltetem Schalter (Tests: ausgeschaltet keine Anfrage, nach einer Suche ein Tag Pause). Anfrage ohne Token an die GitHub-API, sie enthält keine Daten des Nutzers. Die Prüfschleife für Mails ruft den Prüfer nicht. |
| 19 | Update-Quelle und Integrität | Geprüft (Kern) | Gleicher `UpdateChecker` wie Android: nur HTTPS, nur GitHub-Hosts, SHA-256 Pflicht. Tests laufen hier mit. Die Signatur als zweite Sicherung fehlt am Rechner noch (ADR Entscheidung 8). |
| 20 | Keine echte Serveradresse im Quelltext | Geprüft | Vorgaben außerhalb des Repos. `BuildInfo` im Probebau gelesen: Felder leer. Tests nutzen nur `example.test` und Loopback. |
| 21 | Abhängigkeiten | Geprüft (Umfang begrenzt) | 30.12.2026: 91 Maven-Artefakte der Laufzeit (`runtimeClasspath`) gegen OSV abgefragt (`api.osv.dev`). Erster Lauf: 2 Treffer in `jsoup` 1.21.1 (GHSA-65r4-943x-97jj, GHSA-pmhh-3w7g-xqp8). Auf 1.24.1 angehoben, danach 0 Treffer. Kontrollabfrage `log4j-core 2.14.1`: 8 Treffer. Nicht abgedeckt: Gradle-Plugins, Test-Abhängigkeiten, Lücken ohne OSV-Eintrag. |
| 24 | Automatisches Installieren | Geprüft (Logik), Ungeprüft (Gerät) | Vorgabe aus. Installiert wird nur nach bestandener SHA-256-Prüfung (Test: vertauschter Inhalt wird verworfen und gelöscht). Beim Schreiben einer Nachricht wird nicht installiert (Test). Befehle enthalten keinen Text aus Dateinamen: macOS bekommt Pfade als Argumente, Windows lehnt Pfade mit Anführungs- oder Prozentzeichen ab (Tests). Ungeprüft: `msiexec /passive` und das Helfer-Skript auf echten Geräten, Verhalten bei fehlenden Schreibrechten. |
| 22 | Bildschirmfoto-Schutz | Nicht vorhanden | Android setzt `FLAG_SECURE`. Am Rechner gibt es dafür keinen gemeinsamen Weg. Offen. |
| 23 | Pakete signiert | Nicht vorhanden | Keine Apple Developer ID, kein Windows-Zertifikat. Beide Systeme warnen beim ersten Start. Offen, Entscheidung des Inhabers. |
| 25 | Bilder aus dem Internet nur nach Klick | Geprüft (Code, Unit-Test der Auswahl), Ungeprüft (echter Abruf) | Vorgabe des Inhabers vom 02.01.2027. Ohne Klick holt die App nichts. „Bilder laden“ gilt nur für die offene Mail. Abruf nur über HTTPS, ohne Token, ohne Cookies, keine Weiterleitung auf HTTP, nur PNG, JPEG, GIF, WebP, BMP, höchstens 3 MB je Bild, 10 MB und 30 Bilder je Mail. Zählpixel (bis 2 Punkte) und Bilder über HTTP werden nie geholt. Restrisiko, das der Nutzer mit dem Klick annimmt: Der Absender erfährt IP-Adresse und Zeitpunkt. |
| 26 | Eingebettete Bilder | Geprüft (Test gegen den Test-Server, Bildschirmfoto) | `cid:`-Bilder kommen mit Anmeldung nur vom eigenen Mailserver und liegen nur im Arbeitsspeicher. Kein SVG. Sie stehen nicht in der Anhangliste. |
| 27 | Ordner leeren | Geprüft (Test gegen den Test-Server) | Nur Papierkorb und Spam, erst nach Rückfrage in der App. Endgültig. Mails, die auch in einem anderen Ordner liegen, verlieren nur diesen Ordner. |

## Offene Punkte
- Erster Start auf einem echten Mac und einem echten Windows-Rechner, Punkte 2, 5, 10, 14, 15 nachholen.
- Anmeldung gegen den eigenen Stalwart-Server über HTTPS.
- Signatur und Notarisierung klären (kostet: Apple Developer Program, Windows-Zertifikat). Vorher das automatische Installieren nur bewusst einschalten.
- Update-Ablauf auf beiden Systemen einmal durchspielen (Punkt 24).
- Abhängigkeitsprüfung bei jedem Versionssprung wiederholen.
