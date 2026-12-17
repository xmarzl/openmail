//! JMAP-Client (RFC 8620, RFC 8621) mit Bearer-Token. Erneuert das Access-Token bei HTTP 401 genau einmal.
//! Lehnt der Server auch das Refresh-Token ab, gilt das Gerät als gesperrt; jeder weitere Aufruf scheitert sofort.

use std::collections::HashMap;
use std::sync::{Arc, Mutex};

use serde::Deserialize;
use serde_json::{Value, json};

use crate::ablage::{self, Ablage};
use crate::netz::{GRENZE_MAIL, Netz};
use crate::oauth::{self, Endpunkte};
use crate::{Ergebnis, Fehler, Geheim};

const CORE: &str = "urn:ietf:params:jmap:core";
const MAIL: &str = "urn:ietf:params:jmap:mail";
const SUBMISSION: &str = "urn:ietf:params:jmap:submission";

#[derive(Clone)]
struct Sitzung {
    api_url: String,
    download_url: String,
    upload_url: String,
    konto_id: String,
}

struct Zustand {
    access: Option<Geheim>,
    refresh: Geheim,
    gesperrt: bool,
    sitzung: Option<Sitzung>,
}

pub struct Verbindung {
    netz: Netz,
    endpunkte: Endpunkte,
    client_id: String,
    ablage: Arc<dyn Ablage>,
    zustand: Mutex<Zustand>,
}

#[derive(Debug, Clone, Deserialize)]
pub struct Adresse {
    pub name: Option<String>,
    pub email: Option<String>,
}

/// Kopfdaten einer Mail, so wie IMAP sie für ENVELOPE, FLAGS und RFC822.SIZE braucht.
#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Mail {
    pub id: String,
    pub blob_id: String,
    pub size: u64,
    #[serde(default)]
    pub keywords: HashMap<String, bool>,
    pub subject: Option<String>,
    pub from: Option<Vec<Adresse>>,
    pub sender: Option<Vec<Adresse>>,
    pub reply_to: Option<Vec<Adresse>>,
    pub to: Option<Vec<Adresse>>,
    pub cc: Option<Vec<Adresse>>,
    pub bcc: Option<Vec<Adresse>>,
    pub message_id: Option<Vec<String>>,
    pub in_reply_to: Option<Vec<String>>,
    #[serde(rename = "header:Date:asRaw")]
    pub datum: Option<String>,
}

const MAIL_FELDER: &[&str] = &[
    "id",
    "blobId",
    "size",
    "keywords",
    "subject",
    "from",
    "sender",
    "replyTo",
    "to",
    "cc",
    "bcc",
    "messageId",
    "inReplyTo",
    "header:Date:asRaw",
];

impl Verbindung {
    pub fn neu(netz: Netz, client_id: &str, refresh: Geheim, ablage: Arc<dyn Ablage>) -> Ergebnis<Self> {
        let endpunkte = oauth::endpunkte(&netz)?;
        Ok(Self {
            netz,
            endpunkte,
            client_id: client_id.to_owned(),
            ablage,
            zustand: Mutex::new(Zustand { access: None, refresh, gesperrt: false, sitzung: None }),
        })
    }

