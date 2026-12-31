# Roadmap mail-bridge
- Stand: 2026-12-05
- Status: Der Auftraggeber hat am 05.12.2026 Weg B entschieden (`docs/entscheidungen.md`, E1 bis E5, E7, E8). Offen: E6, E9.
- Alle Arbeitstage sind eine Einschätzung. Keine Messung, keine Quelle.
- Die Arbeitstage der eigenen Desktop-Mail-Programme (M9, M10) und ihre Pflege sind Einschätzung ohne Quelle. Die Recherche schätzt sie nicht.
- 1 Arbeitstag = 1 Tag Arbeit einer Person.
- Fakten stammen aus `docs/recherche/`, `docs/pruefergebnisse.md` und den ADRs in `docs/adr/`.
- Prüfpunkte P1 bis P8: `docs/entscheidungen.md` Abschnitt "Prüfpunkte".
- Repo-Aufbau (7 Ordner, ein Repo, keine Submodule): `docs/entscheidungen.md` Abschnitt "Bausteine und Repo-Aufbau".

## Stand 31.12.2026
- Die Bridge für macOS und Windows entsteht aus einem Quelltext in `apple-mail-bridge/`. M5 (macOS) und M6 (Windows) teilen sich damit den Code.
- Erreicht: IMAP-Umfang für echte Mail-Programme, dauerhafte UIDs, Schlüsselbund, Autostart, CI auf beiden Systemen. Offen: Prüfung mit echten Mail-Programmen, Paket, Signatur, Updates. Details: `docs/stand.md`.

## Nächster Meilenstein
- M2b: Bridge-Kern als Kommandozeilen-Programm für macOS in Rust.
- Er läuft gegen den vorhandenen Prüfaufbau (`pruefaufbau/`, Stalwart v1.2.3 im Container).
- Grundlage: P1, P2, P3, P7 bestanden, P6 teilweise (`docs/pruefergebnisse.md`).
- Ziel: Lokaler IMAP- und SMTP-Server auf 127.0.0.1, der gegen JMAP liest und sendet. Login per OAuth (P1).
- Dabei prüft er P5 (Reife von `imap-codec` und `imap-next`). Fällt P5 durch, ist E5 neu zu bewerten.

## Meilensteine
| Nr | Meilenstein | Inhalt | Arbeitstage (Einschätzung) | Baustein-Ordner |
|---|---|---|---|---|
| M1 | Entscheidungsgrundlage | Recherche, Bedrohungsmodell, ADRs, Roadmap, Entscheidungen | erledigt | - |
| M2a | Prüfaufbau lokal | Stalwart im Container, Prüfungen P1, P2, P3, P6, P7 mit 8 Tests. Erledigt, P1, P2, P3, P7 bestanden, P6 teilweise | 3 bis 5 (erbracht) | `pruefaufbau`, später `mailserver` |
| M2b | Bridge-Kern als CLI für macOS (Rust) | Lokaler IMAP/SMTP-Server auf JMAP, Lesen und Senden über die Bridge, P5 | 5 bis 7 | `mailbridge-apple`, Kern |
| M3 | Server-Vorlage | Stalwart je Kunde mit fester Version, Passkey- oder TOTP-Pflicht, Listener nach Weg B, Backup, Update-Ablauf. Braucht E6 | 5 bis 8 | `mailserver` |
| M4 | Webmail mit Passkey | entfällt (E8) | 0 (vorher 5 bis 10) | - |
| M5 | Bridge macOS fertig | Schlüsselbund, lokales Login, Hintergrunddienst, Signatur, Notarisierung, Updates über GitHub Releases | 15 bis 25 | `mailbridge-apple` |
| M6 | Bridge Windows | Gleicher Kern, Dienst, Signatur, Update-Weg | 10 bis 15 | `mailbridge-windows` |
| M7 | App Android | Eigene Mail-App über JMAP, Kern per UniFFI | 30 bis 45 | `appmail-android` |
| M8 | App iOS | Eigene Mail-App über JMAP, Kern per UniFFI | 30 bis 45 | `appmail-ios` |
| M9 | Desktop-Mail-Programm macOS | Eigenes Mail-Programm, JMAP direkt | 30 bis 45 (Einschätzung ohne Quelle) | `desktopmail-apple` |
| M10 | Desktop-Mail-Programm Windows | Eigenes Mail-Programm, JMAP direkt | 30 bis 45 (Einschätzung ohne Quelle) | `desktopmail-windows` |

Annahme für M9 und M10 (ohne Quelle): Gleiche Größenordnung wie eine Mobil-App, weil Funktionsumfang und Oberfläche neu entstehen. Der gemeinsame Rust-Kern spart nur einen Teil.

Summe Weg B nach der Entscheidung (Einschätzung):
- M2a + M2b + M3 + M5 bis M10 = 158 bis 240 Arbeitstage.
- Davon sind 3 bis 5 (M2a) erbracht.
- Rechnung niedrig: 3 + 5 + 5 + 15 + 10 + 30 + 30 + 30 + 30 = 158.
- Rechnung hoch: 5 + 7 + 8 + 25 + 15 + 45 + 45 + 45 + 45 = 240.
- Vorher (Stand 04.12.2026, Weg B mit Webmail, ohne Desktop-Mail-Programme): 103 bis 160 Arbeitstage.

