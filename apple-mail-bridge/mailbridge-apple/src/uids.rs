//! Dauerhafte Zuordnung JMAP-ID zu IMAP-UID je Ordner, mit UIDVALIDITY und UIDNEXT.
//! Liegt als Datei im Datenordner. Darin stehen nur IDs und Zahlen: keine Tokens, kein Passwort, kein Mailinhalt.
//! UIDs werden nie neu vergeben. Fehlt die Datei oder ist sie unlesbar, beginnt jeder Ordner mit neuer UIDVALIDITY;
//! Mail-Programme laden dann einmal neu.

use std::collections::HashMap;
use std::path::PathBuf;
use std::sync::Mutex;
use std::time::{SystemTime, UNIX_EPOCH};

use serde::{Deserialize, Serialize};

use crate::melde;

#[derive(Serialize, Deserialize, Default, Clone)]
struct OrdnerUids {
    uidvalidity: u32,
    uidnext: u32,
    uids: HashMap<String, u32>,
}

#[derive(Serialize, Deserialize, Default)]
struct Inhalt {
    version: u32,
    ordner: HashMap<String, OrdnerUids>,
}

pub struct Uids {
    pfad: Option<PathBuf>,
    inhalt: Mutex<Inhalt>,
}

/// Stand eines Ordners nach dem Abgleich. `mails` ist nach UID aufsteigend sortiert.
pub struct Abgleich {
    pub uidvalidity: u32,
    pub uidnext: u32,
    pub mails: Vec<(u32, String)>,
}

impl Uids {
    /// Ohne Pfad lebt die Zuordnung nur im Arbeitsspeicher (Unit-Tests).
    pub fn laden(pfad: Option<PathBuf>) -> Self {
        let inhalt = pfad
            .as_ref()
            .and_then(|p| std::fs::read(p).ok())
            .and_then(|roh| serde_json::from_slice::<Inhalt>(&roh).ok())
            .filter(|i| i.version == 1)
            .unwrap_or_default();
        Self { pfad, inhalt: Mutex::new(inhalt) }
    }

