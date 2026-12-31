//! Zerlegt eine Mail (RFC 5322, MIME) in ihre Teile, soweit IMAP das für BODYSTRUCTURE und BODY[Teil] braucht.
//! Es wird nichts dekodiert: die Teile sind Bereiche der Rohdaten. Tiefe und Zahl der Teile sind begrenzt.

use std::ops::Range;

const MAX_TIEFE: usize = 12;
const MAX_TEILE: usize = 2000;

pub type Parameter = Vec<(Vec<u8>, Vec<u8>)>;

#[derive(Debug, Clone)]
pub struct Teil {
    /// Kopfzeilen samt der Leerzeile danach.
    pub kopf: Range<usize>,
    pub inhalt: Range<usize>,
    /// Kleinbuchstaben.
    pub typ: String,
    pub subtyp: String,
    pub parameter: Parameter,
    pub id: Option<Vec<u8>>,
    pub beschreibung: Option<Vec<u8>>,
    pub kodierung: Vec<u8>,
    pub disposition: Option<(Vec<u8>, Parameter)>,
    pub sprache: Option<Vec<u8>>,
    pub ort: Option<Vec<u8>>,
    /// Teile eines multipart.
    pub kinder: Vec<Teil>,
    /// Die eingebettete Mail eines message/rfc822.
    pub nachricht: Option<Box<Teil>>,
}

/// Eine Kopfzeile: Name und Wert (entfaltet, ohne Leerraum außen) und ihr Bereich in den Rohdaten (mit Zeilenende).
pub struct Feld<'a> {
    pub name: &'a [u8],
    pub wert: Vec<u8>,
    pub bereich: Range<usize>,
}

/// Ende der Kopfzeilen: Position hinter der ersten Leerzeile, sonst `ende`.
fn kopf_ende(roh: &[u8], start: usize, ende: usize) -> usize {
    let mut p = start;
    while p < ende {
        let z = zeilenende(roh, p, ende);
        let leer = z - p <= 2 && roh[p..z].iter().all(|b| *b == b'\r' || *b == b'\n');
        p = z;
        if leer {
            return p;
        }
    }
    ende
}

/// Position hinter dem Zeilenende der Zeile, die bei `p` beginnt.
fn zeilenende(roh: &[u8], p: usize, ende: usize) -> usize {
    roh[p..ende].iter().position(|b| *b == b'\n').map(|i| p + i + 1).unwrap_or(ende)
}

/// Kopfzeilen im Bereich (der Bereich darf die abschließende Leerzeile enthalten).
pub fn felder(roh: &[u8], bereich: Range<usize>) -> Vec<Feld<'_>> {
    let mut aus: Vec<Feld> = Vec::new();
    let mut p = bereich.start;
    while p < bereich.end {
        let z = zeilenende(roh, p, bereich.end);
        let zeile = &roh[p..z];
        if zeile.iter().all(|b| *b == b'\r' || *b == b'\n') {
            break;
        }
        if (zeile[0] == b' ' || zeile[0] == b'\t') && !aus.is_empty() {
            let letzte = aus.last_mut().expect("nicht leer");
            letzte.wert.push(b' ');
            letzte.wert.extend_from_slice(kuerzen(zeile));
            letzte.bereich.end = z;
        } else if let Some(d) = zeile.iter().position(|b| *b == b':') {
            aus.push(Feld { name: kuerzen(&zeile[..d]), wert: kuerzen(&zeile[d + 1..]).to_vec(), bereich: p..z });
        }
        p = z;
    }
    aus
}

fn kuerzen(b: &[u8]) -> &[u8] {
    let a = b.iter().position(|c| !c.is_ascii_whitespace()).unwrap_or(b.len());
    let e = b.iter().rposition(|c| !c.is_ascii_whitespace()).map(|i| i + 1).unwrap_or(a);
    &b[a..e]
}

/// Wert der ersten Kopfzeile mit diesem Namen (ohne Rücksicht auf Groß- und Kleinschreibung).
pub fn kopfwert(roh: &[u8], name: &str) -> Option<Vec<u8>> {
    let ende = kopf_ende(roh, 0, roh.len());
    felder(roh, 0..ende).into_iter().find(|f| f.name.eq_ignore_ascii_case(name.as_bytes())).map(|f| f.wert)
}

