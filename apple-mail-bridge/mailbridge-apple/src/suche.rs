//! IMAP SEARCH: Markierungen, Nummern, Größe und Datum wertet die Bridge selbst aus.
//! Textsuche (FROM, SUBJECT, BODY, ...) fragt den Server per JMAP Email/query.

use std::collections::HashSet;

use imap_codec::imap_types::search::SearchKey;
use kern::jmap::Verbindung;
use kern::{Ergebnis, Fehler};
use serde_json::{Value, json};

use crate::imap::{Eintrag, nummern, uid_stellen};

fn hat(e: &Eintrag, keyword: &str) -> bool {
    e.m.keywords.get(keyword).copied().unwrap_or(false)
}

fn tag(zeit: &Option<String>) -> &str {
    zeit.as_deref().and_then(|z| z.get(..10)).unwrap_or("")
}

fn text(b: &[u8]) -> Ergebnis<String> {
    String::from_utf8(b.to_vec()).map_err(|_| Fehler::Abgelehnt("Suchtext ist kein UTF-8".into()))
}

/// Je Mail der Auswahl: passt sie auf den Suchschlüssel.
pub fn auswerten(konto: &Verbindung, ordner: &str, mails: &[Eintrag], s: &SearchKey, tiefe: usize) -> Ergebnis<Vec<bool>> {
    if tiefe > 20 {
        return Err(Fehler::Abgelehnt("Suche zu tief verschachtelt".into()));
    }
    let je = |f: &dyn Fn(&Eintrag) -> bool| -> Ergebnis<Vec<bool>> { Ok(mails.iter().map(f).collect()) };
    let server = |filter: Value| -> Ergebnis<Vec<bool>> {
        let treffer: HashSet<String> = konto.mail_ids(ordner, Some(filter))?.into_iter().collect();
        Ok(mails.iter().map(|e| treffer.contains(&e.m.id)).collect())
    };
    let stellen = |idx: Vec<usize>| -> Ergebnis<Vec<bool>> {
        let mut aus = vec![false; mails.len()];
        for i in idx {
            aus[i] = true;
        }
        Ok(aus)
    };
    match s {
        SearchKey::And(liste) => {
            let mut aus = vec![true; mails.len()];
            for k in liste.as_ref() {
                let r = auswerten(konto, ordner, mails, k, tiefe + 1)?;
                aus.iter_mut().zip(r).for_each(|(a, b)| *a &= b);
            }
            Ok(aus)
        }
        SearchKey::Or(a, b) => {
            let mut aus = auswerten(konto, ordner, mails, a, tiefe + 1)?;
            let r = auswerten(konto, ordner, mails, b, tiefe + 1)?;
            aus.iter_mut().zip(r).for_each(|(a, b)| *a |= b);
            Ok(aus)
        }
        SearchKey::Not(a) => Ok(auswerten(konto, ordner, mails, a, tiefe + 1)?.into_iter().map(|b| !b).collect()),
        SearchKey::All => je(&|_| true),
        SearchKey::SequenceSet(m) => stellen(nummern(m, mails.len() as u32).into_iter().map(|n| n as usize - 1).collect()),
        SearchKey::Uid(m) => stellen(uid_stellen(m, mails)),
        SearchKey::Answered => je(&|e| hat(e, "$answered")),
        SearchKey::Unanswered => je(&|e| !hat(e, "$answered")),
        SearchKey::Deleted => je(&|e| hat(e, "$deleted")),
        SearchKey::Undeleted => je(&|e| !hat(e, "$deleted")),
        SearchKey::Draft => je(&|e| hat(e, "$draft")),
        SearchKey::Undraft => je(&|e| !hat(e, "$draft")),
        SearchKey::Flagged => je(&|e| hat(e, "$flagged")),
        SearchKey::Unflagged => je(&|e| !hat(e, "$flagged")),
        SearchKey::Seen => je(&|e| hat(e, "$seen")),
        SearchKey::Unseen => je(&|e| !hat(e, "$seen")),
        // \Recent führt die Bridge nicht: nichts ist "neu", alles ist "alt".
        SearchKey::New | SearchKey::Recent => je(&|_| false),
        SearchKey::Old => je(&|_| true),
        SearchKey::Keyword(k) => {
            let k = k.inner().to_ascii_lowercase();
            je(&|e| hat(e, &k))
        }
        SearchKey::Unkeyword(k) => {
            let k = k.inner().to_ascii_lowercase();
            je(&|e| !hat(e, &k))
        }
        SearchKey::Larger(n) => je(&|e| e.m.size > u64::from(*n)),
        SearchKey::Smaller(n) => je(&|e| e.m.size < u64::from(*n)),
        SearchKey::Before(d) => {
            let d = d.as_ref().to_string();
            je(&|e| !tag(&e.m.received_at).is_empty() && tag(&e.m.received_at) < d.as_str())
        }
        SearchKey::On(d) => {
            let d = d.as_ref().to_string();
            je(&|e| tag(&e.m.received_at) == d.as_str())
        }
        SearchKey::Since(d) => {
            let d = d.as_ref().to_string();
            je(&|e| tag(&e.m.received_at) >= d.as_str())
        }
        SearchKey::SentBefore(d) => {
            let d = d.as_ref().to_string();
            je(&|e| !tag(&e.m.sent_at).is_empty() && tag(&e.m.sent_at) < d.as_str())
        }
        SearchKey::SentOn(d) => {
            let d = d.as_ref().to_string();
            je(&|e| tag(&e.m.sent_at) == d.as_str())
        }
        SearchKey::SentSince(d) => {
            let d = d.as_ref().to_string();
            je(&|e| tag(&e.m.sent_at) >= d.as_str())
        }
        SearchKey::From(t) => server(json!({"from": text(t.as_ref())?})),
        SearchKey::To(t) => server(json!({"to": text(t.as_ref())?})),
        SearchKey::Cc(t) => server(json!({"cc": text(t.as_ref())?})),
        SearchKey::Bcc(t) => server(json!({"bcc": text(t.as_ref())?})),
        SearchKey::Subject(t) => server(json!({"subject": text(t.as_ref())?})),
        SearchKey::Body(t) => server(json!({"body": text(t.as_ref())?})),
        SearchKey::Text(t) => server(json!({"text": text(t.as_ref())?})),
        SearchKey::Header(n, w) => {
            let (n, w) = (text(n.as_ref())?, text(w.as_ref())?);
            server(if w.is_empty() { json!({"header": [n]}) } else { json!({"header": [n, w]}) })
        }
    }
}
