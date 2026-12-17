# Recherche: Bedrohungen für Postfächer kleiner Selbstständiger und Wirkung von Standard-Mitteln
- Kein Rechtsrat. Rechtliches nur als Hinweis mit Primärtext.
- Alle Quellen: abgerufen 2026-12-03, sofern nicht anders vermerkt.

## Kernaussagen
### Häufigste Angriffe
- Phishing ist mit etwa 60 % der Fälle der häufigste Einstiegsweg in der EU. Zweiter: Ausnutzen von Schwachstellen mit 21,3 %. Basis: 4875 Vorfälle, 2024-07-01 bis 2025-06-30. Quelle: https://www.enisa.europa.eu/news/eu-consistently-targeted-by-diverse-yet-convergent-threat-groups (abgerufen 2026-12-03)
- Credential Stuffing macht median 19 % aller Anmeldeversuche aus, bei kleinen Organisationen etwa 12 %. Quelle: https://www.verizon.com/business/resources/articles/credential-stuffing-attacks-2025-dbir-research/ (abgerufen 2026-12-03)
- Nutzer auf infizierten Geräten haben median nur 49 % verschiedene Passwörter über Dienste. Quelle: gleiche Seite.
- Microsoft: über 97 % der Identity-Angriffe sind Passwort-Angriffe. Mehr als die Hälfte der Angriffe mit bekanntem Motiv sind Erpressung/Ransomware. Quelle: https://blogs.microsoft.com/on-the-issues/2025/10/16/mddr-2025/ (abgerufen 2026-12-03)
- Microsoft 2020: über 99 % der Password-Spray- und über 97 % der Credential-Stuffing-Angriffe laufen über Legacy Authentication (POP, IMAP, SMTP, MAPI), weil dort keine MFA erzwingbar ist. Quelle: https://learn.microsoft.com/en-ca/entra/identity/conditional-access/block-legacy-authentication (Websuche-Zusammenfassung 2026-12-03)
- SMTP und IMAP sind laut Exchange-Team die am häufigsten so angegriffenen Protokolle. Quelle: Exchange Team Blog "Use authentication policies to fight password spray attacks".
- Lücke: eigene Zahlen für Therapeuten-Praxen gefunden: keine.

### Wirkung von MFA und phishing-resistenter Anmeldung
- Microsoft: MFA kann über 99 % der Identity-basierten Angriffe blockieren (Hersteller-Selbstangabe). Quelle: MDDR 2025, Seite oben.
- Google/NYU/UCSD 2019: SMS-Code blockte 100 % Bots, 96 % Bulk-Phishing, 76 % gezielte Angriffe. On-Device-Prompt: 100 %, 99 %, 90 %. Quelle: https://security.googleblog.com/2019/05/new-research-how-effective-is-basic.html (Websuche-Zusammenfassung 2026-12-03)
- Gleiche Studie: Nutzer mit nur Security Key wurden im Studienzeitraum nicht Opfer gezielten Phishings.
- AiTM-Phishing stiehlt das Session-Cookie. Der Angreifer ist danach angemeldet, egal welche MFA lief. Quelle: https://www.microsoft.com/en-us/security/blog/2022/07/12/from-cookie-theft-to-bec-attackers-use-aitm-phishing-sites-as-entry-point-to-further-financial-fraud/ (Websuche 2026-12-03)
- Microsoft: Passkeys sind die wirksamste Maßnahme gegen AiTM. Quelle: https://techcommunity.microsoft.com/blog/microsoft-entra-blog/defeating-adversary-in-the-middle-phishing-attacks/1751777 (Websuche 2026-12-03)
- NIST SP 800-63B-4: Verifier MÜSSEN auf AAL2 mindestens eine phishing-resistente Option anbieten. AAL3 verlangt sie. Quelle: https://pages.nist.gov/800-63-4/sp800-63b.html (abgerufen 2026-12-03)
- NIST: "Passwords are not phishing-resistant." "Email SHALL NOT be used for out-of-band authentication."
- NIST: Synchronisierbare Authenticators SHALL NOT auf AAL3. Auf AAL2 erlaubt.
- Ableitung: Ein gestohlenes Passwort allein reicht mit Passkey oder Security Key nicht. Ein gestohlenes Session-Token auf kompromittiertem Gerät reicht weiter.

