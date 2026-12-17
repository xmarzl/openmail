# Klärungen R6 (Widersprüche und Lücken)
- Stand: 2026-12-03
- Gilt für: Entscheidungen zu Stalwart, Lizenzfolgen, OAuth-Profil, IMAP-Proxy. Keine Rechtsberatung.

## 1 Stalwart-Lizenz und Funktionsgrenze
- Aktuell ist SELv2: README v1.0.1 nennt "dual-licensed under ... AGPL v3.0 and the Stalwart Enterprise License v2 (SELv2)" (https://raw.githubusercontent.com/stalwartlabs/stalwart/v1.0.1/README.md, abgerufen 2026-12-03)
- SELv2-Vertrag datiert 2026-05-03, SELv1 ist die ältere Fassung (Stand 2024-07-08) (Websuche-Treffer auf stalw.art/legal/license-world.pdf und Windriver-Liste, abgerufen 2026-12-03; PDF selbst nicht geöffnet) (ungeprüft: Datum nur aus Suchsnippet)
- Der Widerspruch SELv1 vs SELv2 ist damit zugunsten SELv2 aufgelöst; SELv1 ist veraltet (Support-Thread "SELv1 or SELv2" zeigt Inkonsistenz in Proxy-Repo-README) (https://support.stalw.art/t/stalwartlabs-stalwart-proxy-selv1-or-selv2/628, nur in Suchtreffer gesehen, abgerufen 2026-12-03) (ungeprüft: Thread nicht geöffnet)
- OIDC, Drittanbieter-OIDC, Passkeys (WebAuthn), App-Passwörter (Label, IP-Beschränkung, Ablauf), OAuth 2.0 (Device Flow, PKCE), JMAP (Mail, Sieve, Kalender, Kontakte, WebSocket) sind in Community (AGPL) enthalten (https://stalw.art/compare, abgerufen 2026-12-03)
- Nur Enterprise: Multi-Tenancy, SCIM, Verzeichnisse je Domäne, KI-Modelle, Wiederherstellung gelöschter Objekte/Konten, gespeicherte Metriken/Traces, Sharding/Read-Replicas, Logos/Templates je Tenant (https://stalw.art/docs/server/enterprise/, abgerufen 2026-12-03)
- Zusage: "No existing open source feature will ever be moved to the Enterprise edition." (README v1.0.1, abgerufen 2026-12-03)

## 2 AGPL-3.0 bei unverändertem Serverbetrieb
- Pflicht aus Abschnitt 13 greift laut Wortlaut bei "if you modify the Program": "your modified version must prominently offer all users interacting with it remotely" Zugang zum Quelltext (https://www.gnu.org/licenses/agpl-3.0.txt, via SPDX-Textkopie, abgerufen 2026-12-03; nur Teilzitat, da Abrufwerkzeug Länge begrenzt)
- "modify" = "to copy from or adapt all or part of the work in a fashion requiring copyright permission, other than the making of an exact copy" (AGPL-3.0 Abschnitt 0, abgerufen 2026-12-03)
- "convey" = "any kind of propagation that enables other parties to make or receive copies"; "propagate" nimmt "executing it on a computer" aus (AGPL-3.0 Abschnitt 0, abgerufen 2026-12-03)
- Daraus nach Wortlaut: unverändertes Ausführen ist weder modify noch propagate; Abschnitt-13-Angebot ist an Modifikation geknüpft (eigene Lesart des Wortlauts, keine Rechtsberatung)
- FSF-FAQ: "pipes, sockets and command-line arguments are communication mechanisms normally used between two separate programs"; ausnahmsweise kann sehr enger Austausch interner Datenstrukturen als ein kombiniertes Programm gelten (https://www.gnu.org/licenses/gpl-faq.html, nur über Suchzusammenfassung belegt, abgerufen 2026-12-03) (ungeprüft: FAQ-Seite war nicht abrufbar, Zitat aus Suchsnippet)
- Hinweis: Eigene Clients nur über JMAP/IMAP/HTTP sind Netzwerkprotokoll-Kommunikation; Einbinden von Stalwart-Code (Crates, Bibliotheken) in den Client wäre etwas anderes und hier nicht geprüft

## 3 IETF-Draft draft-ietf-mailmaint-oauth-public
- Aktuell Version -08, veröffentlicht 2026-11-18, aktiver Internet-Draft der WG mailmaint, Ziel Informational, läuft ab 2027-05-22 (https://datatracker.ietf.org/doc/draft-ietf-mailmaint-oauth-public/ und .../doc/html/draft-ietf-mailmaint-oauth-public-08, abgerufen 2026-12-03)
- Titel "OAuth Profile for Native Clients of Open Protocols"; aktualisiert RFC 8620 (bei Annahme); ersetzt draft-jenkins-oauth-public (gleiche Quelle)
- Widerspruch -06 vs -08 aufgelöst: -06 ist veraltet

## 4 JMAP-zu-IMAP-Proxy (lokales IMAP vorn, JMAP hinten)
- Ja, aber nicht gepflegt: stalwartlabs/imap-to-jmap, IMAP4rev2-Server mit JMAP-Backend, Lizenz AGPL-3.0, Repo am 2024-10-08 archiviert (read-only), Entwicklung ins Stalwart-Hauptrepo verlegt (https://github.com/stalwartlabs/imap-to-jmap, abgerufen 2026-12-03)
- Gepflegte Alternative in dieser Richtung: keine gefunden. Treffer wie legacy-proxy, jmap-perl, jmapper gehen in Gegenrichtung (JMAP vorn, IMAP hinten) (Websuche, abgerufen 2026-12-03) (ungeprüft: Repos nicht geöffnet)
- Die frühere Angabe "MIT" im Fach-MD ist für dieses Repo nicht belegt: Lizenz ist AGPL-3.0

## 5 Widerruf je Gerät
- App-Passwörter: einzeln anlegen (Account Manager > Credentials, oder `stalwart-cli create AppPassword` mit description, permissions, allowedIps, expiresAt) und einzeln löschen; Widerruf berührt weder Kontopasswort noch andere Geräte (https://stalw.art/docs/auth/authentication/app-password/, abgerufen 2026-12-03)
- Limit je Konto: Quota `maxAppPasswords`, Standard 5 (gleiche Quelle)
- Admin-Löschung über `x:AppPassword/set` mit accountId, braucht `impersonate` und `sysAppPasswordCreate` (gleiche Quelle)
- OAuth: Widerruf wirkt auf die Grant-Ebene (eine Anwendung/Autorisierung). "A successful revocation deletes the whole grant." Nutzer können unter Connected Applications eine App beenden (https://stalw.art/docs/auth/oauth/tokens/, abgerufen 2026-12-03)
- Ein gerätegenauer Token-Widerruf ist nicht ausdrücklich dokumentiert; er ergäbe sich nur, wenn jedes Gerät einen eigenen Grant hat (ungeprüft: Doku nennt kein Gerätekonzept)
- Eine Passwortänderung macht alle Tokens ungültig; Änderung/Löschen von App-Passwörtern lässt Tokens gültig (gleiche Quelle)

## 6 Port 8080
- Ja: Standard-Listener `http`, Klartext-HTTP, `bind` = `[::]:8080` (https://stalw.art/docs/server/listener/, abgerufen 2026-12-03)
- Umlegen: Listener-Objekt, Feld `bind`, z. B. `{"127.0.0.1:8000": true}`; WebUI Settings > Network > Listeners (gleiche Quelle)
- Änderung greift erst nach Neustart des Servers (gleiche Quelle)

## Ungeprüft
- [ ] Wortlaut AGPL Abschnitt 13 und FSF-FAQ im Volltext gegenlesen (gnu.org war nicht stabil abrufbar)
- [ ] SELv2-PDF direkt öffnen und Datum prüfen

## Quellen
- https://stalw.art/compare, https://stalw.art/docs/server/enterprise/, https://stalw.art/docs/server/listener/ (abgerufen 2026-12-03)
- https://stalw.art/docs/auth/authentication/app-password/, https://stalw.art/docs/auth/oauth/tokens/, https://stalw.art/docs/auth/oauth/endpoints/ (abgerufen 2026-12-03)
- https://datatracker.ietf.org/doc/draft-ietf-mailmaint-oauth-public/ (abgerufen 2026-12-03)
- https://github.com/stalwartlabs/imap-to-jmap (abgerufen 2026-12-03)
