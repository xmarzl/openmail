//! Ordner des Kontos als IMAP-Namen: Trenner `/`, der Posteingang heißt `INBOX`, Sonderordner bekommen SPECIAL-USE.

use std::collections::HashMap;

use kern::jmap::Ordner;

pub const TRENNER: char = '/';
const MAX_TIEFE: usize = 20;

#[derive(Debug, Clone)]
pub struct Eintrag {
    /// Voller Name in UTF-8, z. B. `Projekte/2026`.
    pub pfad: String,
    pub ordner: Ordner,
    pub hat_kinder: bool,
}

/// Baut die Namen aus der Ordnerliste. Reihenfolge: INBOX zuerst, dann nach Sortierwert und Name.
pub fn baum(ordner: Vec<Ordner>) -> Vec<Eintrag> {
    let nach_id: HashMap<&str, &Ordner> = ordner.iter().map(|o| (o.id.as_str(), o)).collect();
    let teilname = |o: &Ordner| {
        if o.parent_id.is_none() && o.role.as_deref() == Some("inbox") {
            "INBOX".to_owned()
        } else {
            let n = o.name.replace(TRENNER, "_");
            if n.is_empty() { "_".to_owned() } else { n }
        }
    };
    let mut aus: Vec<Eintrag> = Vec::new();
    // Der echte Posteingang zuerst, damit ihm kein gleichnamiger Ordner den Namen nimmt.
    let mut reihenfolge: Vec<&Ordner> = ordner.iter().collect();
    reihenfolge.sort_by_key(|o| !(o.parent_id.is_none() && o.role.as_deref() == Some("inbox")));
    for o in reihenfolge {
        let mut teile = vec![teilname(o)];
        let mut eltern = o.parent_id.as_deref();
        let mut ok = true;
        while let Some(e) = eltern {
            match nach_id.get(e) {
                Some(p) if teile.len() < MAX_TIEFE => {
                    teile.push(teilname(p));
                    eltern = p.parent_id.as_deref();
                }
                _ => {
                    ok = false;
                    break;
                }
            }
        }
        if !ok {
            continue;
        }
        teile.reverse();
        let pfad = teile.join(&TRENNER.to_string());
        // Ein zweiter Ordner mit gleichem Namen (z. B. ein Ordner "inbox" neben dem Posteingang) wird nicht angeboten.
        if pfad.len() > 500 || aus.iter().any(|e| gleich(&e.pfad, &pfad)) {
            continue;
        }
        let hat_kinder = ordner.iter().any(|k| k.parent_id.as_deref() == Some(o.id.as_str()));
        aus.push(Eintrag { pfad, ordner: o.clone(), hat_kinder });
    }
    aus.sort_by(|a, b| {
        let rang = |e: &Eintrag| (!(e.pfad == "INBOX"), e.ordner.sort_order, e.pfad.to_lowercase());
        rang(a).cmp(&rang(b))
    });
    aus
}

/// Namen vergleichen: `INBOX` als erster Teil ohne Rücksicht auf Groß- und Kleinschreibung, der Rest genau.
pub fn gleich(a: &str, b: &str) -> bool {
    normal(a) == normal(b)
}

/// Schreibt den ersten Teil `inbox` einheitlich als `INBOX` und entfernt einen Trenner am Ende.
pub fn normal(name: &str) -> String {
    let name = name.strip_suffix(TRENNER).unwrap_or(name);
    match name.split_once(TRENNER) {
        Some((a, rest)) if a.eq_ignore_ascii_case("inbox") => format!("INBOX{TRENNER}{rest}"),
        None if name.eq_ignore_ascii_case("inbox") => "INBOX".to_owned(),
        _ => name.to_owned(),
    }
}

pub fn finden<'a>(baum: &'a [Eintrag], name: &str) -> Option<&'a Eintrag> {
    let n = normal(name);
    baum.iter().find(|e| e.pfad == n)
}