    fn zustand(&self) -> std::sync::MutexGuard<'_, Zustand> {
        self.zustand.lock().unwrap_or_else(|e| e.into_inner())
    }

    /// Erneuert das Access-Token, falls `alt` noch das aktuelle ist. Hält dabei die Sperre:
    /// ein ersetztes Refresh-Token zweimal zu senden, löscht am Server die ganze Anmeldung.
    fn token(&self, alt: Option<&Geheim>) -> Ergebnis<Geheim> {
        let mut z = self.zustand();
        if z.gesperrt {
            return Err(Fehler::Gesperrt);
        }
        if let Some(a) = &z.access
            && Some(a) != alt
        {
            return Ok(a.clone());
        }
        match oauth::erneuern(&self.netz, &self.endpunkte, &self.client_id, &z.refresh) {
            Ok(t) => {
                if let Some(r) = t.refresh {
                    if let Err(e) = self.ablage.schreiben(ablage::REFRESH_TOKEN, r.offen()) {
                        eprintln!("Warnung: neues Refresh-Token nicht gespeichert: {e}");
                    }
                    z.refresh = r;
                }
                z.access = Some(t.access.clone());
                Ok(t.access)
            }
            Err(Fehler::Gesperrt) => {
                z.gesperrt = true;
                z.access = None;
                eprintln!("JMAP: Server lehnt die Anmeldung dieses Geraets ab (gesperrt oder abgemeldet)");
                Err(Fehler::Gesperrt)
            }
            Err(e) => Err(e),
        }
    }

    /// Führt eine Anfrage mit Bearer-Token aus. Bei 401: Token erneuern und genau einmal wiederholen.
    fn mit_token<T>(&self, mut f: impl FnMut(&str) -> Ergebnis<(u16, T)>) -> Ergebnis<T> {
        let mut token = self.token(None)?;
        let mut erneuert = false;
        loop {
            let (status, wert) = f(token.offen())?;
            if status != 401 {
                return Ok(wert);
            }
            if erneuert {
                return Err(Fehler::Gesperrt);
            }
            token = self.token(Some(&token))?;
            erneuert = true;
        }
    }

    fn sitzung(&self) -> Ergebnis<Sitzung> {
        if let Some(s) = &self.zustand().sitzung {
            return Ok(s.clone());
        }
        let url = format!("{}/.well-known/jmap", self.netz.basis());
        let j = self.mit_token(|t| {
            let a = self.netz.get_folgen(&url, Some(t), 1024 * 1024)?;
            Ok((a.status, a))
        })?;
        if j.status != 200 {
            return Err(Fehler::Sonst(format!("JMAP-Sitzung: HTTP {}", j.status)));
        }
        let j = j.json()?;
        let feld = |n: &str| {
            j.get(n)
                .and_then(|v| v.as_str())
                .map(str::to_owned)
                .ok_or_else(|| Fehler::Sonst(format!("JMAP-Sitzung: {n} fehlt")))
        };
        let s = Sitzung {
            api_url: feld("apiUrl")?,
            download_url: feld("downloadUrl")?,
            upload_url: feld("uploadUrl")?,
            konto_id: j
                .pointer("/primaryAccounts/urn:ietf:params:jmap:mail")
                .and_then(|v| v.as_str())
                .map(str::to_owned)
                .ok_or_else(|| Fehler::Sonst("JMAP-Sitzung: kein Mail-Konto".into()))?,
        };
        for u in [&s.api_url, &s.download_url, &s.upload_url] {
            self.netz.pruefen(u)?;
        }
        self.zustand().sitzung = Some(s.clone());
        Ok(s)
    }

    /// Prüft, ob Anmeldung und Sitzung funktionieren.
    pub fn pruefen(&self) -> Ergebnis<()> {
        self.sitzung().map(|_| ())
    }

    /// Ein JMAP-Request. Gibt die Argumente je Methodenantwort zurück; Methodenfehler werden zu `Fehler`.
    pub fn aufruf(&self, using: &[&str], aufrufe: Value) -> Ergebnis<Vec<Value>> {
        let s = self.sitzung()?;
        let anfrage = json!({"using": using, "methodCalls": aufrufe});
        let a = self.mit_token(|t| {
            let a = self.netz.post_json(&s.api_url, Some(t), &anfrage)?;
            Ok((a.status, a))
        })?;
        if a.status != 200 {
            return Err(Fehler::Sonst(format!("JMAP: HTTP {}", a.status)));
        }
        let j = a.json()?;
        let antworten = j
            .get("methodResponses")
            .and_then(|v| v.as_array())
            .ok_or_else(|| Fehler::Sonst("JMAP: methodResponses fehlt".into()))?;
        antworten
            .iter()
            .map(|r| match (r.get(0).and_then(|n| n.as_str()), r.get(1)) {
                (Some("error"), Some(args)) => Err(Fehler::Abgelehnt(format!(
                    "JMAP-Fehler: {} {}",
                    args.get("type").and_then(|t| t.as_str()).unwrap_or("unbekannt"),
                    args.get("description").and_then(|t| t.as_str()).unwrap_or("")
                ))),
                (Some(_), Some(args)) => Ok(args.clone()),
                _ => Err(Fehler::Sonst("JMAP: Antwort unlesbar".into())),
            })
            .collect()
    }

    /// Alle Mails des Posteingangs, älteste zuerst.
    pub fn posteingang(&self) -> Ergebnis<Vec<Mail>> {
        let kid = self.sitzung()?.konto_id;
        // Die Postfach-ID kommt in einem eigenen Request: ein Rückverweis im Filter ist in JMAP nicht vorgesehen.
        let r =self.aufruf(&[CORE, MAIL], json!([["Mailbox/query", {"accountId": kid, "filter": {"role": "inbox"}}, "m"]]))?;
        let inbox = r[0]
            .pointer("/ids/0")
            .and_then(|v| v.as_str())
            .ok_or_else(|| Fehler::Sonst("Posteingang nicht gefunden".into()))?
            .to_owned();
        let r = self.aufruf(
            &[CORE, MAIL],
            json!([
                ["Email/query", {"accountId": kid, "filter": {"inMailbox": inbox},
                    "sort": [{"property": "receivedAt", "isAscending": true}]}, "q"],
                ["Email/get", {"accountId": kid,
                    "#ids": {"resultOf": "q", "name": "Email/query", "path": "/ids"},
                    "properties": MAIL_FELDER}, "g"],
            ]),
        )?;
        serde_json::from_value(r[1].get("list").cloned().unwrap_or(Value::Null))
            .map_err(|_| Fehler::Sonst("Email/get: Antwort unlesbar".into()))
    }

    /// Die Mail im Rohformat (RFC 5322) über die Download-Adresse der Sitzung.
    pub fn roh(&self, blob_id: &str) -> Ergebnis<Vec<u8>> {
        let s = self.sitzung()?;
        let url = s
            .download_url
            .replace("{accountId}", &prozent(&s.konto_id))
            .replace("{blobId}", &prozent(blob_id))
            .replace("{name}", "mail.eml")
            .replace("{type}", &prozent("message/rfc822"));
        let a = self.mit_token(|t| {
            let a = self.netz.get(&url, Some(t), GRENZE_MAIL)?;
            Ok((a.status, a))
        })?;
        if a.status != 200 {
            return Err(Fehler::Sonst(format!("Download: HTTP {}", a.status)));
        }
        Ok(a.inhalt)
    }

    /// Sendet eine fertige Mail (RFC 5322) mit Umschlag. Ablage im Ordner "Gesendet".
    /// Der Absender muss zu einer Identität des Kontos passen.
    pub fn senden(&self, von: &str, an: &[String], roh: &[u8]) -> Ergebnis<()> {
        let s = self.sitzung()?;
        let url = s.upload_url.replace("{accountId}", &prozent(&s.konto_id));
        let a = self.mit_token(|t| {
            let a = self.netz.post_roh(&url, t, "message/rfc822", roh)?;
            Ok((a.status, a))
        })?;
        if a.status == 413 {
            return Err(Fehler::Abgelehnt("Upload: Mail zu gross fuer den Server".into()));
        }
        if a.status != 200 && a.status != 201 {
            return Err(Fehler::Sonst(format!("Upload: HTTP {}", a.status)));
        }
        let blob = a
            .json()?
            .get("blobId")
            .and_then(|v| v.as_str())
            .map(str::to_owned)
            .ok_or_else(|| Fehler::Sonst("Upload: blobId fehlt".into()))?;
        let kid = s.konto_id;
        let r = self.aufruf(
            &[CORE, MAIL, SUBMISSION],
            json!([
                ["Identity/get", {"accountId": kid}, "i"],
                ["Mailbox/query", {"accountId": kid, "filter": {"role": "sent"}}, "m"],
            ]),
        )?;
        let identitaet = r[0]
            .get("list")
            .and_then(|l| l.as_array())
            .and_then(|l| {
                l.iter().find(|i| {
                    i.get("email").and_then(|e| e.as_str()).is_some_and(|e| e.eq_ignore_ascii_case(von))
                })
            })
            .and_then(|i| i.get("id"))
            .and_then(|v| v.as_str())
            .ok_or_else(|| Fehler::Abgelehnt("Absender passt zu keiner Identitaet des Kontos".into()))?
            .to_owned();
        let gesendet = r[1]
            .pointer("/ids/0")
            .and_then(|v| v.as_str())
            .ok_or_else(|| Fehler::Sonst("Ordner Gesendet nicht gefunden".into()))?
            .to_owned();
        let r = self.aufruf(
            &[CORE, MAIL],
            json!([["Email/import", {"accountId": kid, "emails": {"e1": {
                "blobId": blob, "mailboxIds": {gesendet: true}, "keywords": {"$seen": true}}}}, "e"]]),
        )?;
        let mail_id = r[0]
            .pointer("/created/e1/id")
            .and_then(|v| v.as_str())
            .ok_or_else(|| Fehler::Abgelehnt(format!("Email/import abgelehnt: {}", nicht_erstellt(&r[0], "e1"))))?
            .to_owned();
        let empfaenger: Vec<Value> = an.iter().map(|e| json!({"email": e})).collect();
        let r = self.aufruf(
            &[CORE, MAIL, SUBMISSION],
            json!([["EmailSubmission/set", {"accountId": kid, "create": {"s1": {
                "emailId": mail_id, "identityId": identitaet,
                "envelope": {"mailFrom": {"email": von}, "rcptTo": empfaenger}}}}, "s"]]),
        )?;
        if r[0].pointer("/created/s1").is_none() {
            return Err(Fehler::Abgelehnt(format!(
                "Senden abgelehnt: {}",
                nicht_erstellt(&r[0], "s1")
            )));
        }
        Ok(())
    }
}

