# ADR 0004: Sprache und Framework je Baustein
- Status: Entschieden am 05.12.2026. Wahl: Rust. Begründung des Auftraggebers: Performance.
- Stand: 2026-12-05
- Der Text unten ist die Analyse vom 04.12.2026. Er empfahl Go. Die Empfehlung ist überholt.

## Abweichung von der Empfehlung
- Gewählt ist Rust. Empfohlen war Go.
- Folge: Der Kern ist mit iOS und Android teilbar, über UniFFI (Swift und Kotlin, MPL-2.0). Quelle: `plattformen-verteilung.md`.
- Folge: Der JMAP-Client `jmap-client` ist Apache-2.0 oder MIT. Quelle: `bridges-lizenzen.md`.
- Folge: Für den lokalen IMAP-Server der Bridge gibt es keinen fertigen Server-Baustein mit Storage. Er ist Eigenbau. Quelle: `bridges-lizenzen.md`.
- Folge: `imap-codec` und `imap-next` sind Parser und Protokollschicht (Apache-2.0 oder MIT). Ihre Reife ist ungeprüft. P5 ist darauf umgestellt (`docs/entscheidungen.md`).
- Folge: Eine SMTP-Server-Bibliothek in Rust ist nicht recherchiert.
- Folge: Die Lernkurve ist die höchste der Optionen (Einschätzung, `plattformen-verteilung.md`).
- Folge: Die Performance-Begründung ist nicht gemessen. Ungeprüft.
- Folge: Die Aussage "Lizenz: Bridge soll später auch Closed Source sein können" im Kontext gilt nicht mehr. Das Projekt ist Open Source (ADR 0005, E7). Die Lizenzwahl ist offen (E9).
- Bausteine laut Entscheidung vom 05.12.2026: `mailserver`, `mailbridge-apple`, `mailbridge-windows`, `desktopmail-apple`, `desktopmail-windows`, `appmail-ios`, `appmail-android`. Die Weboberfläche entfällt (E8). Vorschlag für den gemeinsamen Rust-Kern: Ordner `kern` (Name nicht entschieden).
- Die Oberfläche der Desktop-Mail-Programme und Apps ist nicht entschieden (nativ oder geteilt). Offen.
- Quellen: `docs/recherche/plattformen-verteilung.md` (Sprache und Framework), `docs/recherche/bridges-lizenzen.md`, `docs/recherche/mail-server.md`.

## Kontext
- Bausteine: Server-Teil, Bridge macOS und Windows, Apps iOS und Android, Weboberfläche. Quelle: `docs/auftrag.md`.
- Ziel: möglichst viel gemeinsamer Kern. Quelle: `docs/auftrag.md`.
- Die Bridge braucht: lokalen IMAP-Server, lokalen SMTP-Server, JMAP-Client, OAuth-Client, Schlüsselbund-Zugriff. Ableitung aus ADR 0001 und 0002.
- Lizenz: Bridge soll später auch Closed Source sein können. Quelle: `bridges-lizenzen.md` (Rahmen).

## Optionen
### Server-Teil
- A: Kein eigener Code. Server-Teil ist konfiguriertes Stalwart (ADR 0003). Gerätesperre per OAuth-Grant (P1) oder per App-Passwort in der Bridge (P7).
- B: Eigener Dienst vor Stalwart, nur wenn P1 und P7 beide durchfallen (ADR 0002).