/// IMAP-Muster für LIST: `*` passt auf alles, `%` auf alles außer dem Trenner.
pub fn passt(muster: &str, name: &str) -> bool {
    fn rek(m: &[char], n: &[char], tiefe: usize) -> bool {
        if tiefe > 2000 {
            return false;
        }
        match m.split_first() {
            None => n.is_empty(),
            Some(('*', rest)) => (0..=n.len()).any(|i| rek(rest, &n[i..], tiefe + 1)),
            Some(('%', rest)) => {
                let grenze = n.iter().position(|c| *c == TRENNER).unwrap_or(n.len());
                (0..=grenze).any(|i| rek(rest, &n[i..], tiefe + 1))
            }
            Some((c, rest)) => n.first() == Some(c) && rek(rest, &n[1..], tiefe + 1),
        }
    }
    let m: Vec<char> = normal(muster).chars().collect();
    let n: Vec<char> = name.chars().collect();
    m.len() <= 200 && rek(&m, &n, 0)
}

/// SPECIAL-USE-Attribut (RFC 6154) zur JMAP-Rolle.
pub fn sonderordner(rolle: Option<&str>) -> Option<&'static str> {
    match rolle? {
        "drafts" => Some("\\Drafts"),
        "sent" => Some("\\Sent"),
        "trash" => Some("\\Trash"),
        "junk" => Some("\\Junk"),
        "archive" => Some("\\Archive"),
        "all" => Some("\\All"),
        "flagged" => Some("\\Flagged"),
        _ => None,
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn o(id: &str, name: &str, eltern: Option<&str>, rolle: Option<&str>) -> Ordner {
        serde_json::from_value(serde_json::json!({"id": id, "name": name, "parentId": eltern, "role": rolle})).unwrap()
    }

    fn beispiel() -> Vec<Eintrag> {
        baum(vec![
            o("d", "Drafts", None, Some("drafts")),
            o("i", "Inbox", None, Some("inbox")),
            o("p", "Projekte", None, None),
            o("p1", "2026", Some("p"), None),
            o("p2", "a/b", Some("p1"), None),
            o("u", "Unter", Some("i"), None),
            o("x", "inbox", None, None),
            o("w", "Waise", Some("gibt-es-nicht"), None),
        ])
    }

    #[test]
    fn namen() {
        let b = beispiel();
        let pfade: Vec<&str> = b.iter().map(|e| e.pfad.as_str()).collect();
        assert_eq!(pfade, vec!["INBOX", "Drafts", "INBOX/Unter", "Projekte", "Projekte/2026", "Projekte/2026/a_b"]);
        assert!(b[0].hat_kinder && !b[1].hat_kinder);
        assert_eq!(finden(&b, "inbox").unwrap().ordner.id, "i");
        assert_eq!(finden(&b, "Inbox/Unter").unwrap().ordner.id, "u");
        assert_eq!(finden(&b, "Projekte/2026/").unwrap().ordner.id, "p1");
        assert!(finden(&b, "projekte").is_none());
    }

    #[test]
    fn muster() {
        assert!(passt("*", "Projekte/2026"));
        assert!(passt("%", "Projekte") && !passt("%", "Projekte/2026"));
        assert!(passt("Projekte/%", "Projekte/2026") && !passt("Projekte/%", "Projekte/2026/a_b"));
        assert!(passt("Projekte/*", "Projekte/2026/a_b"));
        assert!(passt("inbox", "INBOX") && passt("Inbox/*", "INBOX/Unter"));
        assert!(passt("*2026*", "Projekte/2026/a_b") && !passt("Entw*", "Projekte"));
        assert!(passt("%/%", "Projekte/2026"));
    }

    #[test]
    fn rollen() {
        assert_eq!(sonderordner(Some("sent")), Some("\\Sent"));
        assert_eq!(sonderordner(Some("inbox")), None);
        assert_eq!(sonderordner(None), None);
    }
}
