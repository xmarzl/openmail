//! Kodierung der IMAP-Antworten (RFC 3501): Zeichenketten, Markierungen, Datum, ENVELOPE, BODYSTRUCTURE.

use std::collections::HashMap;

use kern::jmap::{Adresse, Mail};

use crate::mime::{self, Adr, Parameter, Teil, Umschlag};

const MONATE: [&str; 12] = ["Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec"];

/// Zeichenkette: in Anführungszeichen, wenn sie kurz ist und nur druckbares ASCII enthält, sonst als Literal.
pub fn zk(aus: &mut Vec<u8>, s: &[u8]) {
    if s.len() <= 500 && s.iter().all(|b| (0x20..0x7f).contains(b)) {
        aus.push(b'"');
        for b in s {
            if *b == b'"' || *b == b'\\' {
                aus.push(b'\\');
            }
            aus.push(*b);
        }
        aus.push(b'"');
    } else {
        literal(aus, s);
    }
}

pub fn literal(aus: &mut Vec<u8>, s: &[u8]) {
    aus.extend_from_slice(format!("{{{}}}\r\n", s.len()).as_bytes());
    aus.extend_from_slice(s);
}

/// Zeichenkette oder NIL.
pub fn nzk(aus: &mut Vec<u8>, s: Option<&[u8]>) {
    match s {
        Some(s) => zk(aus, s),
        None => aus.extend_from_slice(b"NIL"),
    }
}

/// Darf als Markierung (Atom) ausgegeben werden.
pub fn ist_atom(s: &str) -> bool {
    !s.is_empty() && s.len() <= 100 && s.bytes().all(|b| (0x21..0x7f).contains(&b) && !b"(){%*\"\\]".contains(&b))
}

pub const SYSTEM: [(&str, &str); 5] = [
    ("$seen", "\\Seen"),
    ("$answered", "\\Answered"),
    ("$flagged", "\\Flagged"),
    ("$deleted", "\\Deleted"),
    ("$draft", "\\Draft"),
];

/// Markierungen einer Mail als sortierte Liste: JMAP-Keywords werden zu IMAP-Flags.
pub fn flag_namen(keywords: &HashMap<String, bool>) -> Vec<String> {
    let mut aus: Vec<String> = SYSTEM
        .iter()
        .filter(|(k, _)| keywords.get(*k).copied().unwrap_or(false))
        .map(|(_, f)| (*f).to_owned())
        .collect();
    let mut andere: Vec<String> = keywords
        .iter()
        .filter(|(k, an)| **an && !SYSTEM.iter().any(|(s, _)| s == k) && ist_atom(k))
        .map(|(k, _)| k.clone())
        .collect();
    andere.sort();
    aus.extend(andere);
    aus
}

pub fn flags(aus: &mut Vec<u8>, keywords: &HashMap<String, bool>) {
    aus.extend_from_slice(b"FLAGS (");
    aus.extend_from_slice(flag_namen(keywords).join(" ").as_bytes());
    aus.push(b')');
}

/// INTERNALDATE aus einem Zeitpunkt nach RFC 3339, z. B. `2026-12-08T12:00:00Z` wird `"08-Dec-2026 12:00:00 +0000"`.
pub fn internaldate(rfc3339: Option<&str>) -> String {
    fn lesen(s: &str) -> Option<String> {
        let b = s.as_bytes();
        if b.len() < 20 || !s.is_ascii() || b[4] != b'-' || b[7] != b'-' || b[13] != b':' || b[16] != b':' {
            return None;
        }
        let zahl = |a: usize, e: usize| s[a..e].parse::<u32>().ok().filter(|_| s[a..e].bytes().all(|c| c.is_ascii_digit()));
        let (jahr, monat, tag) = (zahl(0, 4)?, zahl(5, 7)?, zahl(8, 10)?);
        let (h, m, sek) = (zahl(11, 13)?, zahl(14, 16)?, zahl(17, 19)?);
        if !(1..=12).contains(&monat) || !(1..=31).contains(&tag) || h > 23 || m > 59 || sek > 60 {
            return None;
        }
        let rest = s[19..].trim_start_matches(|c: char| c == '.' || c.is_ascii_digit());
        let zone = if rest.eq_ignore_ascii_case("z") {
            "+0000".to_owned()
        } else {
            let r = rest.as_bytes();
            if r.len() != 6 || !(r[0] == b'+' || r[0] == b'-') || r[3] != b':' {
                return None;
            }
            let (zh, zm) = (&rest[1..3], &rest[4..6]);
            if !zh.bytes().chain(zm.bytes()).all(|c| c.is_ascii_digit()) {
                return None;
            }
            format!("{}{zh}{zm}", r[0] as char)
        };
        Some(format!("{tag:02}-{}-{jahr:04} {h:02}:{m:02}:{sek:02} {zone}", MONATE[monat as usize - 1]))
    }
    rfc3339.and_then(lesen).unwrap_or_else(|| "01-Jan-1970 00:00:00 +0000".to_owned())
}

