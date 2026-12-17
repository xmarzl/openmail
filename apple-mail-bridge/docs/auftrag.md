# Auftrag: Mail-Bridge

- Stand: 03.12.2026
- Auftraggeber: Inhaber des Repos
- Arbeitstitel: mail-bridge. Der Produktname ist offen.
- Repo: `xmarzl/mail-bridge` auf GitHub. Privat.

## Worum es geht
Ein Betreiber stellt seinen Kunden Server und E-Mail bereit.
Ziel: Jeder Kunde bekommt einen eigenen Mail-Server.
Der Mail-Server läuft im Hoster-Konto des Kunden. Heute ist das Hetzner.
IMAP und POP3 sind nach außen abgeschaltet.
Der Zugriff auf die Postfächer läuft nur über eigene Software mit sicherem Login.

Kernanforderung vom 03.12.2026:
- Ein eigener Mail-Server je Kunde, IMAP und POP3 deaktiviert.
- Dazu eine App oder Bridge mit sicherem Login.
- Später Bridges für Windows und macOS, Apps für Android und iOS, dazu Login im Browser.
- Das ist ein großes Projekt.

## Zielbild
| Baustein | Für wen | Was er tut |
|---|---|---|
| Server-Teil | Mail-Server des Kunden | Nimmt den sicheren Login an. Gibt Zugriff auf Postfächer. IMAP und POP3 bleiben nach außen zu |
| Bridge für macOS | Kunde am Mac | Läuft lokal. Vorhandene Mail-Programme verbinden sich mit der Bridge statt mit dem Server |
| Bridge für Windows | Kunde am PC | Wie macOS |
| App für iOS | Kunde am iPhone | Eigene Mail-App mit sicherem Login |
| App für Android | Kunde am Android-Gerät | Eigene Mail-App mit sicherem Login |
| Weboberfläche | Kunde im Browser | Login im Browser. Mail lesen und schreiben |

## Was „sicherer Login“ mindestens heißt
- Kein Postfach-Passwort, das in einem Mail-Programm gespeichert liegt.
- Ein gestohlenes Passwort allein reicht nicht für den Zugriff.
- Jedes Gerät wird einzeln angemeldet und lässt sich einzeln sperren.
- Der Kunde ist Laie. Die Anmeldung braucht höchstens wenige Schritte.
- Die genaue Technik ist offen. Sie ist Ergebnis der Recherche.
  - Zu prüfen: Passkeys / WebAuthn / OAuth 2 und OIDC / Geräte-Schlüssel / mTLS / JMAP statt IMAP.

## Rahmen
- Zielgruppe der Kunden: Laien ohne Technikwissen.
- Ein Mail-Server je Kunde. Wenige Postfächer je Server.
- Der klassische Mail-Stack: Postfix / Dovecot / OpenDKIM / rspamd / Roundcube.
  - Die Recherche prüft, ob dieser Stack bleibt oder ein anderer besser passt. Beispiel: Stalwart.
- Server stehen in der EU.
- Der Auftraggeber arbeitet allein. Alles muss von einer Person betreibbar sein.
- Arbeitsweise: KISS / DRY / Lazy Senior. Fertige Bausteine vor Eigenbau.
- Vorhandene offene Lösungen zuerst prüfen. Beispiele: Proton Bridge / Stalwart / Mailcow / JMAP-Clients.
  - Lizenzen beachten. Kein Code mit unpassender Lizenz übernehmen.
- Kryptografie nie selbst erfinden. Nur geprüfte Bibliotheken und Standards.

## Ehrliche Ausgangslage
Diese Bedenken stammen aus der Vorbesprechung. Der Lauf prüft sie und bestätigt oder widerlegt sie mit Beleg.
- Ohne IMAP funktioniert kein fremdes Mail-Programm auf dem iPhone.
  - iOS erlaubt keine lokale Bridge im Hintergrund wie am Desktop.
- 5 Clients sind Arbeit für ein Team. Der Auftraggeber ist eine Person.
- Ein großer Teil der Sicherheit ist vielleicht mit Standard-Mitteln erreichbar.
  - Beispiel: Webmail mit Passkey plus App-Passwort je Gerät.
