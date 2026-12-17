# CLAUDE.md — docs/adr

## Zweck
- Architektur-Entscheidungen (ADRs) des Projekts mail-bridge.
- 0001 Protokoll, 0002 Login und Geräte-Anmeldung, 0003 Mail-Server, 0004 Sprache und Framework, 0005 Verteilung und Updates.

## Regeln
- Eine Datei je Entscheidung: `NNNN-thema.md`.
- Felder: Status, Kontext, Optionen, Empfehlung, Folgen, Quellen.
- Status bleibt "Vorschlag", bis der Auftraggeber entscheidet. Dann "Entschieden am TT.MM.JJJJ" mit der Wahl.
- Weicht der Auftraggeber von der Empfehlung ab, steht ein Abschnitt "Abweichung von der Empfehlung" mit der belegten Folge.
- Stand: Alle 5 ADRs sind am 05.12.2026 entschieden.
- Jede Sachaussage verweist auf `docs/recherche/`. Sonst "ungeprüft" mit Grund.
- Bei Widerspruch in der Recherche gilt `docs/recherche/klaerungen.md`.
- Ein Fakt je Zeile. Keine Namen von Personen oder Kunden. Keine Firmendaten.

## Offene Fragen
- P1 Gerätesperre per OAuth, P7 JMAP mit App-Passwort, P2 Erreichbarkeit, P3 Lesen und Senden: bestanden (`docs/pruefergebnisse.md`).
- Passkey-Pflicht in Stalwart (ADR 0002, P6): ungeprüft, Passkey nicht prüfbar ohne Browser.
- TOTP je Konto durch den Betreiber erzwingbar (ADR 0002, P6): teilweise. Abschalten über `x:Account/set` verboten, andere Wege ungeprüft.
- Login-Abgabe an externen OIDC-Dienst (Authelia, Authentik) mit Geräte-Sperre und JMAP-Tokens (ADR 0002, P8): ungeprüft.
- Reife von `imap-codec` und `imap-next` für den lokalen IMAP-Server in Rust (ADR 0004, P5): ungeprüft.
- Update-Verfahren über GitHub Releases, Zugriff bei privatem Repo (ADR 0005): ungeprüft.
- Windows-Signatur für ein Einzelunternehmen (ADR 0005): ungeprüft.
- Open-Source-Lizenz (E9): offen. Recovery bei verlorenem Passkey (E6): offen.
- Alle Entscheidungen: `docs/entscheidungen.md`.