fn adressliste(aus: &mut Vec<u8>, liste: &[Adr]) {
    if liste.is_empty() {
        aus.extend_from_slice(b"NIL");
        return;
    }
    aus.push(b'(');
    for a in liste {
        aus.push(b'(');
        nzk(aus, a.name.as_deref());
        aus.extend_from_slice(b" NIL ");
        zk(aus, &a.lokal);
        aus.push(b' ');
        zk(aus, &a.host);
        aus.push(b')');
    }
    aus.push(b')');
}

pub fn umschlag(aus: &mut Vec<u8>, u: &Umschlag) {
    aus.push(b'(');
    nzk(aus, u.datum.as_deref());
    aus.push(b' ');
    nzk(aus, u.betreff.as_deref());
    for liste in [&u.von, &u.absender, &u.antwort_an, &u.an, &u.cc, &u.bcc] {
        aus.push(b' ');
        adressliste(aus, liste);
    }
    aus.push(b' ');
    nzk(aus, u.in_reply_to.as_deref());
    aus.push(b' ');
    nzk(aus, u.message_id.as_deref());
    aus.push(b')');
}

fn jmap_adressen(a: &Option<Vec<Adresse>>) -> Vec<Adr> {
    a.iter()
        .flatten()
        .map(|a| {
            let email = a.email.clone().unwrap_or_default();
            let (lokal, host) = email.rsplit_once('@').map(|(l, h)| (l.to_owned(), h.to_owned())).unwrap_or((email, String::new()));
            Adr { name: a.name.clone().map(String::into_bytes), lokal: lokal.into_bytes(), host: host.into_bytes() }
        })
        .collect()
}

/// ENVELOPE der Mail selbst aus den Kopfdaten, die der Server schon gelesen hat (ohne Download der Mail).
/// Namen und Betreff sind dabei schon dekodiert (UTF-8).
pub fn umschlag_aus_jmap(m: &Mail) -> Umschlag {
    let von = jmap_adressen(&m.from);
    let oder_von = |x: &Option<Vec<Adresse>>| {
        let a = jmap_adressen(x);
        if a.is_empty() { von.clone() } else { a }
    };
    let ids = |x: &Option<Vec<String>>| {
        x.as_ref()
            .filter(|v| !v.is_empty())
            .map(|v| v.iter().map(|i| format!("<{i}>")).collect::<Vec<_>>().join(" ").into_bytes())
    };
    Umschlag {
        datum: m.datum.as_ref().map(|d| d.trim().as_bytes().to_vec()),
        betreff: m.subject.clone().map(String::into_bytes),
        absender: oder_von(&m.sender),
        antwort_an: oder_von(&m.reply_to),
        an: jmap_adressen(&m.to),
        cc: jmap_adressen(&m.cc),
        bcc: jmap_adressen(&m.bcc),
        in_reply_to: ids(&m.in_reply_to),
        message_id: ids(&m.message_id),
        von,
    }
}

fn parameter(aus: &mut Vec<u8>, p: &Parameter) {
    if p.is_empty() {
        aus.extend_from_slice(b"NIL");
        return;
    }
    aus.push(b'(');
    for (i, (n, w)) in p.iter().enumerate() {
        if i > 0 {
            aus.push(b' ');
        }
        zk(aus, n);
        aus.push(b' ');
        zk(aus, w);
    }
    aus.push(b')');
}

fn erweiterung(aus: &mut Vec<u8>, t: &Teil) {
    aus.push(b' ');
    match &t.disposition {
        Some((art, p)) => {
            aus.push(b'(');
            zk(aus, art);
            aus.push(b' ');
            parameter(aus, p);
            aus.push(b')');
        }
        None => aus.extend_from_slice(b"NIL"),
    }
    aus.push(b' ');
    nzk(aus, t.sprache.as_deref());
    aus.push(b' ');
    nzk(aus, t.ort.as_deref());
}