/// Message-ID der Mail ohne spitze Klammern.
pub fn message_id(roh: &[u8]) -> Option<String> {
    let w = kopfwert(roh, "Message-ID")?;
    let w = String::from_utf8(w).ok()?;
    let innen = w.trim().strip_prefix('<')?.strip_suffix('>')?.trim();
    (!innen.is_empty() && innen.len() <= 500 && !innen.contains(['<', '>', ' '])).then(|| innen.to_owned())
}

/// Nur die genannten Kopfzeilen (oder alle außer den genannten), dazu die abschließende Leerzeile.
pub fn kopf_auswahl(roh: &[u8], kopf: Range<usize>, namen: &[Vec<u8>], ausser: bool) -> Vec<u8> {
    let mut aus = Vec::new();
    for f in felder(roh, kopf) {
        if namen.iter().any(|n| n.eq_ignore_ascii_case(f.name)) != ausser {
            aus.extend_from_slice(&roh[f.bereich]);
        }
    }
    aus.extend_from_slice(b"\r\n");
    aus
}

/// Zerlegt `wert` einer Kopfzeile wie Content-Type in Hauptwert und Parameter.
fn mit_parametern(wert: &[u8]) -> (Vec<u8>, Parameter) {
    let mut teile: Vec<Vec<u8>> = vec![Vec::new()];
    let mut in_quote = false;
    let mut i = 0;
    while i < wert.len() {
        let c = wert[i];
        if in_quote && c == b'\\' && i + 1 < wert.len() {
            teile.last_mut().expect("nicht leer").extend_from_slice(&wert[i..i + 2]);
            i += 2;
            continue;
        }
        if c == b'"' {
            in_quote = !in_quote;
        }
        if c == b';' && !in_quote {
            teile.push(Vec::new());
        } else {
            teile.last_mut().expect("nicht leer").push(c);
        }
        i += 1;
    }
    let haupt = kuerzen(&teile[0]).to_vec();
    let mut parameter = Vec::new();
    for t in &teile[1..] {
        let Some(g) = t.iter().position(|b| *b == b'=') else { continue };
        let name = kuerzen(&t[..g]).to_ascii_lowercase();
        let roh = kuerzen(&t[g + 1..]);
        let wert = if roh.len() >= 2 && roh[0] == b'"' && roh[roh.len() - 1] == b'"' {
            let mut w = Vec::new();
            let innen = &roh[1..roh.len() - 1];
            let mut j = 0;
            while j < innen.len() {
                if innen[j] == b'\\' && j + 1 < innen.len() {
                    j += 1;
                }
                w.push(innen[j]);
                j += 1;
            }
            w
        } else {
            roh.to_vec()
        };
        if !name.is_empty() {
            parameter.push((name, wert));
        }
    }
    (haupt, parameter)
}

pub fn zerlegen(roh: &[u8]) -> Teil {
    let mut zahl = 0;
    teil(roh, 0, roh.len(), 0, ("text", "plain"), &mut zahl)
}

fn teil(roh: &[u8], start: usize, ende: usize, tiefe: usize, standard: (&str, &str), zahl: &mut usize) -> Teil {
    *zahl += 1;
    let k = kopf_ende(roh, start, ende);
    let mut t = Teil {
        kopf: start..k,
        inhalt: k..ende,
        typ: standard.0.to_owned(),
        subtyp: standard.1.to_owned(),
        parameter: if standard.0 == "text" { vec![(b"charset".to_vec(), b"us-ascii".to_vec())] } else { Vec::new() },
        id: None,
        beschreibung: None,
        kodierung: b"7bit".to_vec(),
        disposition: None,
        sprache: None,
        ort: None,
        kinder: Vec::new(),
        nachricht: None,
    };
    for f in felder(roh, start..k) {
        let name = f.name.to_ascii_lowercase();
        match name.as_slice() {
            b"content-type" => {
                let (haupt, parameter) = mit_parametern(&f.wert);
                let haupt = String::from_utf8_lossy(&haupt).to_ascii_lowercase();
                if let Some((a, b)) = haupt.split_once('/')
                    && !a.trim().is_empty()
                    && !b.trim().is_empty()
                {
                    t.typ = a.trim().to_owned();
                    t.subtyp = b.trim().to_owned();
                    t.parameter = parameter;
                }
            }
            b"content-id" => t.id = Some(f.wert),
            b"content-description" => t.beschreibung = Some(f.wert),
            b"content-transfer-encoding" if !f.wert.is_empty() => t.kodierung = f.wert,
            b"content-disposition" => {
                let (haupt, parameter) = mit_parametern(&f.wert);
                if !haupt.is_empty() {
                    t.disposition = Some((haupt, parameter));
                }
            }
            b"content-language" => t.sprache = Some(f.wert),
            b"content-location" => t.ort = Some(f.wert),
            _ => {}
        }
    }
    if tiefe >= MAX_TIEFE || *zahl >= MAX_TEILE {
        return t;
    }
    let grenze = t.parameter.iter().find(|(n, _)| n == b"boundary").map(|(_, w)| w.clone());
    if t.typ == "multipart"
        && let Some(grenze) = grenze.filter(|g| !g.is_empty())
    {
        let kind_standard = if t.subtyp == "digest" { ("message", "rfc822") } else { ("text", "plain") };
        for b in grenzen(roh, k, ende, &grenze) {
            if *zahl >= MAX_TEILE {
                break;
            }
            t.kinder.push(teil(roh, b.start, b.end, tiefe + 1, kind_standard, zahl));
        }
    } else if t.typ == "message" && t.subtyp == "rfc822" && !t.kodierung.eq_ignore_ascii_case(b"base64") {
        t.nachricht = Some(Box::new(teil(roh, k, ende, tiefe + 1, ("text", "plain"), zahl)));
    }
    t
}