Summen der nicht gewählten Wege (Stand 04.12.2026, als Vergleich):
- Weg A Standard-Mittel: 14 bis 25 Arbeitstage.
- Weg C Mittelweg: 43 bis 70 Arbeitstage.

Rust-Aufschlag:
- M2b und M5 enthalten den lokalen IMAP-Server auf JMAP. Dafür gibt es keinen gepflegten fertigen Proxy (`docs/recherche/klaerungen.md` Abschnitt 4).
- In Rust gibt es zusätzlich keinen fertigen IMAP-Server-Baustein (`docs/recherche/bridges-lizenzen.md`). Die Spannen sind nicht für Rust neu geschätzt.
- Ein Aufschlag ist möglich und nicht beziffert (ungeprüft). P5 liefert den ersten Beleg.

Laufende Pflege und Betrieb (Einschätzung, Arbeitstage pro Monat):
- Weg B nach der Entscheidung: 8 bis 14.
- Davon 6 bis 10 aus der ursprünglichen Einschätzung (Stalwart-Updates, lokaler IMAP-Server, Bridge-Updates für macOS und Windows, zwei Apps mit Store-Prüfungen, Support bei Laien).
- Dazu 2 bis 4 für die beiden Desktop-Mail-Programme (Einschätzung ohne Quelle).
- Nicht eingerechnet, weil nicht geschätzt: Support und Issues aus dem offenen Repo, Pflege der Anbindung externer Login-Dienste (E4).
- Entfallen: Pflege der Webmail.
- Vergleich: Weg A 1 bis 2, Weg C 3 bis 5.

Grund für die Spannen:
- M2b und M5: siehe Rust-Aufschlag.
- M6 hängt an der Windows-Signatur für ein Einzelunternehmen (ungeprüft, ADR 0005).
- M8: App Store mit DSA-Trader-Status, Kontaktdaten öffentlich (`docs/recherche/plattformen-verteilung.md`).
- Fällt P1 durch, nutzt die Bridge ein App-Passwort im Schlüsselbund (P7). P1 und P7 sind bestanden, dieser Fall ist nicht eingetreten.
- Ein eigener Server-Teil (plus 5 bis 10 Arbeitstage) ist nicht nötig, solange P1 oder P7 gelten.

## Reihenfolge der Plattformen
Vorschlag. Der Auftraggeber hat die Reihenfolge nicht entschieden.
1. Server-Teil (`mailserver`, Stalwart). Grund: Alle Clients brauchen ihn.
2. `mailbridge-apple`. Grund: Meilenstein 2b verlangt den Bridge-Kern für macOS (`docs/auftrag.md`). Der Kern entsteht hier und dient allen weiteren Bausteinen.
3. `mailbridge-windows`. Grund: Gleicher Kern wie macOS. Später, weil die Signatur-Frage offen ist (ADR 0005).
4. `desktopmail-apple` und 5. `desktopmail-windows`. Grund: Sprechen JMAP direkt. Sie brauchen den Kern, aber keinen IMAP-Server. Reihenfolge der beiden: offen.
6. und 7. `appmail-android` und `appmail-ios`.
   - Reihenfolge der beiden: offen. Grund: Gerätemix der Kunden ist unbekannt (ungeprüft).
   - Hinweis iOS: Eine lokale Bridge ist auf iOS nicht möglich. Die Mail-App von Apple kann kein OAuth (`docs/recherche/plattformen-verteilung.md`). Bis `appmail-ios` fertig ist, hat ein iPhone bei geschlossenem IMAP keinen Zugang außer über Fremdsoftware mit JMAP (ungeprüft, ob es sie gibt). Der Übergang ist offen.
   - Hinweis Android: Persönliches Play-Konto braucht 12 Tester über 14 Tage (`docs/recherche/plattformen-verteilung.md`).
   - Hinweis iOS: Verteilung nur über den App Store (`docs/recherche/plattformen-verteilung.md`).
- Zugriff im Browser: kein Baustein (E8). Nur über extern angebundene Software.

## Stufen (Stand 04.12.2026, Empfehlung, nicht gewählt)
- Stufe 1 (Weg A): M2a, M3, M4.
- Stufe 2 (Ausbau zu Weg C): M2b, M5, M6.
- Stufe 3 (Weg B): M7, M8. Nicht empfohlen. Der Auftraggeber hat Weg B am 05.12.2026 trotzdem gewählt (`docs/entscheidungen.md` E1, Abweichung von der Empfehlung).
- Die Stufen gelten nicht mehr als Plan. Die Meilensteintabelle oben gilt.

## Abhängigkeiten
- M2b braucht E1, E3, E4, E5. Alle entschieden. Offen: P5 (wird in M2b geprüft).
- M3 braucht E2 (entschieden) und E6 (Recovery, offen).
- M5 und M6 brauchen E7 (entschieden, Update-Verfahren aus GitHub Releases ungeprüft) und E9 (Lizenz, offen) vor der Veröffentlichung.
- M7 bis M10 brauchen den Kern aus M2b.
- Anbindung externer Login-Dienste (E4): braucht P8. Kein eigener Meilenstein, weil nicht geschätzt.
- Veröffentlichung des Repos: braucht E9. Das Repo ist derzeit privat.
