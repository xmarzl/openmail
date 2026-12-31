//! Lokaler SMTP-Dienst zum Einreichen (RFC 5321, Teilmenge): EHLO/HELO, AUTH PLAIN, AUTH LOGIN, MAIL, RCPT, DATA, RSET, NOOP, QUIT.
//! Die Mail geht per JMAP (Upload, Email/import, EmailSubmission/set) an den Server.

use std::io::{self, BufRead, BufReader, Read, Write};
use std::net::TcpStream;
use std::time::Duration;

use base64::Engine;
use base64::engine::general_purpose::STANDARD;
use kern::Fehler;

use crate::{Dienst, melde, mime};

const MAX_ZEILE: u64 = 1000;
const MAX_MAIL: usize = 25 * 1024 * 1024;
const MAX_EMPFAENGER: usize = 100;
const MAX_FEHLVERSUCHE: u32 = 3;

pub fn verbindung(s: TcpStream, d: &Dienst) -> io::Result<()> {
    s.set_read_timeout(Some(Duration::from_secs(5 * 60)))?;
    let mut w = s.try_clone()?;
    let mut r = BufReader::new(s);
    let mut angemeldet = false;
    let mut fehlversuche = 0;
    let mut von: Option<String> = None;
    let mut an: Vec<String> = Vec::new();
    w.write_all(b"220 127.0.0.1 mailbridge ESMTP bereit\r\n")?;
    loop {
        let Some(zeile) = naechste_zeile(&mut r, &mut w)? else { return Ok(()) };
        let Ok(zeile) = String::from_utf8(zeile) else {
            w.write_all(b"500 5.5.2 Zeile nicht lesbar\r\n")?;
            continue;
        };
        let (befehl, rest) = zeile.split_once(' ').unwrap_or((zeile.as_str(), ""));
        let antwort: String = match befehl.to_ascii_uppercase().as_str() {
            "EHLO" => format!("250-127.0.0.1\r\n250-AUTH PLAIN LOGIN\r\n250-8BITMIME\r\n250 SIZE {MAX_MAIL}"),
            "HELO" => "250 127.0.0.1".into(),
            "NOOP" => "250 2.0.0 OK".into(),
            "QUIT" => {
                w.write_all(b"221 2.0.0 Auf Wiedersehen\r\n")?;
                return Ok(());
            }
            "RSET" => {
                von = None;
                an.clear();
                "250 2.0.0 OK".into()
            }
            "AUTH" if angemeldet => "503 5.5.1 bereits angemeldet".into(),
            "AUTH" => {
                let mut teile = rest.split_whitespace();
                let verfahren = teile.next().unwrap_or("").to_ascii_uppercase();
                // `None`: abgebrochen. Sonst: Anmeldung richtig oder falsch.
                let ergebnis: Option<bool> = match verfahren.as_str() {
                    "PLAIN" => {
                        let antwort = match teile.next() {
                            Some(a) => a.to_owned(),
                            None => {
                                w.write_all(b"334 \r\n")?;
                                let Some(z) = naechste_zeile(&mut r, &mut w)? else { return Ok(()) };
                                String::from_utf8_lossy(&z).into_owned()
                            }
                        };
                        if antwort == "*" { None } else { Some(plain_pruefen(d, &antwort)) }
                    }
                    "LOGIN" => {
                        // AUTH LOGIN (Outlook): Benutzer und Passwort einzeln, je base64.
                        let benutzer = match teile.next() {
                            Some(a) => a.to_owned(),
                            None => {
                                w.write_all(b"334 VXNlcm5hbWU6\r\n")?;
                                let Some(z) = naechste_zeile(&mut r, &mut w)? else { return Ok(()) };
                                String::from_utf8_lossy(&z).into_owned()
                            }
                        };
                        if benutzer == "*" {
                            None
                        } else {
                            w.write_all(b"334 UGFzc3dvcmQ6\r\n")?;
                            let Some(z) = naechste_zeile(&mut r, &mut w)? else { return Ok(()) };
                            let passwort = String::from_utf8_lossy(&z).into_owned();
                            if passwort == "*" { None } else { Some(login_pruefen(d, &benutzer, &passwort)) }
                        }
                    }
                    _ => {
                        w.write_all(b"504 5.5.4 nur AUTH PLAIN oder AUTH LOGIN\r\n")?;
                        continue;
                    }
                };
                match ergebnis {
                    None => "501 5.0.0 abgebrochen".into(),
                    Some(true) => {
                        angemeldet = true;
                        "235 2.7.0 Anmeldung erfolgreich".into()
                    }
                    Some(false) => {
                        fehlversuche += 1;
                        melde!("SMTP: lokale Anmeldung abgelehnt");
                        std::thread::sleep(d.bremse.fehlversuch());
                        if fehlversuche >= MAX_FEHLVERSUCHE {
                            w.write_all(b"421 4.7.0 zu viele Fehlversuche\r\n")?;
                            return Ok(());
                        }
                        "535 5.7.8 Anmeldung abgelehnt".into()
                    }
                }
            }
            "MAIL" | "RCPT" | "DATA" if !angemeldet => "530 5.7.0 Anmeldung erforderlich".into(),
            "MAIL" => match pfad(rest, "FROM:") {
                Some(a) if !a.is_empty() => {
                    von = Some(a);
                    an.clear();
                    "250 2.1.0 OK".into()
                }
                _ => "501 5.1.7 Absender fehlt oder unlesbar".into(),
            },
            "RCPT" if von.is_none() => "503 5.5.1 zuerst MAIL".into(),
            "RCPT" if an.len() >= MAX_EMPFAENGER => "452 4.5.3 zu viele Empfaenger".into(),
            "RCPT" => match pfad(rest, "TO:") {
                Some(a) if !a.is_empty() => {
                    an.push(a);
                    "250 2.1.5 OK".into()
                }
                _ => "501 5.1.3 Empfaenger fehlt oder unlesbar".into(),
            },
            "DATA" if an.is_empty() => "503 5.5.1 zuerst RCPT".into(),
            "DATA" => {
                w.write_all(b"354 Mail senden, Ende mit <CRLF>.<CRLF>\r\n")?;
                let Some(mail) = daten_lesen(&mut r)? else { return Ok(()) };
                let absender = von.take().unwrap_or_default();
                let empfaenger = std::mem::take(&mut an);
                match mail {
                    None => "552 5.3.4 Mail zu gross".into(),
                    Some(mail) => match d.konto.senden(&absender, &empfaenger, &mail, mime::message_id(&mail).as_deref()) {
                        Ok(()) => "250 2.0.0 an den Server uebergeben".into(),
                        Err(e) => {
                            melde!("SMTP: Senden fehlgeschlagen: {e}");
                            if e == Fehler::Gesperrt {
                                d.gesperrt_aufraeumen();
                            }
                            fehler_antwort(&e)
                        }
                    },
                }
            }
            "STARTTLS" => "502 5.5.1 STARTTLS nicht verfuegbar".into(),
            _ => "502 5.5.2 Befehl nicht unterstuetzt".into(),
        };
        w.write_all(antwort.as_bytes())?;
        w.write_all(b"\r\n")?;
    }
}

