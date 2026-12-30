# CLAUDE.md — windows-desktop-app

## Zweck
- Mail-Programm für Windows. Spricht JMAP direkt.
- Der Quelltext liegt in `../desktop-app/`. macOS und Windows teilen sich einen Quelltext (Compose Multiplatform).
- Dieser Ordner bleibt als Verweis und für Dinge, die nur Windows betreffen.

## Regeln
- Code nur in `../desktop-app/`. Hier kein zweiter Quelltext.
- Paket: `./gradlew packageMsi` in `../desktop-app/` auf Windows, oder der CI-Lauf `.github/workflows/desktop.yml`.

## Offene Fragen
- Signatur für Windows (ohne sie zeigt SmartScreen eine Warnung). Für ein Einzelunternehmen ungeprüft, siehe ADR 0005 der Bridge.
- Erster Start auf echtem Windows: Credential Manager und Systemmeldungen ungeprüft.
