<div align="center">

# OpenMail

**Ein eigener Mail-Server pro Kunde. Eigene Apps. Kein offenes IMAP.**

Stalwart im Docker-Container, Zugriff nur über JMAP mit OAuth.
Jedes Gerät meldet sich einzeln an und lässt sich einzeln sperren.

![Status](https://img.shields.io/badge/Status-im%20Aufbau-orange)
![Server](https://img.shields.io/badge/Server-Stalwart-blue)
![Protokoll](https://img.shields.io/badge/Protokoll-JMAP-blueviolet)
![Docker](https://img.shields.io/badge/Docker-Compose-2496ED)
![Lizenz](https://img.shields.io/badge/Lizenz-offen%20(E9)-lightgrey)

[Server](./mailserver) · [Android](./android-app) · [iOS](./ios-app) · [Bridges](#bridges) · [Desktop](./desktop-app) · [Sicherheit](#sicherheit) · [Dokumentation](#dokumentation)

</div>

---

## Das Prinzip

Klassische Mail-Server geben IMAP und POP3 ins Internet.
Ein gestohlenes Passwort reicht dann für den Zugriff.
OpenMail dreht das um.

- Der Server nimmt nur HTTPS (JMAP, OAuth) und SMTP für eingehende Post an.
- IMAP, POP3 und ManageSieve sind von außen geschlossen.
- Kein Postfach-Passwort liegt in einem Mail-Programm.
- Jedes Gerät hat ein eigenes Token. Ein Klick sperrt es.
- Eigene Apps und Bridges sprechen JMAP. Fremde Mail-Programme hängen an einer lokalen Bridge.

```mermaid
flowchart LR
    subgraph Geräte
        A[Android-App]
        I[iOS-App]
        DM[Desktop-App macOS]
        DW[Desktop-App Windows]
        BM[Bridge macOS]
        BW[Bridge Windows]
    end
    FM[Fremde Mail-Programme<br/>Apple Mail, Outlook, Thunderbird]
    S[(Stalwart<br/>im Docker-Container)]

    A -- JMAP + OAuth --> S
    I -- JMAP + OAuth --> S
    DM -- JMAP + OAuth --> S
    DW -- JMAP + OAuth --> S
    BM -- JMAP + OAuth --> S
    BW -- JMAP + OAuth --> S
    FM -- IMAP / SMTP nur auf 127.0.0.1 --> BM
    FM -- IMAP / SMTP nur auf 127.0.0.1 --> BW
```

## Was in diesem Repo steckt

Ein Repo, ein Ordner pro Baustein. Ein Klick auf den Namen öffnet den Ordner.

### Server

| Baustein | Was er tut | Stand |
|---|---|---|
| **[mailserver](./mailserver)** | Stalwart als fertiges Docker-Setup. Ein `docker compose up -d` auf dem Server genügt. | läuft und ist getestet, auf `main` |

### Mobile Apps

| Baustein | Was er tut | Stand |
|---|---|---|
| **[android-app](./android-app)** | Eigene Mail-App für Android. JMAP, OAuth, Tokens im Android Keystore. | Version 1 auf `main`. Neue Leseansicht (HTML zuerst, Links anklickbar) und automatische Updates gebaut und getestet, auf einem Gerät noch ungeprüft |
| **[ios-app](./ios-app)** | Eigene Mail-App für iPhone und iPad (Swift, SwiftUI). JMAP, OAuth, Tokens im Schlüsselbund. | Erste Fassung. Tests und Bau im CI, Ansichten nur im Simulator mit Testdaten gesehen. Kein echtes iPhone, kein echter Server, kein installierbares Paket (braucht Apple Developer Program, siehe `ios-app/docs/verteilung.md`) |

### Bridges

Eine Bridge läuft lokal auf dem Rechner.
Vorhandene Mail-Programme sprechen mit ihr per IMAP und SMTP auf `127.0.0.1`.
Die Bridge übersetzt zu JMAP und meldet sich per OAuth am Server an.

| Baustein | Was er tut | Stand |
|---|---|---|
| **[apple-mail-bridge](./apple-mail-bridge)** | Bridge für macOS und Windows aus einem Quelltext (Rust). Lokaler IMAP/SMTP-Dienst auf JMAP. Enthält Prüfaufbau und alle Projektdokumente. | Tests und Programme laufen im CI auf macOS und Windows. Mit echten Mail-Programmen (Apple Mail, Outlook, Thunderbird) ungeprüft. Kein Installationspaket, keine Signatur |
| **[windows-mail-bridge](./windows-mail-bridge)** | Verweis auf `apple-mail-bridge`. | siehe dort |

### Desktop-Apps

Eigenes Mail-Programm, das JMAP direkt spricht. Keine Bridge nötig.
macOS und Windows teilen sich einen Quelltext und sehen aus wie die Android-App.

| Baustein | Was er tut | Stand |
|---|---|---|
| **[desktop-app](./desktop-app)** | Mail-Programm für macOS und Windows (Kotlin, Compose Multiplatform). Nutzt den Protokoll-Kern der Android-App. | Version 0.1.0. Tests und Pakete (`.dmg`, `.msi`) laufen im CI auf macOS und Windows. Von Hand auf echten Geräten noch ungeprüft |
| **[apple-desktop-app](./apple-desktop-app)** | Verweis auf `desktop-app`, Offenes nur für macOS. | siehe `desktop-app` |
| **[windows-desktop-app](./windows-desktop-app)** | Verweis auf `desktop-app`, Offenes nur für Windows. | siehe `desktop-app` |

## Schnellstart Server

Voraussetzung: Linux-Server mit Docker und eine Domain mit Zugriff auf die DNS-Einträge.

```bash
git clone https://github.com/xmarzl/openmail.git
cd openmail/mailserver
cp .env.example .env      # Domain, Hostname und Admin-Passwort eintragen
docker compose up -d
```

Die vollständige Anleitung mit DNS-Einträgen (MX, SPF, DKIM, DMARC), Update und Backup steht in `mailserver/README.md`.

## Sicherheit

Das Ziel ist ein Server, der von außen fast nichts anbietet.

| Port | Dienst | Von außen |
|---|---|---|
| 443 | HTTPS (JMAP und OAuth) | offen |
| 25 | SMTP, nur Einlieferung eingehender Post | offen |
| 143, 993 | IMAP | geschlossen |
| 110, 995 | POP3 | geschlossen |
| 4190 | ManageSieve | geschlossen |
| 465, 587 | Submission (Clients senden über JMAP) | geschlossen |
| Admin-Oberfläche | Verwaltung | nur lokal |

Weitere Regeln:

- Kein Postfach-Passwort in Apps und Bridges. Anmeldung per OAuth.
- Jedes Gerät einzeln sperrbar. Getestet: Das Token wird nach unter 1 Sekunde abgelehnt.
- Image von Stalwart mit festem Tag und Digest.
- Keine Secrets im Repo. `.env` ist ignoriert.
- Krypto wird nie selbst gebaut. Login und Tokens macht Stalwart.

Der Stand der Prüfpunkte steht in [`apple-mail-bridge/docs/pruefergebnisse.md`](./apple-mail-bridge/docs/pruefergebnisse.md).

## Dokumentation

| Dokument | Inhalt |
|---|---|
| [`docs/projektwissen.md`](./docs/projektwissen.md) | Entscheidungen, Stand und Arbeitsregeln |
| [`apple-mail-bridge/docs/auftrag.md`](./apple-mail-bridge/docs/auftrag.md) | Auftrag und Zielbild |
| [`apple-mail-bridge/docs/entscheidungen.md`](./apple-mail-bridge/docs/entscheidungen.md) | Entscheidungen E1 bis E9 mit Begründung |
| [`apple-mail-bridge/docs/roadmap.md`](./apple-mail-bridge/docs/roadmap.md) | Meilensteine |
| [`apple-mail-bridge/docs/bedrohungsmodell.md`](./apple-mail-bridge/docs/bedrohungsmodell.md) | Bedrohungsmodell |
| [`apple-mail-bridge/docs/mail-programm-einrichten.md`](./apple-mail-bridge/docs/mail-programm-einrichten.md) | Bridge in Apple Mail, Outlook und Thunderbird einrichten |
| [`apple-mail-bridge/docs/sicherheit-bridge.md`](./apple-mail-bridge/docs/sicherheit-bridge.md) | Sicherheit der Bridge, bewusste Grenzen |
| [`apple-mail-bridge/docs/adr/`](./apple-mail-bridge/docs/adr) | Architekturentscheidungen |
| [`apple-mail-bridge/docs/recherche/`](./apple-mail-bridge/docs/recherche) | Recherche zum Stand der Technik |

## Entscheidungen

| Nr | Thema | Wahl |
|---|---|---|
| E1 | Weg | Bridge plus eigene Apps |
| E2 | Mail-Server | Stalwart |
| E3 | Protokoll | JMAP |
| E4 | Login | OAuth über Stalwart |
| E5 | Sprache des Kerns | Rust |
| E7 | Verteilung | GitHub Releases |
| E8 | Webmail | keines |
| E6 | Recovery bei verlorenem Passkey | offen |
| E9 | Lizenz | offen |

## Mitarbeiten

Jeder Ordner hat eine eigene `CLAUDE.md` mit Zweck, Regeln und offenen Fragen.
Commits bleiben klein. Ein Commit ist ein abgeschlossener Schritt.
Es gehören keine echten Zugangsdaten und keine Secrets ins Repo.

## Lizenz

Die Lizenz ist offen (Entscheidung E9) und wird vor einer Veröffentlichung geklärt.
Das Repo ist öffentlich.