/// Dauerhafte Ablehnung und Sperre: 5xx (Client wiederholt nicht). Netz- und Serverfehler: 451 (später erneut).
fn fehler_antwort(e: &Fehler) -> String {
    match e {
        Fehler::Gesperrt => format!("554 5.7.0 {e}"),
        Fehler::Abgelehnt(_) => format!("550 5.7.1 {}", ascii(&e.to_string())),
        _ => "451 4.3.0 Server nicht erreichbar oder Fehler am Server".into(),
    }
}

fn ascii(t: &str) -> String {
    t.chars().map(|c| if c.is_ascii_graphic() || c == ' ' { c } else { '?' }).collect()
}

/// Wie `zeile_lesen`. Eine überlange Zeile beantwortet sie mit 500 und beendet die Verbindung (`None`).
fn naechste_zeile<R: BufRead>(r: &mut R, w: &mut impl Write) -> io::Result<Option<Vec<u8>>> {
    match zeile_lesen(r) {
        Err(e) if e.kind() == io::ErrorKind::InvalidData => {
            w.write_all(b"500 5.5.2 Zeile zu lang\r\n")?;
            Ok(None)
        }
        z => z,
    }
}

/// Eine Zeile ohne CRLF. `None` bei Verbindungsende. Höchstens `MAX_ZEILE` Bytes werden gelesen;
/// fehlt bis dahin das Zeilenende, folgt ein Fehler `InvalidData` (kein unbegrenztes Puffern).
fn zeile_lesen<R: BufRead>(r: &mut R) -> io::Result<Option<Vec<u8>>> {
    let mut z = Vec::new();
    let n = r.by_ref().take(MAX_ZEILE).read_until(b'\n', &mut z)?;
    if n == 0 {
        return Ok(None);
    }
    if !z.ends_with(b"\n") {
        return Err(io::Error::new(io::ErrorKind::InvalidData, "Zeile zu lang"));
    }
    while z.last().is_some_and(|b| *b == b'\n' || *b == b'\r') {
        z.pop();
    }
    Ok(Some(z))
}