### Warum Microsoft und Google Basic Auth abschalten
- Microsoft: Basic Auth sendet Zugangsdaten bei jedem Request, oft gespeichert auf dem Gerät. MFA ist schwer durchsetzbar. Quelle: https://learn.microsoft.com/en-us/exchange/clients-and-mobile-in-exchange-online/deprecation-of-basic-authentication-exchange-online (Seitenstand 2026-07, abgerufen 2026-12-03)
- Microsoft: Basic Auth ist für EAS, POP, IMAP, EWS, Autodiscover, Outlook in allen Tenants abgeschaltet. Auch App-Passwörter gehen damit nicht.
- Microsoft: OAuth-Tokens haben begrenzte Lebensdauer und sind an App und Ressource gebunden.
- Microsoft: OAuth 2.0 für IMAP/POP/SMTP gibt es seit 2020. Für Outlook plant Microsoft kein OAuth für POP/IMAP.
- Google: Seit 2025-05-01 unterstützen Workspace-Konten keine Less Secure Apps mehr. Zugriff nur per OAuth. App-Passwörter bleiben als Ausnahme für Geräte wie Scanner. Quelle: https://knowledge.workspace.google.com/admin/apps/control-access-to-less-secure-apps (abgerufen 2026-12-03)
- Ableitung: Große Anbieter erzwingen OAuth/Token statt Passwort. Ein eigener Server kann das nachbilden.

### Standard-Weg gegen eigene Bridge
- Standard-Weg: Webmail mit Passkey, App-Passwort je Gerät, IMAP nur per VPN/WireGuard oder IP-Filter.
- Webmail mit Passkey deckt Phishing und Credential Stuffing auf dem Webmail-Login ab.
- Ein App-Passwort je Gerät ist ein statisches Passwort im Mail-Programm. Es erfüllt "kein Postfach-Passwort im Mail-Programm" nicht.
- Ein App-Passwort ist einzeln sperrbar. Es schützt nicht, wenn es vom Gerät gestohlen wird (Ableitung).
- IMAP nur per VPN oder IP-Filter nimmt IMAP aus dem Scan-Bereich. Ein Laie braucht VPN-Setup je Gerät. Mobile IPs wechseln (Ableitung).
- Eigene Bridge: Das Gerät erhält ein Token oder einen Schlüssel statt Passwort. Einzelsperre ist möglich. Aufwand: mehrere Clients (Ableitung).
- Beide Wege lösen nicht: kompromittiertes Gerät, gestohlenes Session-Token, Server-Kompromittierung, Recovery-Missbrauch.

### Restrisiken, die keine Bridge löst
- Kompromittiertes Endgerät: Infostealer lesen Cookies, Tokens, gespeicherte Passwörter.
- Session- und Token-Diebstahl umgeht MFA. Ein Token auf dem Gerät bleibt ein Ziel.
- Roundcube CVE-2025-49113: RCE, CVSS 9,9, Versionen 1.1.0 bis 1.6.10, Fix 1.5.10 / 1.6.11 vom 2025-06-01. Etwa 84.000 ungepatchte Instanzen im Juni 2025 (Shadowserver). Quelle: https://nvd.nist.gov/vuln/detail/CVE-2025-49113 (Websuche 2026-12-03)
- Webmail vergrößert die Angriffsfläche des Servers. Eine Bridge/JMAP-Schicht ebenso (Ableitung).
- Opportunistisches STARTTLS ist per Downgrade und DNS-Fälschung angreifbar. MTA-STS (RFC 8461) und DANE (RFC 7672, braucht DNSSEC) schützen die Strecke zwischen Servern. Eine Bridge zum Client ändert das nicht. Quelle: https://www.rfc-editor.org/rfc/rfc7672.html und https://datatracker.ietf.org/doc/html/rfc8461 (Websuche 2026-12-03)
- Mail ohne Ende-zu-Ende-Verschlüsselung liegt auf Server und bei Gegenstellen im Klartext (Ableitung).
- Recovery ist eine Schwachstelle. NIST verbietet E-Mail als Out-of-Band-Kanal. Quelle: NIST 800-63B-4 Abschn. 3.1.3, 3.2.2.
- Hoster- und DNS-Konto: Angreifer starten mit gestohlenen Zugangsdaten und leiten Verkehr um. CISA empfiehlt phishing-resistente Faktoren. Registry Lock ist nicht überall verfügbar. Quelle: https://www.cisa.gov/emergency-directive-19-01 (Websuche 2026-12-03)
- Ein Hoster-Konto-Takeover umgeht jede Bridge (Ableitung).

