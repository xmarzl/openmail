# Lizenzen der Rust-Abhängigkeiten (Bridge-Kern M2b)
- Stand: 2026-12-08. Quelle: `cargo metadata --locked` (Lizenzfeld der Pakete) und crates.io-API, abgerufen 2026-12-08.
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
| security-framework | 3.7.0 | MIT OR Apache-2.0 | macOS-Schlüsselbund (nur macOS) |
| imap-codec | 2.0.0-alpha.10 | MIT OR Apache-2.0 | IMAP-Parser und -Kodierung (bringt imap-types 2.0.0-alpha.8 mit, gleiche Lizenz) |

## Wichtige mittelbare Abhängigkeiten
- rustls 0.23.x: Apache-2.0 OR ISC OR MIT (TLS, über ureq).
- aws-lc-sys 0.47.0: ISC AND (Apache-2.0 OR ISC) AND Apache-2.0 AND MIT AND BSD-3-Clause AND (Apache-2.0 OR ISC OR MIT) AND (Apache-2.0 OR ISC OR MIT-0).
- webpki-roots 1.x: CDLA-Permissive-2.0 (Wurzelzertifikate, Datenlizenz).
- Unicode-Tabellen (icu-Crates u. a.): Unicode-3.0.

## Gesamtbild (116 fremde Pakete im Lockfile)
- Häufigste Lizenz: MIT OR Apache-2.0 (68 Pakete).
- Weitere: Unicode-3.0, MIT, ISC, Apache-2.0, BSD-3-Clause, CDLA-Permissive-2.0, Unlicense OR MIT, CC0-1.0 OR MIT-0 OR Apache-2.0.
- Ein Paket nennt zusätzlich LGPL-2.1-or-later, aber nur als Wahl neben MIT OR Apache-2.0.
- Keine GPL- oder AGPL-Pflicht im Baum.
- Bewertung: passt zu einem Open-Source-Projekt unter MIT oder Apache-2.0. Lizenztexte und Hinweise müssen einer Verteilung beiliegen (ungeprüft: Werkzeug dafür, z. B. cargo-about, nicht eingerichtet).
