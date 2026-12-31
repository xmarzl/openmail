# Lizenzen der Rust-Abhängigkeiten (Bridge für macOS und Windows)
- Stand: 2026-12-31. Quelle: `cargo metadata --locked` (Lizenzfeld der Pakete) und crates.io-API, abgerufen 2026-12-08 und 2026-12-31.
- Eigene Lizenz der Crates `kern` und `mailbridge-apple`: `MIT OR Apache-2.0` (Vorschlag, im Workspace gesetzt; Entscheidung des Auftraggebers offen).
- Keine Rechtsberatung. Vor Vertrieb juristisch prüfen.

## Direkte Abhängigkeiten
| Crate | Version | Lizenz | Wofür |
|---|---|---|---|
| ureq | 3.6.0 | MIT OR Apache-2.0 | HTTP(S)-Client (ohne gzip) |
| aws-lc-rs | 1.19.0 | ISC AND (Apache-2.0 OR ISC) | Krypto: TLS-Anbieter für rustls, Zufall, SHA-256, Vergleich in konstanter Zeit |
| serde | 1.0.229 | MIT OR Apache-2.0 | Datenmodell JSON |
| serde_json | 1.0.157 | MIT OR Apache-2.0 | JSON für JMAP und OAuth |
| base64 | 0.23.1 | MIT OR Apache-2.0 | lokales Passwort, SASL PLAIN |
| keyring | 3.6.3 | MIT OR Apache-2.0 | Schlüsselbund des Systems: macOS Keychain (Feature `apple-native`), Windows Credential Manager (Feature `windows-native`). Nur für macOS und Windows eingebunden. Neu am 2026-12-31, ersetzt den direkten Aufruf von security-framework |
| serde, serde_json | wie oben | MIT OR Apache-2.0 | jetzt auch direkt in `mailbridge-apple` (Einstellungen, UID-Zuordnung) |
| imap-codec | 2.0.0-alpha.10 | MIT OR Apache-2.0 | IMAP-Parser und -Kodierung (bringt imap-types 2.0.0-alpha.8 mit, gleiche Lizenz) |

## Wichtige mittelbare Abhängigkeiten
- rustls 0.23.x: Apache-2.0 OR ISC OR MIT (TLS, über ureq).
- aws-lc-sys 0.47.0: ISC AND (Apache-2.0 OR ISC) AND Apache-2.0 AND MIT AND BSD-3-Clause AND (Apache-2.0 OR ISC OR MIT) AND (Apache-2.0 OR ISC OR MIT-0).
- webpki-roots 1.x: CDLA-Permissive-2.0 (Wurzelzertifikate, Datenlizenz).
- Unicode-Tabellen (icu-Crates u. a.): Unicode-3.0.

- Über keyring (`cargo tree`): security-framework 3.7.0 mit core-foundation 0.10.1 (macOS, MIT OR Apache-2.0), windows-sys 0.60.2 und byteorder 1.5.1 (Windows, MIT OR Apache-2.0 bzw. Unlicense OR MIT).
- Über imap-codec: chrono 0.4.45 (MIT OR Apache-2.0). OSV meldet dafür RUSTSEC-2026-0543 („unmaintained“), siehe `sicherheit-bridge.md` Punkt 18.

## Gesamtbild (131 fremde Pakete im Lockfile, 2026-12-31)
- Lizenzfelder der 102 Pakete, die für Windows gebaut werden (`cargo metadata --filter-platform x86_64-pc-windows-msvc`): MIT OR Apache-2.0 (64, in drei Schreibweisen), Unicode-3.0 (18), MIT (5), ISC (3), Apache-2.0 (2), Unlicense OR MIT (2), BSD-3-Clause (1), CDLA-Permissive-2.0 (1), dazu einzelne Kombinationen aus ISC, Apache-2.0, MIT, MIT-0, CC0-1.0.
- Suche nach „GPL“ im Lizenzfeld aller 131 Pakete: 1 Treffer, `r-efi` (MIT OR Apache-2.0 OR LGPL-2.1-or-later, also nur als Wahl). Unter den Paketen für macOS (104) und Windows (102): kein Treffer.
- Keine GPL- oder AGPL-Pflicht im Baum.
- Bewertung: passt zu einem Open-Source-Projekt unter MIT oder Apache-2.0. Lizenztexte und Hinweise müssen einer Verteilung beiliegen (ungeprüft: Werkzeug dafür, z. B. cargo-about, nicht eingerichtet).
- Keine Rechtsberatung.
