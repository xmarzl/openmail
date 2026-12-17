//! HTTP(S) zum Server. Standard: nur HTTPS mit Zertifikatsprüfung (rustls mit aws-lc-rs, Wurzeln aus webpki-roots).
//! Klartext-HTTP nur mit ausdrücklichem Schalter und nur zu Loopback-Adressen (Test-Server).

use std::time::Duration;

use ureq::Agent;

use crate::{Ergebnis, Fehler};

const GRENZE_JSON: u64 = 10 * 1024 * 1024;
pub const GRENZE_MAIL: u64 = 50 * 1024 * 1024;

pub struct Antwort {
    pub status: u16,
    pub inhalt: Vec<u8>,
    pub ort: Option<String>,
}

impl Antwort {
    pub fn json(&self) -> Ergebnis<serde_json::Value> {
        serde_json::from_slice(&self.inhalt)
            .map_err(|_| Fehler::Sonst(format!("Server-Antwort ist kein JSON (HTTP {})", self.status)))
    }

    /// Feld `error` einer OAuth-Fehlerantwort (RFC 6749). Nie den ganzen Inhalt ausgeben.
    pub fn oauth_fehler(&self) -> String {
        self.json()
            .ok()
            .and_then(|j| j.get("error").and_then(|e| e.as_str()).map(str::to_owned))
            .unwrap_or_default()
    }
}

#[derive(Debug, PartialEq, Eq)]
struct Ursprung {
    schema: String,
    host: String,
    port: u16,
}

/// Zerlegt eine Adresse (http-Crate). Lehnt Zugangsdaten vor dem Host ab.
/// HTTPS immer, HTTP nur mit Schalter und nur zu 127.0.0.1, localhost oder [::1].
fn ursprung(url: &str, erlaube_http: bool) -> Ergebnis<Ursprung> {
    let uri: ureq::http::Uri = url.parse().map_err(|_| Fehler::Adresse(format!("Adresse unlesbar: {url}")))?;
    let schema = uri.scheme_str().unwrap_or("").to_ascii_lowercase();
    let auth = uri.authority().ok_or_else(|| Fehler::Adresse(format!("Host fehlt: {url}")))?;
    if auth.as_str().contains('@') {
        return Err(Fehler::Adresse(format!("Zugangsdaten in der Adresse nicht erlaubt: {url}")));
    }
    let host = auth.host().to_ascii_lowercase();
    let standard = match schema.as_str() {
        "https" => 443,
        "http" if !erlaube_http => {
            return Err(Fehler::Adresse(format!(
                "Klartext-HTTP nur mit --erlaube-http (nur fuer den Test-Server): {url}"
            )));
        }
        "http" if matches!(host.as_str(), "127.0.0.1" | "localhost" | "[::1]") => 80,
        "http" => return Err(Fehler::Adresse(format!("Klartext-HTTP nur zu Loopback-Adressen: {url}"))),
        _ => return Err(Fehler::Adresse(format!("nur https:// erlaubt: {url}"))),
    };
    Ok(Ursprung { schema, port: auth.port_u16().unwrap_or(standard), host })
}

/// Alle Anfragen gehen nur an Schema, Host und Port von `--server`. Dorthin gehen auch Tokens.
pub struct Netz {
    agent: Agent,
    erlaube_http: bool,
    basis: String,
    ursprung: Ursprung,
}

impl Netz {
    pub fn neu(server: &str, erlaube_http: bool) -> Ergebnis<Self> {
        let basis = server.trim_end_matches('/').to_owned();
        let ursprung = ursprung(&basis, erlaube_http)?;
        let agent: Agent = Agent::config_builder()
            .https_only(!erlaube_http)
            .http_status_as_error(false)
            .max_redirects(0)
            .proxy(None)
            .timeout_connect(Some(Duration::from_secs(10)))
            .timeout_global(Some(Duration::from_secs(120)))
            .user_agent("mailbridge")
            .build()
            .into();
        Ok(Self { agent, erlaube_http, basis, ursprung })
    }

    pub fn basis(&self) -> &str {
        &self.basis
    }

    pub fn pruefen(&self, url: &str) -> Ergebnis<()> {
        if ursprung(url, self.erlaube_http)? != self.ursprung {
            return Err(Fehler::Adresse(format!("andere Adresse als --server: {url}")));
        }
        Ok(())
    }

    /// GET, eine Weiterleitung wird verfolgt, aber nur zum Ursprung von `--server`.
    pub fn get_folgen(&self, url: &str, bearer: Option<&str>, grenze: u64) -> Ergebnis<Antwort> {
        let a = self.get(url, bearer, grenze)?;
        if !(301..=308).contains(&a.status) {
            return Ok(a);
        }
        let ort = a.ort.clone().unwrap_or_default();
        let ziel = if ort.starts_with('/') { format!("{}{ort}", self.basis) } else { ort };
        self.get(&ziel, bearer, grenze)
    }