- Der Lauf zeigt deshalb mindestens 2 Wege mit Aufwand und Sicherheitsgewinn. Der Auftraggeber entscheidet.

## Ziel dieses ersten Laufs
Stufe L, zwei Meilensteine.

### Meilenstein 1: Entscheidungsgrundlage
- Recherche zum Stand der Technik mit Quellen.
- Bedrohungsmodell: Gegen wen und was schützt die Lösung? Was schützt sie nicht?
- Architektur als ADRs in `docs/adr/`.
  - Protokoll zwischen Client und Server.
  - Login und Geräte-Anmeldung.
  - Wahl des Mail-Servers.
  - Sprache und Framework je Baustein. Möglichst viel gemeinsamer Kern.
  - Verteilung und Updates je Plattform. Signierung / Notarisierung / App Store / Play Store.
- Roadmap in `docs/roadmap.md`: Meilensteine mit Aufwand in Arbeitstagen und Reihenfolge der Plattformen.
- Liste der Entscheidungen für den Auftraggeber in `docs/entscheidungen.md`. Je Entscheidung: worum es geht / Optionen / Folge / Empfehlung.

### Meilenstein 2: lauffähiger Kern
Erst nach Meilenstein 1. Nur was ohne offene Entscheidung des Auftraggebers geht.
- Test-Mail-Server lokal im Container. Docker ist installiert.
- Server-Teil mit sicherem Login gegen diesen Test-Server.
- Bridge-Kern als Kommandozeilen-Programm für macOS.
  - Ein Mail-Programm oder ein Test-Client liest und sendet über die Bridge eine Mail.
- Automatische Tests für Login / Gerät sperren / Lesen / Senden.
- IMAP und POP3 des Test-Servers sind von außen nicht erreichbar. Ein Test belegt das.

### Nicht in diesem Lauf
- Apps für iOS und Android.
- Bridge für Windows.
- Weboberfläche.
- Oberflächen-Design.
- Einsatz auf einem echten Server.

## Regeln
- Sprache der Doku: Deutsch. Fachbegriffe bleiben englisch.
- Ein Fakt je Zeile. Kurze Sätze.
- Jeder Ordner bekommt eine `CLAUDE.md` mit Zweck / Regeln / offenen Fragen.
- Nichts erfinden. Ungeprüftes heißt „ungeprüft“ mit Grund.
- Keine echten Server anfassen. Kein Deploy. Keine DNS-Änderung.
- Keine echten Postfächer. Keine echten Zugangsdaten. Nur Testdaten.
- Keine Secrets ins Repo.
- Kein Programm starten, das Fenster nach vorn holt. Der Auftraggeber arbeitet am selben Rechner.
- Port 8080 nie belegen.
- Container nach jedem Testlauf stoppen.
- Keine Firmendaten. Das Projekt ist privat.
- Kunden und Personen nie mit Namen nennen.

## Git und GitHub
- Das lokale Repo liegt in diesem Ordner. Branch `main`.
- Das Remote ist `xmarzl/mail-bridge`. Privat. Es existiert seit 03.12.2026.
  - Es enthält nur einen Start-Commit mit `README.md` von GitHub.
  - Der lokale Start-Commit ist noch nicht gepusht. Der erste Push setzt auf dem Remote-Stand auf.
- GitHub-Zugriff und Push laufen über ein lokales Werkzeug des Inhabers, Anleitung nicht im Repo. Kein `gh auth login`. Kein SSH.
  - Push über die Git-Data-API: Blobs / Tree / Commit / Ref-Update.
- Nach jedem fertigen Paket lokal committen.
- Nach jedem Meilenstein pushen.
- Vor jedem Push prüfen: keine Secrets / keine Namen / keine Firmendaten.

## Stand und Bericht
- `docs/stand.md` nach jeder Phase aktualisieren: fertig / offen / nächster Schritt.
- Offene Entscheidungen für den Auftraggeber stehen in `docs/entscheidungen.md`.
- Höchstens 1 Rückfrage vor dem Start. Danach mit Annahmen arbeiten und die Annahmen in `docs/entscheidungen.md` eintragen.
