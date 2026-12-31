//! JMAP-Client (RFC 8620, RFC 8621) mit Bearer-Token: Ordner, Mails lesen, markieren, verschieben, ablegen, senden.
//! Erneuert das Access-Token bei HTTP 401 genau einmal.
//! Lehnt der Server auch das Refresh-Token ab, gilt das Gerät als gesperrt; jeder weitere Aufruf scheitert sofort.

use std::collections::{HashMap, HashSet};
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

/// Ein Ordner des Kontos (JMAP Mailbox).
#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Ordner {
    pub id: String,
    pub name: String,
    pub parent_id: Option<String>,
    pub role: Option<String>,
    #[serde(default)]
    pub sort_order: u32,
    #[serde(default)]
    pub total_emails: u64,
    #[serde(default)]
    pub unread_emails: u64,
}

/// Wenige Felder je Mail, für die Übersicht eines ganzen Ordners.
#[derive(Debug, Clone, Deserialize)]
#[serde(rename_all = "camelCase")]
pub struct Leicht {
    pub id: String,
    pub blob_id: String,
    pub size: u64,
    #[serde(default)]
    pub keywords: HashMap<String, bool>,
    pub received_at: Option<String>,
    pub sent_at: Option<String>,
}

/// Eine Mail, die per Email/import aus einem Blob entstehen soll.
#[derive(Debug, Clone)]
pub struct Neu {
    pub blob: String,
    pub keywords: Vec<String>,
    /// Empfangsdatum (UTC, RFC 3339). Ohne Angabe setzt der Server die aktuelle Zeit.
    pub empfangen: Option<String>,
}

const LEICHT_FELDER: &[&str] = &["id", "blobId", "size", "keywords", "receivedAt", "sentAt"];

/// Ergebnis von `Verbindung::geaendert`.
#[derive(Debug, Clone)]
pub struct Aenderungen {
    pub stand: String,
    /// IDs der angelegten, geänderten und gelöschten Mails.
    pub ids: HashSet<String>,
    /// Der Server konnte die Änderungen nicht einzeln nennen: alles neu lesen.
    pub alles: bool,
}

