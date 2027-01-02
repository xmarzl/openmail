# Projektwissen OpenMail

Stand: 31.12.2026.
Sammelt, was über das Projekt bekannt ist. Quellen: `apple-mail-bridge/docs/`.

## Ziel
- Jeder Kunde bekommt einen eigenen Mail-Server (Stalwart) im eigenen Hoster-Konto (heute Hetzner).
- IMAP, POP3 und Submission sind nach außen zu.
- Zugriff nur über eigene Software mit sicherem Login.

## Sicherer Login heißt mindestens
- Kein Postfach-Passwort in einem Mail-Programm gespeichert.
- Ein gestohlenes Passwort allein reicht nicht.
- Jedes Gerät wird einzeln angemeldet und einzeln gesperrt.
- Der Kunde ist Laie. Wenige Schritte bei der Anmeldung.

## Entschieden (05.12.2026)
- E1 Weg: Bridge plus Apps (volles Zielbild).
- E2 Server: Stalwart Community, Version gepinnt.
- E3 Protokoll: JMAP über HTTPS.
- E4 Login: OAuth über Stalwart. Authelia und Authentik sollen anbindbar sein (P8 ungeprüft).
- E5 Sprache für den gemeinsamen Kern: Rust.
- E7 Verteilung: GitHub Releases, Open Source.
- E8 Webmail: kein eigenes Webmail.
- Offen: E6 (Recovery bei verlorenem Passkey), E9 (Lizenz).

## Entschieden (14.12.2026)
- Apple-Bridge ist pausiert.
- Priorität 1: Stalwart-Server als fertiges Docker-Setup.
- Priorität 2: Android-App.
- Alle Bausteine liegen in diesem Repo als Unterordner.

## Entschieden (30.12.2026, Desktop-Session, änderbar durch den Inhaber)
- Desktop-App für macOS und Windows aus einem Quelltext: `desktop-app/` (Kotlin, Compose Multiplatform).
- Sie nutzt den Protokoll-Kern der Android-App, ohne Kopie. Begründung: `desktop-app/docs/adr-desktop.md`.
- Der Ordner `mailserver/` bleibt. Er enthält nicht Stalwart selbst, sondern die Einrichtung (Docker-Setup, geschlossene Ports, Tests).
- Am Server braucht die Desktop-App nichts Zusätzliches. Stalwart bringt JMAP und OAuth mit.

## Technischer Stand
- Prüfaufbau mit Stalwart v1.2.3 im Container: `apple-mail-bridge/pruefaufbau/` (`make test`, 8 Tests grün).
- Fester Image-Tag mit Digest: siehe `apple-mail-bridge/pruefaufbau/compose.yml`.
- Prüfpunkte bestanden: P1 Gerät sperren per OAuth, P2 IMAP/POP3 von außen zu, P3 Lesen und Senden per JMAP, P7 App-Passwort je Gerät.
- P6 teilweise (TOTP ja, Passkey nicht ohne Browser prüfbar).
- P5: Die Bridge nutzt `imap-codec` (Alpha, gepinnt), `imap-next` nicht. Ungeprüft: P8 externer OIDC-Login.
- Grenzen des bisherigen Tests: ein Rechner, HTTP statt HTTPS, Test-Domain `example.test`.
- Bridge-Kern (Rust): `apple-mail-bridge/kern` (JMAP-Client, OAuth Device Flow) und `apple-mail-bridge/mailbridge-apple`.
- Bridge-Stand 31.12.2026: 60 Unit-Tests, 16 End-zu-End-Tests gegen Stalwart (imaplib, smtplib, mbsync, curl). CI-Ablauf „Bridge“ baut und prüft auf macOS, Windows und Ubuntu. Mit Apple Mail, Outlook und Thunderbird ungeprüft.
- Android-Hinweis: Persönliches Play-Konto braucht 12 Tester über 14 Tage (`apple-mail-bridge/docs/recherche/plattformen-verteilung.md`).

## Arbeitsregeln
- Port 8080 nie belegen. Test-Ports nur auf 127.0.0.1 im Bereich 18000 bis 18999.
- Alle Docker-Container, Volumes und Netze tragen ein Label, damit Aufräumen sicher geht.
- Krypto nie selbst bauen. Login und Tokens macht Stalwart.
- Fachliche Prüfpunkte nur protokollieren, nicht zurechtbiegen.
- Rust liegt unter `~/.cargo/bin` und steht nicht im PATH.
- GitHub-Zugriff und Push laufen über ein lokales Werkzeug des Inhabers, Anleitung nicht im Repo.
- Push ohne git-Credentials über die Git-Data-API. Werkzeug: `tools/push-api.py`.

## Stand der Branches (31.12.2026)
- `main` enthält alle Bausteine: Server (vorher Branch `server`), Android (vorher Branch `android`), Desktop. Zusammengeführt auf Wunsch des Inhabers.

## Entschieden (31.12.2026, Inhaber)
- HTML-Ansicht ist die Vorgabe beim Lesen, in der Android-App und am Rechner. Text-Ansicht per Umschalter.
- Automatische Update-Suche in allen Apps, automatisches Installieren je mit eigenem Schalter. Die Regel „Updates nur auf Nachfrage“ gilt nicht mehr.
- Der Inhaber beschafft die Signaturen für macOS und Windows (`desktop-app/docs/signatur.md`).
- iOS-App begonnen: `ios-app/` (Swift, SwiftUI, eigener Swift-Kern, der dem Kotlin-Kern folgt). Stand: 155 Kern-Tests, CI-Ablauf „iOS“ baut für den Simulator und macht Bildschirmfotos. Verteilung ohne App Store: TestFlight empfohlen (`ios-app/docs/verteilung.md`).
- Die Bridge ist wieder aufgenommen: ein Quelltext für macOS und Windows in `apple-mail-bridge/`. `windows-mail-bridge/` ist nur Verweis.

## Entschieden (02.01.2027, Inhaber)
- `main` wird nach jedem geprüften Schritt ohne Rückfrage nachgezogen. Releases bleiben Entwürfe, veröffentlichen tut der Inhaber.
- Android-Releases signiert der Release-Lauf bei GitHub mit einem neuen Schlüssel aus den GitHub-Secrets (ab 0.4.0). Der alte Schlüssel gilt nicht mehr.
- Bilder aus dem Internet in HTML-Mails: nur nach „Bilder laden“, nur für die offene Mail, nur HTTPS. Eingebettete Bilder sofort.
- Mail-Signatur liegt am Server (JMAP-Identität) und gilt für alle OpenMail-Apps des Postfachs. Roundcube bleibt getrennt.
- Papierkorb und Spam lassen sich leeren. Farbschema wählbar (wie das Gerät, hell, dunkel).

## Offene Fragen
- Desktop: Signatur für macOS und Windows, erster Start auf echten Geräten, gemeinsame Release-Nummern für Android und Desktop.
- Bridge: lokales TLS (derzeit bewusst keines, Begründung in `apple-mail-bridge/docs/sicherheit-bridge.md`), Probe mit echten Mail-Programmen, Installationspaket und Signatur.
- iOS: Apple Developer Program (Inhaber), Probe auf echtem iPhone gegen echten Server, Push für sofortige Meldungen. Drei Fassungen des Protokolls (Rust, Kotlin, Swift): gemeinsamer Kern offen.
- E6: Recovery bei verlorenem Passkey.
- E9: Open-Source-Lizenz.
- Gemeinsamer Kern: Android nutzt `apple-mail-bridge/kern` per UniFFI oder spricht JMAP nativ in Kotlin. Entscheidung liegt beim Android-Baustein.