    pub fn get(&self, url: &str, bearer: Option<&str>, grenze: u64) -> Ergebnis<Antwort> {
        self.pruefen(url)?;
        let mut a = self.agent.get(url);
        if let Some(t) = bearer {
            a = a.header("Authorization", format!("Bearer {t}"));
        }
        lesen(a.call(), grenze)
    }

    pub fn post_form(&self, url: &str, felder: &[(&str, &str)]) -> Ergebnis<Antwort> {
        self.pruefen(url)?;
        lesen(self.agent.post(url).send_form(felder.iter().copied()), GRENZE_JSON)
    }

    pub fn post_json(&self, url: &str, bearer: Option<&str>, daten: &serde_json::Value) -> Ergebnis<Antwort> {
        self.pruefen(url)?;
        let mut a = self.agent.post(url);
        if let Some(t) = bearer {
            a = a.header("Authorization", format!("Bearer {t}"));
        }
        lesen(a.send_json(daten), GRENZE_JSON)
    }

    pub fn post_roh(&self, url: &str, bearer: &str, typ: &str, daten: &[u8]) -> Ergebnis<Antwort> {
        self.pruefen(url)?;
        let a = self
            .agent
            .post(url)
            .header("Authorization", format!("Bearer {bearer}"))
            .header("Content-Type", typ);
        lesen(a.send(daten), GRENZE_JSON)
    }
}

fn lesen(r: Result<ureq::http::Response<ureq::Body>, ureq::Error>, grenze: u64) -> Ergebnis<Antwort> {
    // ureq-Fehler nennen Adresse und Ursache, nie Kopfzeilen oder Inhalt der Anfrage.
    let mut r = r.map_err(|e| Fehler::Sonst(format!("Verbindung zum Server fehlgeschlagen: {e}")))?;
    let status = r.status().as_u16();
    let ort = r
        .headers()
        .get("location")
        .and_then(|v| v.to_str().ok())
        .map(str::to_owned);
    let inhalt = r
        .body_mut()
        .with_config()
        .limit(grenze)
        .read_to_vec()
        .map_err(|e| Fehler::Sonst(format!("Antwort des Servers nicht lesbar: {e}")))?;
    Ok(Antwort { status, inhalt, ort })
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::{Read, Write};

    fn netz(server: &str, http: bool) -> Netz {
        Netz::neu(server, http).unwrap()
    }

    #[test]
    fn https_gleicher_ursprung() {
        let n = netz("https://mail.example.test/", false);
        assert!(n.pruefen("https://mail.example.test/jmap/").is_ok());
        assert!(n.pruefen("https://MAIL.example.test:443/jmap/").is_ok());
        assert!(n.pruefen("https://fremd.example/jmap/").is_err());
        assert!(n.pruefen("https://mail.example.test:8443/jmap/").is_err());
        assert!(n.pruefen("http://mail.example.test/jmap/").is_err());
    }

    #[test]
    fn http_nur_mit_schalter_und_nur_loopback() {
        assert!(Netz::neu("http://127.0.0.1:18480", false).is_err());
        assert!(Netz::neu("http://mail.example.test", true).is_err());
        assert!(Netz::neu("ftp://127.0.0.1/", true).is_err());
        let n = netz("http://127.0.0.1:18480", true);
        assert!(n.pruefen("http://127.0.0.1:18480/jmap/").is_ok());
        assert!(n.pruefen("http://127.0.0.1:18481/jmap/").is_err());
        assert!(n.pruefen("http://127.0.0.1.example.test:18480/").is_err());
        assert!(netz("http://localhost", true).pruefen("http://localhost:80/x").is_ok());
        assert!(netz("http://[::1]:18480", true).pruefen("http://[::1]:18480/x").is_ok());
    }

    #[test]
    fn zugangsdaten_vor_dem_host_abgelehnt() {
        for u in ["http://localhost:1@evil.example/", "http://[::1]@evil.example/", "http://user@127.0.0.1/",
                  "https://a:b@mail.example.test/"] {
            assert!(ursprung(u, true).is_err(), "{u}");
        }
        assert!(netz("http://127.0.0.1:18480", true).pruefen("http://localhost:1@evil.example/").is_err());
    }

    #[test]
    fn weiterleitung_zu_fremdem_host_abgelehnt() {
        let l = std::net::TcpListener::bind("127.0.0.1:0").unwrap();
        let port = l.local_addr().unwrap().port();
        let t = std::thread::spawn(move || {
            let (mut s, _) = l.accept().unwrap();
            let mut puffer = [0u8; 2048];
            let _ = s.read(&mut puffer);
            s.write_all(b"HTTP/1.1 307 Temporary Redirect\r\nLocation: https://evil.example/jmap/session\r\nContent-Length: 0\r\nConnection: close\r\n\r\n").unwrap();
        });
        let n = netz(&format!("http://127.0.0.1:{port}"), true);
        let e = n.get_folgen(&format!("http://127.0.0.1:{port}/.well-known/jmap"), Some("token"), 1024);
        t.join().unwrap();
        assert!(matches!(e, Err(Fehler::Adresse(_))), "{:?}", e.err());
    }
}