/// BODYSTRUCTURE (`erweitert`) oder BODY eines Teils.
pub fn struktur(aus: &mut Vec<u8>, roh: &[u8], t: &Teil, erweitert: bool) {
    aus.push(b'(');
    if t.typ == "multipart" {
        if t.kinder.is_empty() {
            // Die Grammatik verlangt mindestens einen Teil.
            aus.extend_from_slice(b"(\"text\" \"plain\" NIL NIL NIL \"7bit\" 0 0)");
        }
        for k in &t.kinder {
            struktur(aus, roh, k, erweitert);
        }
        aus.push(b' ');
        zk(aus, t.subtyp.as_bytes());
        if erweitert {
            aus.push(b' ');
            parameter(aus, &t.parameter);
            erweiterung(aus, t);
        }
    } else {
        zk(aus, t.typ.as_bytes());
        aus.push(b' ');
        zk(aus, t.subtyp.as_bytes());
        aus.push(b' ');
        parameter(aus, &t.parameter);
        aus.push(b' ');
        nzk(aus, t.id.as_deref());
        aus.push(b' ');
        nzk(aus, t.beschreibung.as_deref());
        aus.push(b' ');
        zk(aus, &t.kodierung);
        aus.extend_from_slice(format!(" {}", t.inhalt.len()).as_bytes());
        if let Some(m) = &t.nachricht {
            aus.push(b' ');
            umschlag(aus, &mime::umschlag(roh, m.kopf.clone()));
            aus.push(b' ');
            struktur(aus, roh, m, erweitert);
            aus.extend_from_slice(format!(" {}", mime::zeilen(roh, t.inhalt.clone())).as_bytes());
        } else if t.typ == "text" {
            aus.extend_from_slice(format!(" {}", mime::zeilen(roh, t.inhalt.clone())).as_bytes());
        }
        if erweitert {
            aus.extend_from_slice(b" NIL");
            erweiterung(aus, t);
        }
    }
    aus.push(b')');
}

/// Zahlen als IMAP-Menge, z. B. `1:3,7`. Die Reihenfolge bleibt.
pub fn menge(zahlen: &[u32]) -> String {
    let mut aus = String::new();
    let mut i = 0;
    while i < zahlen.len() {
        let mut j = i;
        while j + 1 < zahlen.len() && zahlen[j + 1] == zahlen[j].wrapping_add(1) {
            j += 1;
        }
        if !aus.is_empty() {
            aus.push(',');
        }
        aus.push_str(&zahlen[i].to_string());
        if j > i {
            aus.push(':');
            aus.push_str(&zahlen[j].to_string());
        }
        i = j + 1;
    }
    aus
}

#[cfg(test)]
mod tests {
    use super::*;

    fn text(f: impl FnOnce(&mut Vec<u8>)) -> String {
        let mut aus = Vec::new();
        f(&mut aus);
        String::from_utf8(aus).unwrap()
    }

    #[test]
    fn zeichenketten() {
        assert_eq!(text(|a| zk(a, b"Hallo \"Welt\" \\")), "\"Hallo \\\"Welt\\\" \\\\\"");
        assert_eq!(text(|a| zk(a, "Grüße".as_bytes())), "{7}\r\nGrüße");
        assert_eq!(text(|a| zk(a, b"a\r\nb")), "{4}\r\na\r\nb");
        assert_eq!(text(|a| nzk(a, None)), "NIL");
        assert_eq!(text(|a| zk(a, b"")), "\"\"");
    }

    #[test]
    fn datum() {
        assert_eq!(internaldate(Some("2026-12-08T12:00:00Z")), "08-Dec-2026 12:00:00 +0000");
        assert_eq!(internaldate(Some("2026-01-31T23:59:59.123+01:00")), "31-Jan-2026 23:59:59 +0100");
        assert_eq!(internaldate(Some("2026-01-31T23:59:59-05:30")), "31-Jan-2026 23:59:59 -0530");
        assert_eq!(internaldate(Some("unsinn")), "01-Jan-1970 00:00:00 +0000");
        assert_eq!(internaldate(Some("2026-13-08T12:00:00Z")), "01-Jan-1970 00:00:00 +0000");
        assert_eq!(internaldate(None), "01-Jan-1970 00:00:00 +0000");
    }

