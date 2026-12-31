# Signatur für macOS und Windows

Stand: 31.12.2026. Die Pakete aus dem CI-Lauf sind **nicht signiert**. Sie sind vollständig und lauffähig, aber macOS und Windows warnen beim ersten Start vor einem unbekannten Herausgeber.

Eine Signatur ist ein Ausweis des Herausgebers. Den kann nur der Inhaber beantragen, er lässt sich nicht im Repo oder im CI-Lauf erzeugen. Liegt er vor, signiert der CI-Lauf von selbst.

## macOS
Was der Inhaber tut:
1. Apple Developer Program abschließen (developer.apple.com, Jahresgebühr).
2. Im Apple-Konto ein Zertifikat „Developer ID Application“ anlegen und als `.p12` mit Passwort exportieren.
3. Für die Notarisierung ein app-spezifisches Passwort anlegen (appleid.apple.com).
4. Im GitHub-Repo unter Settings, Secrets and variables, Actions diese Geheimnisse eintragen:

| Name | Inhalt |
|---|---|
| `MAC_CERT_P12` | die `.p12`-Datei als Base64 (`base64 -i zertifikat.p12`) |
| `MAC_CERT_PASSWORD` | Passwort der `.p12`-Datei |
| `MAC_SIGN_IDENTITY` | Name des Zertifikats, zum Beispiel `Developer ID Application: Vorname Nachname (TEAMID)` |
| `MAC_NOTARY_APPLE_ID` | Apple-ID (Mailadresse) |
| `MAC_NOTARY_PASSWORD` | das app-spezifische Passwort |
| `MAC_NOTARY_TEAM_ID` | Team-ID aus dem Apple-Konto |

Sind die Geheimnisse da, signiert und notarisiert `.github/workflows/desktop.yml` das Paket. Ohne sie baut der Lauf wie bisher unsigniert.
Ungeprüft: Die Signier-Schritte sind noch nie gelaufen, weil es noch kein Zertifikat gibt. Der erste Lauf mit Geheimnissen ist die Probe.

## Windows
Was der Inhaber tut: einen Weg wählen. Zertifikate für Code-Signatur gibt es seit 2023 nicht mehr als einfache Datei, der Schlüssel liegt in einem Gerät oder in einem Cloud-Dienst.
- Azure Trusted Signing (Microsoft, Monatsgebühr, signiert direkt aus GitHub Actions). Ob ein Einzelunternehmen in Deutschland zugelassen wird, ist ungeprüft.
- Zertifikat einer Zertifizierungsstelle mit Cloud-Signatur (zum Beispiel über einen HSM-Dienst des Anbieters).
- Zertifikat auf USB-Token: geht nicht im CI-Lauf, nur von Hand am eigenen Rechner.

Der CI-Schritt für Windows fehlt noch, weil er vom gewählten Weg abhängt. Nach der Wahl sind es wenige Zeilen.

## Danach
- Das automatische Installieren von Updates kann dann vor dem Installieren die Signatur prüfen. Erst damit ist es gegen ein übernommenes GitHub-Konto abgesichert. Bis dahin steht der Schalter auf „aus“.
- Geheimnisse gehören nur in die GitHub-Secrets. Nie ins Repo, nie in ein Protokoll.
