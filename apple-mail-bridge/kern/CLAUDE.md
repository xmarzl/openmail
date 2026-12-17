# CLAUDE.md — kern

## Zweck
- Gemeinsamer Rust-Kern der Bridges (heute macOS, später Windows).
- Module in `src/`: `oauth` (Discovery, Registrierung, Device Flow, Refresh), `jmap` (Sitzung, Posteingang, Download, Senden), `netz` (HTTP(S)), `ablage` (Geheimnisse), `lokal` (lokales Passwort).

## Regeln
- Krypto nur aus aws-lc-rs (auch TLS über rustls). Nichts selbst bauen.
- Standard ist HTTPS mit Zertifikatsprüfung. Klartext-HTTP nur mit Schalter und nur zu 127.0.0.1, localhost, [::1].
- Alle Anfragen nur an Schema, Host und Port von `--server` (auch apiUrl, downloadUrl, uploadUrl, OAuth-Endpunkte). Zugangsdaten vor dem Host werden abgelehnt.
- Kein Proxy. Höchstens eine Weiterleitung (/.well-known/jmap), nur zum selben Ursprung.
- Dauerhafte Ablehnung durch den Server heißt `Fehler::Abgelehnt`, vorübergehende Fehler `Fehler::Sonst`.
- Tokens und Passwörter nur in `Geheim`. Debug zeigt `***`. Fehlertexte enthalten nie Geheimnisse.
- Kein Postfach-Passwort. Gespeichert werden nur Refresh-Token, Client-ID, Kontoname, lokales Passwort.
- Refresh-Token rotieren: Erneuerung unter Sperre, neues Token sofort in die Ablage. Doppeltes Senden löscht am Server die Anmeldung.
- `Schluesselbund` nie in automatischen Tests aufrufen (kann ein Fenster öffnen). Tests nutzen `Speicher`.

## Offene Fragen
- Wurzelzertifikate kommen aus webpki-roots, nicht aus dem macOS-Zertifikatsspeicher. Eigene Firmen-CAs gehen so nicht.
- Proxy-Einstellungen des Systems werden ignoriert.
- Das Refresh-Token liegt im Schlüsselbund ohne Zugriffsliste nur für dieses Programm (nicht geprüft, Fensterfrage).
