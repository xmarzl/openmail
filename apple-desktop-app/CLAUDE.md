# CLAUDE.md — apple-desktop-app

## Zweck
- Mail-Programm für macOS. Spricht JMAP direkt.
- Der Quelltext liegt in `../desktop-app/`. macOS und Windows teilen sich einen Quelltext (Compose Multiplatform).
- Dieser Ordner bleibt als Verweis und für Dinge, die nur macOS betreffen.

## Regeln
- Code nur in `../desktop-app/`. Hier kein zweiter Quelltext.
- Paket: `./gradlew packageDmg` in `../desktop-app/` auf einem Mac, oder der CI-Lauf `.github/workflows/desktop.yml`.

## Offene Fragen
- Apple Developer ID und Notarisierung (ohne sie warnt macOS beim ersten Start).
- Paket für Macs mit Intel-Prozessor.
- Erster Start auf einem echten Mac: Schlüsselbund und Systemmeldungen ungeprüft.