/// Liest DATA bis `<CRLF>.<CRLF>` und entfernt Punkt-Verdopplung. Außen `None` bei Verbindungsende,
/// innen `None`, wenn die Mail die Größengrenze überschreitet.
fn daten_lesen<R: BufRead>(r: &mut R) -> io::Result<Option<Option<Vec<u8>>>> {
    let mut mail = Vec::new();
    let mut zu_gross = false;
    loop {
        let mut z = Vec::new();
        if r.by_ref().take(MAX_MAIL as u64 + 2).read_until(b'\n', &mut z)? == 0 {
            return Ok(None);
        }
        if z == b".\r\n" || z == b".\n" {
            return Ok(Some(if zu_gross { None } else { Some(mail) }));
        }
        let z = z.strip_prefix(b".").unwrap_or(&z);
        if mail.len() + z.len() > MAX_MAIL {
            zu_gross = true;
            mail.clear();
        } else if !zu_gross {
            mail.extend_from_slice(z);
        }
    }
}

/// Adresse aus `FROM:<a@b> PARAM...` bzw. `TO:<a@b>`. Parameter wie SIZE werden ignoriert.
fn pfad(rest: &str, praefix: &str) -> Option<String> {
    let rest = rest.trim_start();
    if rest.len() < praefix.len() || !rest[..praefix.len()].eq_ignore_ascii_case(praefix) {
        return None;
    }
    let rest = rest[praefix.len()..].trim_start();
    let innen = rest.strip_prefix('<')?;
    let ende = innen.find('>')?;
    Some(innen[..ende].trim().to_owned())
}

/// SASL PLAIN (RFC 4616): `[authzid] NUL authcid NUL passwd`, base64.
fn plain_pruefen(d: &Dienst, antwort: &str) -> bool {
    let Ok(roh) = STANDARD.decode(antwort.trim()) else { return false };
    let teile: Vec<&[u8]> = roh.split(|b| *b == 0).collect();
    let [authz, authc, pw] = teile.as_slice() else { return false };
    (authz.is_empty() || authz.eq_ignore_ascii_case(authc)) && d.zugang.pruefen(authc, pw)
}

/// AUTH LOGIN: Benutzer und Passwort je base64.
fn login_pruefen(d: &Dienst, benutzer: &str, passwort: &str) -> bool {
    match (STANDARD.decode(benutzer.trim()), STANDARD.decode(passwort.trim())) {
        (Ok(b), Ok(p)) => d.zugang.pruefen(&b, &p),
        _ => d.zugang.pruefen(b"", b""),
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn ueberlange_zeile_wird_begrenzt_abgelehnt() {
        // 10 MB ohne Zeilenende: gelesen werden höchstens MAX_ZEILE Bytes, dann 500 und Ende.
        let lang = vec![b'A'; 10 * 1024 * 1024];
        let mut r = io::Cursor::new(lang);
        let mut w = Vec::new();
        assert!(naechste_zeile(&mut r, &mut w).unwrap().is_none());
        assert_eq!(w, b"500 5.5.2 Zeile zu lang\r\n");
        assert_eq!(r.position(), MAX_ZEILE);
        let mut r = io::Cursor::new(b"EHLO x\r\n".to_vec());
        assert_eq!(zeile_lesen(&mut r).unwrap().unwrap(), b"EHLO x");
    }

    #[test]
    fn daten_mit_punkt_verdopplung() {
        let mut r = io::Cursor::new(b"Subject: a\r\n\r\n..x\r\n.\r\n".to_vec());
        assert_eq!(daten_lesen(&mut r).unwrap().unwrap().unwrap(), b"Subject: a\r\n\r\n.x\r\n");
    }

    #[test]
    fn dauerhafte_fehler_sind_5xx() {
        assert!(fehler_antwort(&Fehler::Abgelehnt("Absender passt zu keiner Identitaet".into())).starts_with("550 "));
        assert!(fehler_antwort(&Fehler::Gesperrt).starts_with("554 "));
        assert!(fehler_antwort(&Fehler::Sonst("Netz".into())).starts_with("451 "));
    }

    #[test]
    fn pfad_lesen() {
        assert_eq!(pfad("FROM:<alice@example.test> SIZE=12", "FROM:").as_deref(), Some("alice@example.test"));
        assert_eq!(pfad("from: <a@b>", "FROM:").as_deref(), Some("a@b"));
        assert_eq!(pfad("TO:<bob@example.test>", "TO:").as_deref(), Some("bob@example.test"));
        assert_eq!(pfad("FROM:<>", "FROM:").as_deref(), Some(""));
        assert_eq!(pfad("TO:bob@example.test", "TO:"), None);
        assert_eq!(pfad("X", "FROM:"), None);
    }
}