### Bridge-Kern
| Option | Bausteine mit Lizenz (Beleg) | Lücken |
|---|---|---|
| Go | `go-smtp` MIT, Server und Client. `go-imap` v2 MIT mit `imapserver`, README "still in development". Gluon MIT, IMAP-Server-Baustein von Proton Bridge. `gomobile bind` für AAR und XCFramework | Gluon-Kopplung an Proton ungeprüft. `go-jmap`-Lizenz ungeprüft |
| Rust + UniFFI | `jmap-client` Apache-2.0/MIT. `imap-codec` und `imap-next` Apache-2.0/MIT, nur Parser und Protokollschicht. UniFFI MPL-2.0 für Swift und Kotlin | Keine fertige Rust-IMAP-Server-Bibliothek mit Storage gefunden. SMTP-Server-Bibliothek in Rust nicht recherchiert |
| Kotlin Multiplatform | Viel UI-Sharing | Schwere JVM-Laufzeit am Server (Einschätzung, `plattformen-verteilung.md`) |
| Flutter | Ein UI-Code | Kern separat nötig (Einschätzung) |
| React Native | TypeScript-Kern | Schwache Desktop-Story (Einschätzung) |
| Tauri 2 | Web-UI plus Rust-Kern, stabil seit Oktober 2024 | Mobil-Reife Ende 2026 ungeprüft, Grund: keine Berichte gefunden |

Quellen: `bridges-lizenzen.md`, `plattformen-verteilung.md`.

Weitere Fakten:
- Proton Bridge: GPL-3.0. Nur Architekturmuster übernehmbar, kein Code. Quelle: `bridges-lizenzen.md`.
- Muster Proton Bridge: lokaler IMAP- und SMTP-Server, GUI per gRPC getrennt, Launcher mit Signaturprüfung, Schlüsselbund. Quelle: `bridges-lizenzen.md`.
- Proton Bridge ist in Go: ungeprüft, Grund: aus `go.mod` geschlossen (`bridges-lizenzen.md`).
- Die Einschätzungen der Tabelle sind keine Messung. Quelle: `plattformen-verteilung.md`.

## Empfehlung
- Server-Teil: Option A, kein eigener Code. Option B nur, wenn P1 und P7 in Meilenstein 2 durchfallen.
- Bridge-Kern nur bei Weg C oder B. Bei Weg A entfällt er (`docs/entscheidungen.md` E1).
- Bridge-Kern: Go.
  - Grund: Für lokalen IMAP- und SMTP-Server gibt es MIT-Bausteine (Gluon, `go-imap` v2, `go-smtp`). In Rust fehlt ein IMAP-Server-Baustein.
  - Grund: Single Binary passt zu CLI und Hintergrunddienst (Einschätzung, `plattformen-verteilung.md`).
  - Vorbehalt: Reife von Gluon und `go-imap` v2 ist ungeprüft. Grund: `go-imap` v2 nennt sich "still in development", Gluon-Kopplung nicht geprüft.
  - Messbare Kriterien für diese Prüfung: P5 in `docs/entscheidungen.md` (Vorschlag, der Auftraggeber kann ändern).
  - Vorbehalt: JMAP-Client in Go muss gewählt werden. `go-jmap`-Lizenz vor Nutzung prüfen.
- Oberfläche der Bridge: später, nicht in diesem Lauf (Oberflächen-Design ist Nicht-Ziel).
- Mobile Apps: offen, nur bei Weg mit eigenen Apps (siehe `docs/entscheidungen.md`). Kern dann per `gomobile bind` teilbar.
- Weboberfläche: fertige JMAP-Webmail statt Eigenbau, siehe `docs/entscheidungen.md`.

## Folgen
- Meilenstein 2 kann den Bridge-Kern erst nach dieser Entscheidung und nach E1 bauen.
- Ein eigener lokaler IMAP-Server ist dauerhaft von einer Person zu pflegen (Ableitung).
- Mit Go teilt der Kern sich mit Mobil nur über `gomobile`. Rust + UniFFI teilt besser, kostet aber den IMAP-Server-Eigenbau (Ableitung).
- Alle Bibliotheken: Lizenztext und Copyright-Hinweis beilegen (MIT, Apache-2.0). Quelle: `bridges-lizenzen.md`.
- Kein GPL- oder AGPL-Code in der Bridge. Quelle: `bridges-lizenzen.md`.
