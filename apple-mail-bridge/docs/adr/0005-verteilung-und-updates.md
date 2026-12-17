# ADR 0005: Verteilung und Updates je Plattform
- Status: Entschieden am 05.12.2026. Wahl: Updates über GitHub Releases. Das Projekt ist Open Source.
- Stand: 2026-12-05
- Der Text unten ist die Analyse vom 04.12.2026.
- Hinweis des Auftraggebers: Das GitHub-Repo ist derzeit privat.

## Abweichung von der Empfehlung
- Die Empfehlung war macOS-Direktvertrieb mit Sparkle 2. Gewählt ist GitHub Releases als Update-Weg. Die Empfehlung zu Sparkle ist überholt.
- Folge: Wie die Programme Updates aus GitHub Releases holen und prüfen: ungeprüft, nicht recherchiert. Signierte Updates bleiben nötig (A12 im Bedrohungsmodell).
- Folge: Ob Kunden Releases eines privaten Repos laden können: ungeprüft, nicht recherchiert.
- Folge: Lizenzfragen (AGPL- und GPL-Bausteine) sind neu zu bewerten. Die Regel "Kein GPL- oder AGPL-Code" in ADR 0004 stammt aus der Closed-Source-Annahme. Bei einem offenen Projekt hängt sie von der Lizenz ab (E9, offen). Juristisch ungeprüft.
- Folge: iOS-Verteilung laut Recherche nur über den App Store. 99 USD pro Jahr, DSA-Trader-Status, Kontaktdaten öffentlich. Andere Wege sind nicht recherchiert.
- Folge: macOS-Notarisierung bleibt für Laien-Kunden nötig (Developer ID, Hardened Runtime, Notarisierung, Stapling, 99 USD pro Jahr).
- Folge: Windows-Signatur bleibt offen (Artifact Signing für ein Einzelunternehmen ungeprüft).
- Folge: Android über Google Play braucht 25 USD einmalig und bei persönlichem Konto 12 Tester über 14 Tage. Sideloading bleibt laut Recherche mit Warnung möglich (Developer Verification ab 2027). Ob Laien das nutzen: ungeprüft.
- Betroffen sind jetzt alle Bausteine: Bridges, Desktop-Mail-Programme (`desktopmail-apple`, `desktopmail-windows`) und Apps. Eine Web-Verteilung entfällt (E8).
- Quellen: `docs/recherche/plattformen-verteilung.md`, `docs/recherche/mail-server.md` (Docker, Releases).
- Kein Rechtsrat.

## Kontext
- Die Bridge läuft auf Laien-Geräten. Installation und Updates müssen ohne Technikwissen gehen. Quelle: `docs/auftrag.md`.
- Jede Plattform hat eigene Regeln für Signierung und Store.

## Optionen und Fakten je Plattform
### Server (Stalwart)
- Docker-Image `stalwartlabs/stalwart:v1`, `latest` meiden. Quelle: `mail-server.md`.
- Releases etwa wöchentlich, mit Breaking Changes in der Vergangenheit. Quelle: `mail-server.md`.

### macOS (Bridge)
- Option A: Direktvertrieb. Signatur "Developer ID Application", Hardened Runtime, Notarisierung, Stapling. Quelle: `plattformen-verteilung.md`.
- Option B: Mac App Store. Auto-Launch nur mit Zustimmung (Regel 2.4.5(iii)). Quelle: `plattformen-verteilung.md`.
- Apple Developer Program: 99 USD pro Jahr. Quelle: `plattformen-verteilung.md`.
- Updates: Sparkle 2 mit EdDSA-Signatur, Appcast über `SUFeedURL`. Privatschlüssel nicht auf den Update-Server. Quelle: `plattformen-verteilung.md`.
- Sparkle ohne App-Bundle (CLI, Daemon): ungeprüft, Grund: nur Folgerung.
- Sparkle-Lizenz: ungeprüft, Grund: auf der Doku-Seite nicht genannt.
- Hintergrunddienst per SMAppService: ungeprüft, Grund: Apple-Doku nicht lesbar.

### Windows (Bridge)
- Azure Artifact Signing ab 9,99 USD pro Monat, kein Hardware-Token, CI-tauglich. Quelle: `plattformen-verteilung.md`.
- Public Trust für Einzelpersonen nur USA oder Kanada. Organisationen u. a. in der EU. Quelle: `plattformen-verteilung.md`.
- Einzelunternehmen als "Organization": ungeprüft, Grund: nicht belegt.
- Validierung 1 bis 30 Werktage. Quelle: `plattformen-verteilung.md`.
- EV-Zertifikate umgehen SmartScreen nicht mehr. Der Microsoft Store umgeht SmartScreen. Quelle: `plattformen-verteilung.md`.
- OV/EV-Zertifikate ab 2026-03-01 höchstens 460 Tage. Quelle: `plattformen-verteilung.md`.
- Autostart und Update-Weg (WinSparkle, MSIX, Velopack, winget): ungeprüft, Grund: nicht recherchiert.

### iOS (nur bei eigener App)
- Keine lokale Bridge im Hintergrund möglich. Quelle: `plattformen-verteilung.md` (TN2277, Guideline 2.5.4).
- Verteilung über App Store. 99 USD pro Jahr (gleiches Programm wie macOS). Quelle: `plattformen-verteilung.md`.
- DSA: Trader-Status Pflicht. Kontaktdaten stehen auf der Produktseite. Quelle: `plattformen-verteilung.md`.

### Android (nur bei eigener App)
- Google Play: einmalig 25 USD. Quelle: `plattformen-verteilung.md`.
- Persönliche Konten: Closed Test mit mindestens 12 Testern über 14 Tage vor Produktion. Quelle: `plattformen-verteilung.md`.
- Trader-Erklärung. Ab 2027-03-01 öffentlich: Kontakt, D-U-N-S, bei Individual-Tradern Telefon und Adresse. Quelle: `plattformen-verteilung.md`.
- Developer Verification global ab 2027. Sideloading bleibt mit Warnung möglich. Quelle: `plattformen-verteilung.md`.
- Lokale Bridge als `specialUse`-Service technisch möglich, Risiko Play-Review. Eigene App braucht keine Bridge. Quelle: `plattformen-verteilung.md`.

### Web
- Keine Store-Pflicht. Updates laufen am Server (Ableitung).

## Empfehlung
- Server: Stalwart-Image mit fester Version pinnen. Update erst nach Test im lokalen Container.
- macOS und Windows betreffen nur Wege mit Bridge (C, B). Bei Weg A gibt es nur Server-Updates.
- macOS: Option A, Direktvertrieb mit Developer ID, Notarisierung und Sparkle 2. Vorbehalt: Sparkle für eine Bridge ohne App-Bundle ist ungeprüft.
- Windows: erst nach Klärung, ob das Einzelunternehmen Artifact Signing als Organisation nutzen kann. Sonst OV-Zertifikat. Preise ungeprüft.
- iOS und Android: nur wenn der Weg mit eigenen Apps gewählt wird.
- Signaturschlüssel nie im Repo und nie auf dem Update-Server.

## Folgen
- Feste Kosten: 99 USD pro Jahr (Apple), bei Windows ab 9,99 USD pro Monat, bei Android einmalig 25 USD.
- Store-Vertrieb macht Kontaktdaten des Anbieters öffentlich (DSA, Play Trader). Ob ein Postfach als Adresse reicht: ungeprüft, Grund: Folgerung, je Store unklar.
- Windows hat das höchste Verteilungsrisiko wegen der Signatur-Frage.