const STUECK_GET: usize = 250;
const STUECK_SET: usize = 250;
const MAX_MAILS_JE_ORDNER: usize = 500_000;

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
                z.refresh = Geheim::neu("");
                eprintln!("JMAP: Server lehnt die Anmeldung dieses Geraets ab (gesperrt oder abgemeldet)");
                // Gerät gesperrt: alles Lokale zur Anmeldung löschen (Tokens, Client-ID, Konto, lokales Passwort).
                match ablage::alles_loeschen(self.ablage.as_ref()) {
                    Ok(()) => eprintln!("JMAP: lokale Anmeldedaten geloescht"),
                    Err(e) => eprintln!("Warnung: lokale Anmeldedaten nicht vollstaendig geloescht: {e}"),
                }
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

    /// Die Anmeldung wurde vom Server abgelehnt. Die lokalen Anmeldedaten sind dann schon gelöscht.
    pub fn gesperrt(&self) -> bool {
        self.zustand().gesperrt
    }

    fn mail(&self, aufrufe: Value) -> Ergebnis<Vec<Value>> {
        self.aufruf(&[CORE, MAIL], aufrufe)
    }

    /// Alle Ordner des Kontos und der Stand (`state`) der Mails zum Zeitpunkt der Abfrage.
    pub fn ordner(&self) -> Ergebnis<(Vec<Ordner>, String)> {
        let kid = self.sitzung()?.konto_id;
        let r = self.mail(json!([
            ["Mailbox/get", {"accountId": kid, "ids": null,
                "properties": ["id", "name", "parentId", "role", "sortOrder", "totalEmails", "unreadEmails"]}, "m"],
            ["Email/get", {"accountId": kid, "ids": [], "properties": ["id"]}, "s"],
        ]))?;
        let liste = serde_json::from_value(r[0].get("list").cloned().unwrap_or(Value::Null))
            .map_err(|_| Fehler::Sonst("Mailbox/get: Antwort unlesbar".into()))?;
        Ok((liste, stand(&r[1])?))
    }

    /// IDs aller Mails eines Ordners, älteste zuerst. `zusatz` ist eine weitere JMAP-Filterbedingung (Suche).
    pub fn mail_ids(&self, ordner: &str, zusatz: Option<Value>) -> Ergebnis<Vec<String>> {
        let kid = self.sitzung()?.konto_id;
        let filter = match zusatz {
            Some(z) => json!({"operator": "AND", "conditions": [{"inMailbox": ordner}, z]}),
            None => json!({"inMailbox": ordner}),
        };
        let mut ids: Vec<String> = Vec::new();
        loop {
            let r = self.mail(json!([["Email/query", {"accountId": kid, "filter": filter,
                "sort": [{"property": "receivedAt", "isAscending": true}],
                "position": ids.len(), "calculateTotal": true}, "q"]]))?;
            let seite: Vec<String> = serde_json::from_value(r[0].get("ids").cloned().unwrap_or(Value::Null))
                .map_err(|_| Fehler::Sonst("Email/query: Antwort unlesbar".into()))?;
            let gesamt = r[0].get("total").and_then(|v| v.as_u64()).unwrap_or(0) as usize;
            let leer = seite.is_empty();
            ids.extend(seite);
            if leer || ids.len() >= gesamt {
                return Ok(ids);
            }
            if ids.len() > MAX_MAILS_JE_ORDNER {
                return Err(Fehler::Sonst("Ordner hat zu viele Mails fuer die Bridge".into()));
            }
        }
    }

    fn holen<T: serde::de::DeserializeOwned>(&self, ids: &[String], felder: &[String]) -> Ergebnis<Vec<T>> {
        let kid = self.sitzung()?.konto_id;
        let mut aus = Vec::with_capacity(ids.len());
        for teil in ids.chunks(STUECK_GET) {
            let r = self.mail(json!([["Email/get", {"accountId": kid, "ids": teil, "properties": felder}, "g"]]))?;
            let liste: Vec<T> = serde_json::from_value(r[0].get("list").cloned().unwrap_or(Value::Null))
                .map_err(|_| Fehler::Sonst("Email/get: Antwort unlesbar".into()))?;
            aus.extend(liste);
        }
        Ok(aus)
    }

    /// Wenige Felder je Mail (Markierungen, Größe, Datum). Für ganze Ordner gedacht. Fehlende IDs fehlen im Ergebnis.
    pub fn leicht(&self, ids: &[String]) -> Ergebnis<Vec<Leicht>> {
        let felder: Vec<String> = LEICHT_FELDER.iter().map(|f| (*f).to_owned()).collect();
        self.holen(ids, &felder)
    }

    /// Kopfdaten für ENVELOPE. Fehlende IDs fehlen im Ergebnis.
    pub fn mails(&self, ids: &[String]) -> Ergebnis<Vec<Mail>> {
        let felder: Vec<String> = MAIL_FELDER.iter().map(|f| (*f).to_owned()).collect();
        self.holen(ids, &felder)
    }

    /// Einzelne Kopfzeilen im Rohformat, ohne die ganze Mail zu laden. Je Mail: Liste (Index in `namen`, Rohwert).
    /// `namen` darf nur Zeichen eines Kopfzeilen-Namens enthalten (prüft der Aufrufer).
    pub fn kopfzeilen(&self, ids: &[String], namen: &[String]) -> Ergebnis<HashMap<String, Vec<(usize, String)>>> {
        let mut felder = vec!["id".to_owned()];
        felder.extend(namen.iter().map(|n| format!("header:{n}:asRaw:all")));
        let liste: Vec<Value> = self.holen(ids, &felder)?;
        let mut aus = HashMap::new();
        for m in liste {
            let Some(id) = m.get("id").and_then(|v| v.as_str()) else { continue };
            let mut zeilen = Vec::new();
            for (i, f) in felder.iter().skip(1).enumerate() {
                for w in m.get(f).and_then(|v| v.as_array()).into_iter().flatten() {
                    if let Some(w) = w.as_str() {
                        zeilen.push((i, w.to_owned()));
                    }
                }
            }
            aus.insert(id.to_owned(), zeilen);
        }
        Ok(aus)
    }

    /// Was sich seit `seit` an den Mails des Kontos geändert hat.
    pub fn geaendert(&self, seit: &str) -> Ergebnis<Aenderungen> {
        let kid = self.sitzung()?.konto_id;
        let mut a = Aenderungen { stand: seit.to_owned(), ids: HashSet::new(), alles: false };
        for _ in 0..20 {
            let r = match self.mail(json!([["Email/changes", {"accountId": kid, "sinceState": a.stand,
                "maxChanges": 500}, "c"]]))
            {
                Ok(r) => r,
                Err(Fehler::Abgelehnt(t)) if t.contains("cannotCalculateChanges") => break,
                Err(e) => return Err(e),
            };
            for feld in ["created", "updated", "destroyed"] {
                for id in r[0].get(feld).and_then(|v| v.as_array()).into_iter().flatten() {
                    if let Some(id) = id.as_str() {
                        a.ids.insert(id.to_owned());
                    }
                }
            }
            a.stand = r[0]
                .get("newState")
                .and_then(|v| v.as_str())
                .ok_or_else(|| Fehler::Sonst("Email/changes: newState fehlt".into()))?
                .to_owned();
            if r[0].get("hasMoreChanges").and_then(|v| v.as_bool()) != Some(true) {
                return Ok(a);
            }
        }
        // Zu viele Änderungen oder der Server kann sie nicht berechnen: alles neu lesen.
        let r = self.mail(json!([["Email/get", {"accountId": kid, "ids": [], "properties": ["id"]}, "s"]]))?;
        a.stand = stand(&r[0])?;
        a.alles = true;
        Ok(a)
    }

    /// Email/set update. `aenderungen`: Mail-ID auf JMAP-Patch. Gibt die IDs zurück, die der Server nicht ändern konnte.
    pub fn aktualisieren(&self, aenderungen: &[(String, Value)]) -> Ergebnis<Vec<String>> {
        let kid = self.sitzung()?.konto_id;
        let mut nicht = Vec::new();
        for teil in aenderungen.chunks(STUECK_SET) {
            let update: serde_json::Map<String, Value> = teil.iter().cloned().collect();
            let r = self.mail(json!([["Email/set", {"accountId": kid, "update": update}, "u"]]))?;
            if let Some(n) = r[0].get("notUpdated").and_then(|v| v.as_object()) {
                nicht.extend(n.keys().cloned());
            }
        }
        Ok(nicht)
    }

    /// Löscht Mails endgültig. Gibt die IDs zurück, die der Server nicht löschen konnte.
    pub fn zerstoeren(&self, ids: &[String]) -> Ergebnis<Vec<String>> {
        let kid = self.sitzung()?.konto_id;
        let mut nicht = Vec::new();
        for teil in ids.chunks(STUECK_SET) {
            let r = self.mail(json!([["Email/set", {"accountId": kid, "destroy": teil}, "d"]]))?;
            if let Some(n) = r[0].get("notDestroyed").and_then(|v| v.as_object()) {
                // Schon weg ist kein Fehler.
                nicht.extend(n.iter().filter(|(_, v)| v.get("type").and_then(|t| t.as_str()) != Some("notFound")).map(|(k, _)| k.clone()));
            }
        }
        Ok(nicht)
    }

    /// In welchen Ordnern liegt welche Mail.
    pub fn ordner_der_mails(&self, ids: &[String]) -> Ergebnis<HashMap<String, Vec<String>>> {
        let liste: Vec<Value> = self.holen(ids, &["id".to_owned(), "mailboxIds".to_owned()])?;
        Ok(liste
            .iter()
            .filter_map(|m| {
                let id = m.get("id")?.as_str()?.to_owned();
                let o = m.get("mailboxIds")?.as_object()?.keys().cloned().collect();
                Some((id, o))
            })
            .collect())
    }

    /// Lädt Rohdaten hoch und gibt die Blob-ID zurück.
    pub fn hochladen(&self, roh: &[u8]) -> Ergebnis<String> {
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
        a.json()?
            .get("blobId")
            .and_then(|v| v.as_str())
            .map(str::to_owned)
            .ok_or_else(|| Fehler::Sonst("Upload: blobId fehlt".into()))
    }

    /// Legt aus einem Blob eine Mail im Ordner an (Email/import). Gibt die Mail-ID zurück.
    pub fn importieren(&self, blob: &str, ordner: &str, keywords: &[String], empfangen: Option<&str>) -> Ergebnis<String> {
        let neu = Neu { blob: blob.to_owned(), keywords: keywords.to_vec(), empfangen: empfangen.map(str::to_owned) };
        self.importieren_viele(ordner, &[neu])?
            .pop()
            .flatten()
            .ok_or_else(|| Fehler::Abgelehnt("Email/import abgelehnt".into()))
    }

    /// Wie `importieren` für mehrere Mails. Je Eingabe die neue Mail-ID oder `None`, wenn der Server ablehnt.
    pub fn importieren_viele(&self, ordner: &str, mails: &[Neu]) -> Ergebnis<Vec<Option<String>>> {
        let kid = self.sitzung()?.konto_id;
        let mut aus = Vec::with_capacity(mails.len());
        for teil in mails.chunks(50) {
            let mut emails = serde_json::Map::new();
            for (i, m) in teil.iter().enumerate() {
                let kw: serde_json::Map<String, Value> = m.keywords.iter().map(|k| (k.clone(), Value::Bool(true))).collect();
                let mut mail = json!({"blobId": m.blob, "mailboxIds": {ordner: true}, "keywords": kw});
                if let Some(e) = &m.empfangen {
                    mail["receivedAt"] = Value::String(e.clone());
                }
                emails.insert(format!("e{i}"), mail);
            }
            let r = self.mail(json!([["Email/import", {"accountId": kid, "emails": emails}, "e"]]))?;
            for i in 0..teil.len() {
                let id = r[0].pointer(&format!("/created/e{i}/id")).and_then(|v| v.as_str()).map(str::to_owned);
                if id.is_none() {
                    eprintln!("JMAP: Email/import abgelehnt: {}", nicht_erstellt(&r[0], &format!("e{i}")));
                }
                aus.push(id);
            }
        }
        Ok(aus)
    }

    /// Legt einen Ordner an und gibt seine ID zurück.
    pub fn ordner_anlegen(&self, name: &str, eltern: Option<&str>) -> Ergebnis<String> {
        let kid = self.sitzung()?.konto_id;
        let r = self.mail(json!([["Mailbox/set", {"accountId": kid, "create": {"o1": {
            "name": name, "parentId": eltern, "isSubscribed": true}}}, "o"]]))?;
        r[0].pointer("/created/o1/id")
            .and_then(|v| v.as_str())
            .map(str::to_owned)
            .ok_or_else(|| Fehler::Abgelehnt(format!("Ordner anlegen abgelehnt: {}", nicht_erstellt(&r[0], "o1"))))
    }

    /// Benennt einen Ordner um oder hängt ihn um.
    pub fn ordner_aendern(&self, id: &str, name: &str, eltern: Option<&str>) -> Ergebnis<()> {
        let kid = self.sitzung()?.konto_id;
        let r = self.mail(json!([["Mailbox/set", {"accountId": kid, "update": {id: {
            "name": name, "parentId": eltern}}}, "o"]]))?;
        match r[0].pointer(&format!("/notUpdated/{}/type", zeiger(id))).and_then(|v| v.as_str()) {
            Some(t) => Err(Fehler::Abgelehnt(format!("Ordner aendern abgelehnt: {t}"))),
            None => Ok(()),
        }
    }

    /// Löscht einen Ordner samt seinen Mails (so verlangt es IMAP DELETE).
    pub fn ordner_loeschen(&self, id: &str) -> Ergebnis<()> {
        let kid = self.sitzung()?.konto_id;
        let r = self.mail(json!([["Mailbox/set", {"accountId": kid, "destroy": [id],
            "onDestroyRemoveEmails": true}, "o"]]))?;
        match r[0].pointer(&format!("/notDestroyed/{}/type", zeiger(id))).and_then(|v| v.as_str()) {
            Some(t) => Err(Fehler::Abgelehnt(format!("Ordner loeschen abgelehnt: {t}"))),
            None => Ok(()),
        }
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
        match a.status {
            200 => Ok(a.inhalt),
            404 => Err(Fehler::Abgelehnt("Download: Mail nicht mehr vorhanden".into())),
            s => Err(Fehler::Sonst(format!("Download: HTTP {s}"))),
        }
    }

    /// Sendet eine fertige Mail (RFC 5322) mit Umschlag. Ablage im Ordner "Gesendet".
    /// Der Absender muss zu einer Identität des Kontos passen.
    /// Liegt in "Gesendet" schon eine Mail mit derselben Message-ID (das Mail-Programm hat sie vorher per IMAP
    /// abgelegt), wird diese gesendet und nichts doppelt abgelegt.
    pub fn senden(&self, von: &str, an: &[String], roh: &[u8], message_id: Option<&str>) -> Ergebnis<()> {
        let kid = self.sitzung()?.konto_id;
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
        let vorhanden = match message_id {
            Some(m) => self.mit_message_id(&gesendet, m)?,
            None => None,
        };
        let mail_id = match vorhanden {
            Some(id) => id,
            None => {
                let blob = self.hochladen(roh)?;
                self.importieren(&blob, &gesendet, &["$seen".to_owned()], None)?
            }
        };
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

    /// Eine der 50 neuesten Mails im Ordner mit genau dieser Message-ID (ohne spitze Klammern), falls vorhanden.
    /// Senden und Ablegen in "Gesendet" liegen Sekunden auseinander, deshalb genügen die neuesten Mails.
    /// Der JMAP-Filter `header` findet bei Stalwart v1.2.3 keine Message-ID (geprüft), darum der Vergleich hier.
    pub fn mit_message_id(&self, ordner: &str, message_id: &str) -> Ergebnis<Option<String>> {
        let kid = self.sitzung()?.konto_id;
        let r = self.mail(json!([
            ["Email/query", {"accountId": kid, "filter": {"inMailbox": ordner},
                "sort": [{"property": "receivedAt", "isAscending": false}], "limit": 50}, "q"],
            ["Email/get", {"accountId": kid, "#ids": {"resultOf": "q", "name": "Email/query", "path": "/ids"},
                "properties": ["id", "messageId"]}, "g"],
        ]))?;
        Ok(r[1].get("list").and_then(|l| l.as_array()).into_iter().flatten().find_map(|m| {
            let passt = m.get("messageId")?.as_array()?.iter().any(|i| i.as_str() == Some(message_id));
            if passt { m.get("id")?.as_str().map(str::to_owned) } else { None }
        }))
    }
}

fn stand(antwort: &Value) -> Ergebnis<String> {
    antwort
        .get("state")
        .and_then(|v| v.as_str())
        .map(str::to_owned)
        .ok_or_else(|| Fehler::Sonst("JMAP: state fehlt".into()))
}

/// Maskiert eine ID für einen JSON-Zeiger (RFC 6901).
fn zeiger(id: &str) -> String {
    id.replace('~', "~0").replace('/', "~1")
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
    fn zeiger_maskiert() {
        assert_eq!(zeiger("a/b~c"), "a~1b~0c");
    }

    #[test]
    fn ordner_und_leicht_aus_json() {
        let o: Ordner = serde_json::from_value(json!({"id": "a", "name": "Inbox", "parentId": null, "role": "inbox",
            "totalEmails": 3, "unreadEmails": 1})).unwrap();
        assert_eq!((o.role.as_deref(), o.total_emails, o.unread_emails), (Some("inbox"), 3, 1));
        let l: Leicht = serde_json::from_value(json!({"id": "m", "blobId": "b", "size": 7,
            "receivedAt": "2026-12-08T12:00:00Z", "sentAt": null})).unwrap();
        assert!(l.keywords.is_empty() && l.sent_at.is_none());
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