    #[test]
    fn markierungen() {
        let k: HashMap<String, bool> = [("$seen", true), ("$flagged", false), ("$deleted", true), ("$forwarded", true), ("un gueltig", true)]
            .into_iter()
            .map(|(a, b)| (a.to_owned(), b))
            .collect();
        assert_eq!(text(|a| flags(a, &k)), "FLAGS (\\Seen \\Deleted $forwarded)");
        assert_eq!(text(|a| flags(a, &HashMap::new())), "FLAGS ()");
    }

    #[test]
    fn umschlag_aus_jmap_kodiert() {
        let m: Mail = serde_json::from_value(serde_json::json!({
            "id": "a", "blobId": "b", "size": 3, "subject": "Betreff 1",
            "from": [{"name": "Bob", "email": "bob@example.test"}],
            "to": [{"name": null, "email": "alice@example.test"}],
            "messageId": ["x@example.test"], "header:Date:asRaw": " Tue, 8 Dec 2026 12:00:00 +0000",
            "keywords": {"$seen": true}
        }))
        .unwrap();
        assert_eq!(
            text(|a| umschlag(a, &umschlag_aus_jmap(&m))),
            "(\"Tue, 8 Dec 2026 12:00:00 +0000\" \"Betreff 1\" ((\"Bob\" NIL \"bob\" \"example.test\")) \
             ((\"Bob\" NIL \"bob\" \"example.test\")) ((\"Bob\" NIL \"bob\" \"example.test\")) \
             ((NIL NIL \"alice\" \"example.test\")) NIL NIL NIL \"<x@example.test>\")"
        );
    }

    #[test]
    fn bodystructure() {
        let roh = b"Subject: x\r\n\r\nHallo\r\nWelt\r\n";
        let t = mime::zerlegen(roh);
        assert_eq!(
            text(|a| struktur(a, roh, &t, true)),
            "(\"text\" \"plain\" (\"charset\" \"us-ascii\") NIL NIL \"7bit\" 13 2 NIL NIL NIL NIL)"
        );
        assert_eq!(text(|a| struktur(a, roh, &t, false)), "(\"text\" \"plain\" (\"charset\" \"us-ascii\") NIL NIL \"7bit\" 13 2)");
        let roh = b"Content-Type: multipart/mixed; boundary=g\r\n\r\n--g\r\nContent-Type: text/html\r\n\r\n<p>x</p>\r\n\
--g\r\nContent-Type: application/pdf; name=a.pdf\r\nContent-Disposition: attachment; filename=a.pdf\r\nContent-Transfer-Encoding: base64\r\nContent-ID: <c1>\r\n\r\nQUJD\r\n\
--g\r\nContent-Type: message/rfc822\r\n\r\nFrom: Carol <carol@example.test>\r\nSubject: Innen\r\n\r\nText\r\n--g--\r\n";
        let t = mime::zerlegen(roh);
        assert_eq!(
            text(|a| struktur(a, roh, &t, true)),
            "((\"text\" \"html\" NIL NIL NIL \"7bit\" 8 1 NIL NIL NIL NIL)\
             (\"application\" \"pdf\" (\"name\" \"a.pdf\") \"<c1>\" NIL \"base64\" 4 NIL (\"attachment\" (\"filename\" \"a.pdf\")) NIL NIL)\
             (\"message\" \"rfc822\" NIL NIL NIL \"7bit\" 56 \
             (NIL \"Innen\" ((\"Carol\" NIL \"carol\" \"example.test\")) ((\"Carol\" NIL \"carol\" \"example.test\")) ((\"Carol\" NIL \"carol\" \"example.test\")) NIL NIL NIL NIL NIL) \
             (\"text\" \"plain\" (\"charset\" \"us-ascii\") NIL NIL \"7bit\" 4 1 NIL NIL NIL NIL) 4 NIL NIL NIL NIL) \
             \"mixed\" (\"boundary\" \"g\") NIL NIL NIL)"
        );
        // Multipart ohne Teile bleibt gültig.
        let roh = b"Content-Type: multipart/mixed; boundary=g\r\n\r\nnichts\r\n";
        assert!(text(|a| struktur(a, roh, &mime::zerlegen(roh), false)).starts_with("((\"text\" \"plain\" NIL NIL NIL \"7bit\" 0 0) \"mixed\""));
    }

    #[test]
    fn mengen() {
        assert_eq!(menge(&[1, 2, 3, 7, 9, 10]), "1:3,7,9:10");
        assert_eq!(menge(&[5]), "5");
        assert_eq!(menge(&[]), "");
    }
}