/// Bereiche der Teile zwischen den Trennzeilen `--grenze` bis `--grenze--`.
fn grenzen(roh: &[u8], start: usize, ende: usize, grenze: &[u8]) -> Vec<Range<usize>> {
    let mut aus = Vec::new();
    let mut offen: Option<usize> = None;
    let mut p = start;
    while p < ende {
        let z = zeilenende(roh, p, ende);
        let zeile = &roh[p..z];
        if zeile.len() >= grenze.len() + 2 && &zeile[..2] == b"--" && &zeile[2..2 + grenze.len()] == grenze {
            let rest = &zeile[2 + grenze.len()..];
            let schluss = rest.starts_with(b"--");
            let rest = if schluss { &rest[2..] } else { rest };
            if rest.iter().all(|b| b.is_ascii_whitespace()) {
                if let Some(a) = offen.take() {
                    // Das Zeilenende vor der Trennzeile gehört zur Trennzeile, nicht zum Teil.
                    let mut e = p;
                    if e > a && roh[e - 1] == b'\n' {
                        e -= 1;
                        if e > a && roh[e - 1] == b'\r' {
                            e -= 1;
                        }
                    }
                    aus.push(a..e);
                }
                if schluss {
                    return aus;
                }
                offen = Some(z);
            }
        }
        p = z;
    }
    if let Some(a) = offen {
        aus.push(a..ende);
    }
    aus
}

/// Welcher Ausschnitt eines Teils gefragt ist (IMAP section-text).
pub enum Stueck<'a> {
    Ganz,
    Kopf,
    Text,
    Mime,
    KopfFelder(&'a [Vec<u8>], bool),
}

fn finde<'a>(nachricht: &'a Teil, pfad: &[u32]) -> Option<&'a Teil> {
    let (n, rest) = pfad.split_first()?;
    let kind = if nachricht.typ == "multipart" {
        nachricht.kinder.get((*n as usize).checked_sub(1)?)?
    } else if *n == 1 {
        nachricht
    } else {
        return None;
    };
    if rest.is_empty() {
        return Some(kind);
    }
    if let Some(m) = &kind.nachricht {
        finde(m, rest)
    } else if kind.typ == "multipart" && !std::ptr::eq(kind, nachricht) {
        finde(kind, rest)
    } else {
        None
    }
}

/// Liefert den Ausschnitt `BODY[pfad.stueck]`. `None`, wenn es den Teil nicht gibt.
pub fn abschnitt(roh: &[u8], wurzel: &Teil, pfad: &[u32], stueck: &Stueck) -> Option<Vec<u8>> {
    let (kopf, inhalt, ganz) = if pfad.is_empty() {
        (wurzel.kopf.clone(), wurzel.inhalt.clone(), wurzel.kopf.start..wurzel.inhalt.end)
    } else {
        let t = finde(wurzel, pfad)?;
        match stueck {
            Stueck::Ganz => return Some(roh[t.inhalt.clone()].to_vec()),
            Stueck::Mime => return Some(roh[t.kopf.clone()].to_vec()),
            _ => {
                let m = t.nachricht.as_ref()?;
                (m.kopf.clone(), m.inhalt.clone(), m.kopf.start..m.inhalt.end)
            }
        }
    };
    Some(match stueck {
        Stueck::Ganz => roh[ganz].to_vec(),
        Stueck::Kopf | Stueck::Mime => roh[kopf].to_vec(),
        Stueck::Text => roh[inhalt].to_vec(),
        Stueck::KopfFelder(namen, ausser) => kopf_auswahl(roh, kopf, namen, *ausser),
    })
}