### DSGVO und Berufsgeheimnis (nur Hinweis)
- Art. 32 Abs. 1 DSGVO nennt u. a. Pseudonymisierung und Verschlüsselung sowie ein Verfahren zur regelmäßigen Überprüfung der Wirksamkeit. Quelle: https://dsgvo-gesetz.de/art-32-dsgvo/ (abgerufen 2026-12-03, Auszug)
- Art. 32 Abs. 2: Zu berücksichtigen sind Risiken unbefugter Offenlegung und unbefugten Zugangs.
- § 203 Abs. 1 StGB: Unbefugtes Offenbaren eines anvertrauten Geheimnisses wird mit Freiheitsstrafe bis zu einem Jahr oder Geldstrafe bestraft. Nr. 1 nennt Ärzte und Angehörige eines anderen Heilberufs, Nr. 2 Berufspsychologen mit anerkannter Abschlussprüfung. Quelle: https://www.gesetze-im-internet.de/stgb/__203.html (abgerufen 2026-12-03)
- DSK-Orientierungshilfe E-Mail (2021-06-16): Bei normalem Risiko mindestens verpflichtende Transportverschlüsselung. Bei hohem Risiko regelmäßig E2E plus qualifizierte Transportverschlüsselung. Berufsgeheimnis ist ein starker Hinweis auf hohes Risiko. Ob E2E bei Patientendaten Pflicht ist, ist umstritten. Quelle: https://www.LDA.brandenburg.de/sixcms/media.php/9/DSK-OH_E-Mail_16-06-2021_final.pdf (Websuche-Zusammenfassung 2026-12-03)
- Ableitung: Ein sicherer Login ersetzt weder Transportverschlüsselung noch E2E.

## Ungeprüft
- Verizon DBIR 2025: Credential Abuse 22 %, Exploitation 20 %. Grund: Sekundärtext, PDF nicht lesbar.
- Verizon DBIR 2025: Ransomware in 88 % der KMU-Breaches. Grund: Websuche-Zusammenfassung, PDF nicht lesbar.
- Verizon DBIR 2025: 46 % nicht verwalteter Geräte in Infostealer-Logs. Grund: Sekundärzitat (SpyCloud).
- Microsoft: Anstieg Identity-Angriffe um 32 %. Grund: nur Sekundärtext. MFA-Wirkung über 99 %: Methodik nicht geprüft.
- ENISA nennt auf der News-Seite keine Zahl zu Credential-Missbrauch.
- Microsoft Exchange: SMTP-AUTH-Zeitplan (Überarbeitung 2026-01-27, Entfernungsdatum H2 2027). Grund: Beitrag 4489835 nicht abgerufen.
- FBI IC3 2025 (BEC etwa 3 Mrd. USD, Gesamtschaden 20,877 Mrd. USD): Grund: nur via SecurityWeek, ic3.gov-PDF nicht geprüft.
- BSI Lagebericht 2025: Grund: BSI-PDF nicht abgerufen, keine BSI-Zahl zu KMU-Postfächern.
- Brute Force gegen Postfix/Dovecot: Grund: nur Mailinglisten und Foren, keine Studie.
- NIST 800-63B-4 Abschn. 4.2 (Recovery): Text nicht abgerufen.
- Roundcube-CVE: KEV-Aufnahme (2026-02-20) nur aus Sekundärquellen, CISA-Katalog nicht geprüft.
- Registrar-Reset-Mail als häufiges Ziel (ICANN): Folie nicht abgerufen.
- Hetzner-eigene 2FA-Doku: nicht geprüft.
- DSGVO Art. 9 und Art. 33: Wortlaut nicht gelesen (Seite abgeschnitten, Art. 33 nur über Erwägungsgrund 85).
- § 203 Abs. 3/4: Wortlaut nur paraphrasiert. Ob ein Server-Betreiber "mitwirkende Person" ist, ist Rechtsfrage. Welche Berufsgruppen (Coaches, Heilpraktiker) unter § 203 fallen: nicht geprüft.
- DSK-Orientierungshilfe: PDF nicht selbst gelesen.
- Rechtliche Einordnung: durch Fachanwalt, nicht durch Recherche.