    fn sperre(&self) -> std::sync::MutexGuard<'_, Inhalt> {
        self.inhalt.lock().unwrap_or_else(|e| e.into_inner())
    }

    fn neu() -> OrdnerUids {
        let sek = SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(1);
        OrdnerUids { uidvalidity: (sek as u32).max(1), uidnext: 1, uids: HashMap::new() }
    }

    /// Gleicht einen Ordner mit der vollständigen Liste seiner Mail-IDs ab (Reihenfolge: älteste zuerst).
    /// Neue IDs bekommen die nächsten UIDs, verschwundene IDs werden vergessen.
    pub fn abgleichen(&self, ordner: &str, ids: &[String]) -> Abgleich {
        let mut i = self.sperre();
        let o = i.ordner.entry(ordner.to_owned()).or_insert_with(Self::neu);
        let vorher = (o.uids.len(), o.uidnext);
        let mut neu: HashMap<String, u32> = HashMap::with_capacity(ids.len());
        for id in ids {
            let uid = match o.uids.get(id) {
                Some(u) => *u,
                None => match neu.get(id) {
                    Some(u) => *u,
                    None => {
                        let u = o.uidnext;
                        o.uidnext = o.uidnext.saturating_add(1);
                        u
                    }
                },
            };
            neu.insert(id.clone(), uid);
        }
        let geaendert = vorher != (neu.len(), o.uidnext) || neu.keys().any(|k| !o.uids.contains_key(k));
        o.uids = neu;
        let mut mails: Vec<(u32, String)> = o.uids.iter().map(|(id, uid)| (*uid, id.clone())).collect();
        mails.sort_unstable();
        let a = Abgleich { uidvalidity: o.uidvalidity, uidnext: o.uidnext, mails };
        if geaendert {
            self.speichern(&i);
        }
        a
    }

    /// Vergibt UIDs für einzelne neue Mails eines Ordners (nach COPY, MOVE, APPEND), ohne andere zu vergessen.
    /// Gibt UIDVALIDITY und die UIDs in der Reihenfolge von `ids` zurück.
    pub fn vergeben(&self, ordner: &str, ids: &[String]) -> (u32, Vec<u32>) {
        let mut i = self.sperre();
        let o = i.ordner.entry(ordner.to_owned()).or_insert_with(Self::neu);
        let uids = ids
            .iter()
            .map(|id| {
                if let Some(u) = o.uids.get(id) {
                    return *u;
                }
                let u = o.uidnext;
                o.uidnext = o.uidnext.saturating_add(1);
                o.uids.insert(id.clone(), u);
                u
            })
            .collect();
        let uv = o.uidvalidity;
        self.speichern(&i);
        (uv, uids)
    }

    /// UIDVALIDITY und UIDNEXT eines Ordners. Legt den Ordner an, falls er noch unbekannt ist.
    pub fn stand(&self, ordner: &str) -> (u32, u32) {
        let mut i = self.sperre();
        if let Some(o) = i.ordner.get(ordner) {
            return (o.uidvalidity, o.uidnext);
        }
        let o = Self::neu();
        let s = (o.uidvalidity, o.uidnext);
        i.ordner.insert(ordner.to_owned(), o);
        self.speichern(&i);
        s
    }

    pub fn ordner_vergessen(&self, ordner: &str) {
        let mut i = self.sperre();
        if i.ordner.remove(ordner).is_some() {
            self.speichern(&i);
        }
    }

    /// Löscht die ganze Zuordnung samt Datei (Abmelden, Gerätesperre, neue Anmeldung).
    pub fn alles_vergessen(&self) {
        let mut i = self.sperre();
        i.ordner.clear();
        if let Some(p) = &self.pfad {
            let _ = std::fs::remove_file(p);
        }
    }

    fn speichern(&self, i: &Inhalt) {
        let Some(pfad) = &self.pfad else { return };
        let daten = Inhalt { version: 1, ordner: i.ordner.clone() };
        let ergebnis = serde_json::to_vec(&daten).map_err(std::io::Error::other).and_then(|roh| {
            let tmp = pfad.with_extension("json.neu");
            crate::system::privat_schreiben(&tmp, &roh)?;
            std::fs::rename(&tmp, pfad)
        });
        if let Err(e) = ergebnis {
            melde!("Warnung: UID-Zuordnung nicht gespeichert: {e}");
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn ids(s: &str) -> Vec<String> {
        s.split_whitespace().map(str::to_owned).collect()
    }

    #[test]
    fn uids_bleiben_und_werden_nie_neu_vergeben() {
        let u = Uids::laden(None);
        let a = u.abgleichen("o", &ids("a b c"));
        assert_eq!(a.mails, vec![(1, "a".into()), (2, "b".into()), (3, "c".into())]);
        assert_eq!(a.uidnext, 4);
        // b verschwindet, d kommt dazu: d bekommt 4, nicht die frei gewordene 2.
        let b = u.abgleichen("o", &ids("a c d"));
        assert_eq!(b.mails, vec![(1, "a".into()), (3, "c".into()), (4, "d".into())]);
        assert_eq!((b.uidvalidity, b.uidnext), (a.uidvalidity, 5));
        // b kommt zurück: neue UID.
        assert_eq!(u.abgleichen("o", &ids("a b c d")).mails[3], (5, "b".into()));
        // Anderer Ordner zählt für sich.
        assert_eq!(u.abgleichen("p", &ids("a")).mails, vec![(1, "a".into())]);
    }

    #[test]
    fn vergeben_ohne_abgleich() {
        let u = Uids::laden(None);
        let (uv, neu) = u.vergeben("o", &ids("x y"));
        assert_eq!(neu, vec![1, 2]);
        assert_eq!(u.vergeben("o", &ids("y z")), (uv, vec![2, 3]));
        assert_eq!(u.stand("o"), (uv, 4));
        let a = u.abgleichen("o", &ids("w x y z"));
        assert_eq!(a.mails, vec![(1, "x".into()), (2, "y".into()), (3, "z".into()), (4, "w".into())]);
    }

    #[test]
    fn datei_bleibt_ueber_neustart_und_enthaelt_nur_ids() {
        let ordner = std::env::temp_dir().join(format!("mailbridge-uids-{}", std::process::id()));
        std::fs::create_dir_all(&ordner).unwrap();
        let pfad = ordner.join("uids.json");
        let u = Uids::laden(Some(pfad.clone()));
        let a = u.abgleichen("ordner1", &ids("m1 m2"));
        drop(u);
        let text = std::fs::read_to_string(&pfad).unwrap();
        assert_eq!(text.matches("m1").count(), 1);
        let v = Uids::laden(Some(pfad.clone()));
        let b = v.abgleichen("ordner1", &ids("m1 m2 m3"));
        assert_eq!(b.uidvalidity, a.uidvalidity);
        assert_eq!(b.mails, vec![(1, "m1".into()), (2, "m2".into()), (3, "m3".into())]);
        v.alles_vergessen();
        assert!(!pfad.exists());
        // Unlesbare Datei: Neubeginn statt Absturz.
        std::fs::write(&pfad, b"{kaputt").unwrap();
        assert_eq!(Uids::laden(Some(pfad.clone())).abgleichen("ordner1", &ids("m9")).mails, vec![(1, "m9".into())]);
        std::fs::remove_dir_all(&ordner).unwrap();
    }
}
