//! OAuth 2.0 für ein Gerät: Endpunkte per Discovery (RFC 8414), dynamische Registrierung (RFC 7591),
//! Device Flow (RFC 8628) und Refresh mit Rotation.

use std::thread::sleep;
use std::time::{Duration, Instant};

use serde_json::json;

use crate::netz::Netz;
use crate::{Ergebnis, Fehler, Geheim};

pub const SCOPE: &str = "urn:ietf:params:oauth:scope:mail";
const DEVICE_GRANT: &str = "urn:ietf:params:oauth:grant-type:device_code";

pub struct Endpunkte {
    pub registrierung: String,
    pub geraet: String,
    pub token: String,
    /// Widerruf nach RFC 7009, falls die Discovery ihn nennt.
    pub widerruf: Option<String>,
}

pub struct Geraetecode {
    device_code: Geheim,
    pub user_code: String,
    pub verification_uri: String,
    pub verification_uri_complete: Option<String>,
    intervall: u64,
    gueltig_s: u64,
}

pub struct Tokens {
    pub access: Geheim,
    pub refresh: Option<Geheim>,
    pub konto: Option<String>,
}

fn text(j: &serde_json::Value, feld: &str) -> Option<String> {
    j.get(feld).and_then(|v| v.as_str()).map(str::to_owned)
}

pub fn endpunkte(netz: &Netz) -> Ergebnis<Endpunkte> {
    let a = netz.get(&format!("{}/.well-known/oauth-authorization-server", netz.basis()), None, 1024 * 1024)?;
    if a.status != 200 {
        return Err(Fehler::Sonst(format!("OAuth-Discovery: HTTP {}", a.status)));
    }
    let j = a.json()?;
    let feld = |n: &str| {
        let url = text(&j, n).ok_or_else(|| Fehler::Sonst(format!("OAuth-Discovery: {n} fehlt")))?;
        netz.pruefen(&url)?;
        Ok::<_, Fehler>(url)
    };
    Ok(Endpunkte {
        registrierung: feld("registration_endpoint")?,
        geraet: feld("device_authorization_endpoint")?,
        token: feld("token_endpoint")?,
        widerruf: text(&j, "revocation_endpoint").filter(|u| netz.pruefen(u).is_ok()),
    })
}

/// Registriert die Bridge als öffentlichen Client (ohne Client-Geheimnis). Gibt die Client-ID zurück.
pub fn registrieren(netz: &Netz, e: &Endpunkte, name: &str) -> Ergebnis<String> {
    let a = netz.post_json(
        &e.registrierung,
        None,
        &json!({
            "client_name": name,
            "redirect_uris": ["http://127.0.0.1/callback"],
            "token_endpoint_auth_method": "none",
            "grant_types": ["authorization_code", "refresh_token", DEVICE_GRANT],
            "response_types": ["code"],
            "scope": SCOPE,
        }),
    )?;
    if a.status != 201 && a.status != 200 {
        return Err(Fehler::Sonst(format!("Registrierung abgelehnt: HTTP {}", a.status)));
    }
    text(&a.json()?, "client_id").ok_or_else(|| Fehler::Sonst("Registrierung: client_id fehlt".into()))
}

pub fn geraet_start(netz: &Netz, e: &Endpunkte, client_id: &str) -> Ergebnis<Geraetecode> {
    let a = netz.post_form(&e.geraet, &[("client_id", client_id), ("scope", SCOPE)])?;
    if a.status != 200 {
        return Err(Fehler::Sonst(format!(
            "Geraete-Anmeldung abgelehnt: HTTP {} {}",
            a.status,
            a.oauth_fehler()
        )));
    }
    let j = a.json()?;
    let fehlt = |n: &str| Fehler::Sonst(format!("Geraete-Anmeldung: {n} fehlt"));
    Ok(Geraetecode {
        device_code: Geheim::neu(text(&j, "device_code").ok_or_else(|| fehlt("device_code"))?),
        user_code: text(&j, "user_code").ok_or_else(|| fehlt("user_code"))?,
        verification_uri: text(&j, "verification_uri").ok_or_else(|| fehlt("verification_uri"))?,
        verification_uri_complete: text(&j, "verification_uri_complete"),
        intervall: j.get("interval").and_then(|v| v.as_u64()).unwrap_or(5).max(1),
        gueltig_s: j.get("expires_in").and_then(|v| v.as_u64()).unwrap_or(600),
    })
}

/// Fragt den Token-Endpunkt im vorgegebenen Abstand ab, bis der Nutzer bestätigt, ablehnt oder der Code abläuft.
pub fn geraet_warten(netz: &Netz, e: &Endpunkte, client_id: &str, code: &Geraetecode) -> Ergebnis<Tokens> {
    let ende = Instant::now() + Duration::from_secs(code.gueltig_s);
    let mut intervall = code.intervall;
    while Instant::now() < ende {
        sleep(Duration::from_secs(intervall));
        let a = netz.post_form(
            &e.token,
            &[
                ("grant_type", DEVICE_GRANT),
                ("device_code", code.device_code.offen()),
                ("client_id", client_id),
            ],
        )?;
        if a.status == 200 {
            return tokens(&a.json()?);
        }
        match a.oauth_fehler().as_str() {
            "authorization_pending" => {}
            "slow_down" => intervall += 5,
            "access_denied" => return Err(Fehler::Sonst("Anmeldung abgelehnt".into())),
            "expired_token" => break,
            f => return Err(Fehler::Sonst(format!("Token-Abfrage: HTTP {} {f}", a.status))),
        }
    }
    Err(Fehler::Sonst("Anmeldecode abgelaufen. Bitte erneut anmelden".into()))
}

/// Neues Access-Token. Bei Rotation liefert der Server auch ein neues Refresh-Token.
/// HTTP 400 oder 401 heißt: Anmeldung ungültig (widerrufen, gesperrt, abgelaufen).
pub fn erneuern(netz: &Netz, e: &Endpunkte, client_id: &str, refresh: &Geheim) -> Ergebnis<Tokens> {
    let a = netz.post_form(
        &e.token,
        &[
            ("grant_type", "refresh_token"),
            ("refresh_token", refresh.offen()),
            ("client_id", client_id),
        ],
    )?;
    match a.status {
        200 => tokens(&a.json()?),
        400 | 401 => Err(Fehler::Gesperrt),
        s => Err(Fehler::Sonst(format!("Token-Erneuerung: HTTP {s}"))),
    }
}

/// Widerruft das Refresh-Token am Server (RFC 7009). Stalwart löscht damit die ganze Anmeldung des Geräts.
/// Nennt die Discovery keinen Endpunkt, gilt der von Stalwart dokumentierte Pfad `/auth/revoke`.
pub fn widerrufen(netz: &Netz, e: &Endpunkte, client_id: &str, refresh: &Geheim) -> Ergebnis<()> {
    let url = e.widerruf.clone().unwrap_or_else(|| format!("{}/auth/revoke", netz.basis()));
    let a = netz.post_form(&url, &[("token", refresh.offen()), ("client_id", client_id)])?;
    match a.status {
        200 | 204 => Ok(()),
        s => Err(Fehler::Sonst(format!("Widerruf: HTTP {s}"))),
    }
}

fn tokens(j: &serde_json::Value) -> Ergebnis<Tokens> {
    Ok(Tokens {
        access: Geheim::neu(text(j, "access_token").ok_or_else(|| Fehler::Sonst("access_token fehlt".into()))?),
        refresh: text(j, "refresh_token").map(Geheim::neu),
        konto: text(j, "username"),
    })
}