/// Eine Adresse wie in IMAP ENVELOPE: Anzeigename, Teil vor dem @, Teil nach dem @.
#[derive(Debug, Clone, PartialEq, Eq, Default)]
pub struct Adr {
    pub name: Option<Vec<u8>>,
    pub lokal: Vec<u8>,
    pub host: Vec<u8>,
}

#[derive(Debug, Clone, Default)]
pub struct Umschlag {
    pub datum: Option<Vec<u8>>,
    pub betreff: Option<Vec<u8>>,
    pub von: Vec<Adr>,
    pub absender: Vec<Adr>,
    pub antwort_an: Vec<Adr>,
    pub an: Vec<Adr>,
    pub cc: Vec<Adr>,
    pub bcc: Vec<Adr>,
    pub in_reply_to: Option<Vec<u8>>,
    pub message_id: Option<Vec<u8>>,
}

/// Liest eine Adressliste (RFC 5322, vereinfacht): `Name <a@b>`, `"Name, mit Komma" <a@b>`, `a@b (Kommentar)`.
/// Gruppen (`Liste: a@b, c@d;`) werden als einfache Adressen gelesen.
pub fn adressen(wert: &[u8]) -> Vec<Adr> {
    let mut aus = Vec::new();
    let (mut name, mut winkel, mut wort): (Vec<u8>, Option<Vec<u8>>, Vec<u8>) = (Vec::new(), None, Vec::new());
    let mut fertig = |name: &mut Vec<u8>, winkel: &mut Option<Vec<u8>>| {
        let anzeigename = kuerzen(name).to_vec();
        let (adresse, anzeigename) = match winkel.take() {
            Some(w) => (w, (!anzeigename.is_empty()).then_some(anzeigename)),
            None => (anzeigename, None),
        };
        name.clear();
        let adresse = kuerzen(&adresse).to_vec();
        if adresse.is_empty() {
            return;
        }
        let (lokal, host) = match adresse.iter().rposition(|b| *b == b'@') {
            Some(p) => (adresse[..p].to_vec(), adresse[p + 1..].to_vec()),
            None => (adresse, Vec::new()),
        };
        aus.push(Adr { name: anzeigename, lokal, host });
    };
    let mut i = 0;
    while i < wert.len() {
        let c = wert[i];
        match c {
            b'"' => {
                i += 1;
                while i < wert.len() && wert[i] != b'"' {
                    if wert[i] == b'\\' && i + 1 < wert.len() {
                        i += 1;
                    }
                    name.push(wert[i]);
                    i += 1;
                }
            }
            b'(' => {
                let mut tiefe = 1;
                i += 1;
                while i < wert.len() && tiefe > 0 {
                    match wert[i] {
                        b'(' => tiefe += 1,
                        b')' => tiefe -= 1,
                        b'\\' => i += 1,
                        _ => {}
                    }
                    i += 1;
                }
                continue;
            }
            b'<' => {
                wort.clear();
                i += 1;
                while i < wert.len() && wert[i] != b'>' {
                    wort.push(wert[i]);
                    i += 1;
                }
                winkel = Some(wort.clone());
            }
            b',' | b';' => fertig(&mut name, &mut winkel),
            b':' => name.clear(),
            _ => name.push(c),
        }
        i += 1;
    }
    fertig(&mut name, &mut winkel);
    aus
}