/// Fehlertyp aus `notCreated` einer /set- oder /import-Antwort.
fn nicht_erstellt(antwort: &Value, id: &str) -> String {
    antwort
        .pointer(&format!("/notCreated/{id}/type"))
        .and_then(|v| v.as_str())
        .unwrap_or("unbekannt")
        .to_owned()
}

/// Prozentkodierung für Teile einer URI-Vorlage (RFC 6570, nur nicht reservierte Zeichen bleiben).
fn prozent(s: &str) -> String {
    let mut aus = String::new();
    for b in s.bytes() {
        if b.is_ascii_alphanumeric() || b"-._~".contains(&b) {
            aus.push(b as char);
        } else {
            aus.push_str(&format!("%{b:02X}"));
        }
    }
    aus
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn prozent_kodiert_schraegstrich() {
        assert_eq!(prozent("message/rfc822"), "message%2Frfc822");
        assert_eq!(prozent("Ab-1_2.x~"), "Ab-1_2.x~");
    }

    #[test]
    fn mail_aus_json() {
        let m: Mail = serde_json::from_value(json!({
            "id": "a", "blobId": "b", "size": 12, "keywords": {"$seen": true},
            "subject": "Hallo", "from": [{"name": "Bob", "email": "bob@example.test"}],
            "header:Date:asRaw": "Tue, 8 Dec 2026 12:00:00 +0000"
        }))
        .unwrap();
        assert_eq!(m.subject.as_deref(), Some("Hallo"));
        assert_eq!(m.datum.as_deref(), Some("Tue, 8 Dec 2026 12:00:00 +0000"));
        assert!(m.keywords["$seen"]);
        assert!(m.to.is_none());
    }
}
