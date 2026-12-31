# CLAUDE.md — kern

## Zweck
- Gemeinsamer Rust-Kern der Bridge für macOS und Windows.
- Module in `src/`:
  - `oauth`: Discovery, Registrierung, Device Flow, Refresh, Widerruf.
  - `jmap`: Sitzung, Ordner, Mails lesen, markieren, verschieben, löschen, ablegen, senden, Änderungen abfragen.
  - `netz`: HTTP(S).
  - `ablage`: Geheimnisse im Schlüsselbund des Systems (Crate `keyring`: macOS Keychain, Windows Credential Manager) oder im Arbeitsspeicher (Tests).
  - `lokal`: lokales Passwort, Vergleich in konstanter Zeit, Bremse für Fehlversuche.

## Regeln
- Krypto nur aus aws-lc-rs (auch TLS über rustls). Nichts selbst bauen.
- Standard ist HTTPS mit Zertifikatsprüfung. Klartext-HTTP nur mit Schalter und nur zu 127.0.0.1, localhost, [::1].
- Alle Anfragen nur an Schema, Host und Port von `--server` (auch apiUrl, downloadUrl, uploadUrl, OAuth-Endpunkte). Zugangsdaten vor dem Host werden abgelehnt.
- Kein Proxy. Höchstens eine Weiterleitung (/.well-known/jmap), nur zum selben Ursprung.
- Dauerhafte Ablehnung durch den Server heißt `Fehler::Abgelehnt`, vorübergehende Fehler `Fehler::Sonst`.
- Tokens und Passwörter nur in `Geheim`. Debug zeigt `***`. Fehlertexte enthalten nie Geheimnisse (auch nicht die des Schlüsselbunds).
- Kein Postfach-Passwort. Gespeichert werden nur Refresh-Token, Client-ID, Kontoname, lokales Passwort.
- Eine Ablage in einer Datei gibt es mit Absicht nicht. Ohne Schlüsselbund (Linux) läuft nur `Speicher`.
- Refresh-Token rotieren: Erneuerung unter Sperre, neues Token sofort in die Ablage. Doppeltes Senden löscht am Server die Anmeldung.
- Lehnt der Server das Refresh-Token ab (Gerät gesperrt), löscht der Kern alle vier Einträge der Ablage (`ablage::alles_loeschen`).
- `keyring` nur als Abhängigkeit für macOS und Windows. Ohne Ziel-Feature fiele es still auf einen Speicher im Arbeitsspeicher zurück.
- Werte über 1000 Zeichen stückelt `Gestueckelt` (Windows nimmt je Eintrag höchstens 2560 Byte).
- Den Schlüsselbund nie in Unit-Tests aufrufen (kann ein Fenster öffnen). Tests nutzen `Speicher`. Der echte Schlüsselbund läuft nur über `mailbridge selbsttest` (CI).

## Offene Fragen
- Wurzelzertifikate kommen aus webpki-roots, nicht aus dem Zertifikatsspeicher des Systems. Eigene Firmen-CAs gehen so nicht.
- Proxy-Einstellungen des Systems werden ignoriert.
- macOS: Der Eintrag im Schlüsselbund hat keine Zugriffsliste nur für dieses Programm. Ohne Signatur kann macOS bei jedem neuen Build nachfragen (auf einem Gerät ungeprüft).
- Die Kopfzeilen-Suche des Servers (`header`-Filter) fand im Test keine Message-ID. Der Kern vergleicht deshalb selbst (`mit_message_id`).