/// ENVELOPE aus den Kopfzeilen einer (eingebetteten) Mail.
pub fn umschlag(roh: &[u8], kopf: Range<usize>) -> Umschlag {
    let mut u = Umschlag::default();
    for f in felder(roh, kopf) {
        let name = f.name.to_ascii_lowercase();
        match name.as_slice() {
            b"date" => u.datum = Some(f.wert),
            b"subject" => u.betreff = Some(f.wert),
            b"from" => u.von = adressen(&f.wert),
            b"sender" => u.absender = adressen(&f.wert),
            b"reply-to" => u.antwort_an = adressen(&f.wert),
            b"to" => u.an.extend(adressen(&f.wert)),
            b"cc" => u.cc.extend(adressen(&f.wert)),
            b"bcc" => u.bcc.extend(adressen(&f.wert)),
            b"in-reply-to" => u.in_reply_to = Some(f.wert),
            b"message-id" => u.message_id = Some(f.wert),
            _ => {}
        }
    }
    if u.absender.is_empty() {
        u.absender = u.von.clone();
    }
    if u.antwort_an.is_empty() {
        u.antwort_an = u.von.clone();
    }
    u
}

/// Zahl der Zeilen eines Bereichs (für BODYSTRUCTURE von Text und eingebetteten Mails).
pub fn zeilen(roh: &[u8], bereich: Range<usize>) -> usize {
    let b = &roh[bereich];
    let n = b.iter().filter(|c| **c == b'\n').count();
    if b.last().is_some_and(|c| *c != b'\n') { n + 1 } else { n }
}

#[cfg(test)]
mod tests {
    use super::*;

    const MAIL: &[u8] = b"From: Bob <bob@example.test>\r\nTo: alice@example.test\r\nSubject: Test\r\n mit Umbruch\r\n\
Message-ID: <m1@example.test>\r\nMIME-Version: 1.0\r\nContent-Type: multipart/mixed; boundary=\"g1\"\r\n\r\n\
Vorspann\r\n--g1\r\nContent-Type: multipart/alternative; boundary=g2\r\n\r\n\
--g2\r\nContent-Type: text/plain; charset=utf-8\r\n\r\nHallo\r\nWelt\r\n\
--g2\r\nContent-Type: text/html; charset=utf-8\r\nContent-Transfer-Encoding: quoted-printable\r\n\r\n<p>Hallo</p>\r\n\
--g2--\r\n\
--g1\r\nContent-Type: application/pdf; name=\"a;b.pdf\"\r\nContent-Disposition: attachment; filename=\"a;b.pdf\"\r\n\
Content-Transfer-Encoding: base64\r\n\r\nQUJD\r\n\
--g1\r\nContent-Type: message/rfc822\r\n\r\nFrom: carol@example.test\r\nSubject: Innen\r\n\r\nInnentext\r\n\
--g1--\r\nNachspann\r\n";

    fn s(b: Option<Vec<u8>>) -> String {
        String::from_utf8(b.expect("Teil vorhanden")).unwrap()
    }

    #[test]
    fn baum_und_abschnitte() {
        let t = zerlegen(MAIL);
        assert_eq!((t.typ.as_str(), t.subtyp.as_str(), t.kinder.len()), ("multipart", "mixed", 3));
        assert_eq!(t.kinder[0].kinder.len(), 2);
        assert_eq!(s(abschnitt(MAIL, &t, &[1, 1], &Stueck::Ganz)), "Hallo\r\nWelt");
        assert_eq!(s(abschnitt(MAIL, &t, &[1, 2], &Stueck::Ganz)), "<p>Hallo</p>");
        assert_eq!(
            s(abschnitt(MAIL, &t, &[1, 2], &Stueck::Mime)),
            "Content-Type: text/html; charset=utf-8\r\nContent-Transfer-Encoding: quoted-printable\r\n\r\n"
        );
        assert_eq!(s(abschnitt(MAIL, &t, &[2], &Stueck::Ganz)), "QUJD");
        assert_eq!(t.kinder[1].parameter, vec![(b"name".to_vec(), b"a;b.pdf".to_vec())]);
        assert_eq!(t.kinder[1].disposition.as_ref().unwrap().0, b"attachment");
        assert_eq!(s(abschnitt(MAIL, &t, &[3], &Stueck::Ganz)), "From: carol@example.test\r\nSubject: Innen\r\n\r\nInnentext");
        assert_eq!(s(abschnitt(MAIL, &t, &[3], &Stueck::Kopf)), "From: carol@example.test\r\nSubject: Innen\r\n\r\n");
        assert_eq!(s(abschnitt(MAIL, &t, &[3], &Stueck::Text)), "Innentext");
        assert_eq!(s(abschnitt(MAIL, &t, &[3, 1], &Stueck::Ganz)), "Innentext");
        assert!(abschnitt(MAIL, &t, &[4], &Stueck::Ganz).is_none());
        assert!(abschnitt(MAIL, &t, &[1, 1, 1], &Stueck::Ganz).is_none());
        assert!(abschnitt(MAIL, &t, &[2], &Stueck::Kopf).is_none());
        assert_eq!(abschnitt(MAIL, &t, &[], &Stueck::Ganz).unwrap(), MAIL);
        assert!(s(abschnitt(MAIL, &t, &[], &Stueck::Text)).starts_with("Vorspann\r\n--g1"));
        let namen = vec![b"subject".to_vec(), b"TO".to_vec()];
        assert_eq!(
            s(abschnitt(MAIL, &t, &[], &Stueck::KopfFelder(&namen, false))),
            "To: alice@example.test\r\nSubject: Test\r\n mit Umbruch\r\n\r\n"
        );
        assert!(!s(abschnitt(MAIL, &t, &[], &Stueck::KopfFelder(&namen, true))).contains("Subject"));
    }

    #[test]
    fn einfache_mail_hat_teil_1() {
        let roh = b"Subject: x\r\n\r\nHallo\r\n";
        let t = zerlegen(roh);
        assert_eq!((t.typ.as_str(), t.subtyp.as_str()), ("text", "plain"));
        assert_eq!(s(abschnitt(roh, &t, &[1], &Stueck::Ganz)), "Hallo\r\n");
        assert_eq!(s(abschnitt(roh, &t, &[], &Stueck::Kopf)), "Subject: x\r\n\r\n");
        assert!(abschnitt(roh, &t, &[2], &Stueck::Ganz).is_none());
        assert_eq!(zeilen(roh, t.inhalt.clone()), 1);
        // Ohne Leerzeile: alles ist Kopf.
        let t = zerlegen(b"Subject: x\r\n");
        assert_eq!(t.inhalt.len(), 0);
    }

    #[test]
    fn kaputte_mails_stuerzen_nicht_ab() {
        for roh in [&b""[..], b"\r\n", b"Content-Type: multipart/mixed; boundary=x\r\n\r\n--x", b"Content-Type: multipart/mixed\r\n\r\n--\r\n",
                    b"Content-Type: /\r\n\r\nx", b":\r\n \r\n", b"Content-Type: multipart/mixed; boundary=\"\"\r\n\r\n----\r\n"] {
            let t = zerlegen(roh);
            let _ = abschnitt(roh, &t, &[1], &Stueck::Ganz);
            let _ = umschlag(roh, t.kopf.clone());
        }
        // Tief verschachtelt: die Tiefe ist begrenzt.
        let mut tief = Vec::new();
        for _ in 0..200 {
            tief.extend_from_slice(b"Content-Type: message/rfc822\r\n\r\n");
        }
        let mut t = &zerlegen(&tief);
        let mut n = 0;
        while let Some(m) = &t.nachricht {
            t = m;
            n += 1;
        }
        assert_eq!(n, MAX_TIEFE);
    }

    #[test]
    fn adressen_lesen() {
        let a = adressen(b"Bob <bob@example.test>, \"Meier, Eva\" <eva@example.test>, carol@example.test (Carol), <d@example.test>");
        assert_eq!(a.len(), 4);
        assert_eq!(a[0], Adr { name: Some(b"Bob".to_vec()), lokal: b"bob".to_vec(), host: b"example.test".to_vec() });
        assert_eq!(a[1].name.as_deref(), Some(&b"Meier, Eva"[..]));
        assert_eq!((a[2].name.clone(), a[2].lokal.clone()), (None, b"carol".to_vec()));
        assert_eq!(a[3].name, None);
        assert_eq!(adressen(b"Liste: a@example.test, b@example.test;").len(), 2);
        assert!(adressen(b"").is_empty());
    }

    #[test]
    fn umschlag_und_message_id() {
        let t = zerlegen(MAIL);
        let u = umschlag(MAIL, t.kopf.clone());
        assert_eq!(u.betreff.as_deref(), Some(&b"Test mit Umbruch"[..]));
        assert_eq!(u.von[0].lokal, b"bob");
        assert_eq!(u.absender, u.von);
        assert_eq!(message_id(MAIL).as_deref(), Some("m1@example.test"));
        assert_eq!(message_id(b"Subject: x\r\n\r\nMessage-ID: <im-text@example.test>\r\n"), None);
    }
}
