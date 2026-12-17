//! Lokaler IMAP-Dienst (Teilmenge von IMAP4rev1, nur lesend): CAPABILITY, NOOP, LOGOUT, LOGIN, LIST,
//! SELECT/EXAMINE INBOX, FETCH (ENVELOPE, FLAGS, UID, RFC822.SIZE, BODY[], BODY.PEEK[], RFC822, HEADER, TEXT), CLOSE.
//! Alles andere: NO (bekannt, nicht unterstützt) oder BAD (unlesbar oder falscher Zustand).
//! Parser und Kodierung: imap-codec.

use std::io::{self, Read, Write};
use std::net::TcpStream;
use std::num::NonZeroU32;
use std::sync::atomic::{AtomicU32, Ordering};
use std::time::Duration;

use imap_codec::imap_types::IntoStatic;
use imap_codec::encode::Encoder;
use imap_codec::fragmentizer::{FragmentInfo, Fragmentizer, LiteralAnnouncement};
use imap_codec::imap_types::command::{Command, CommandBody};
use imap_codec::imap_types::core::{LiteralMode, NString, QuotedChar, Tag, Vec1};
use imap_codec::imap_types::envelope::{Address, Envelope};
use imap_codec::imap_types::fetch::{MacroOrMessageDataItemNames, MessageDataItem, MessageDataItemName, Section};
use imap_codec::imap_types::flag::{Flag, FlagFetch, FlagPerm};
use imap_codec::imap_types::mailbox::{ListMailbox, Mailbox};
use imap_codec::imap_types::response::{
    Capability, Code, Data, Greeting, Response, Status, StatusBody, StatusKind, Tagged,
};
use imap_codec::imap_types::sequence::{SeqOrUid, Sequence, SequenceSet};
use imap_codec::{CommandCodec, GreetingCodec, ResponseCodec};
use kern::Fehler;
use kern::jmap::{Adresse, Mail};

use crate::Dienst;

const MAX_BEFEHL: u32 = 64 * 1024;
/// Vor LOGIN braucht kein Befehl mehr als Benutzername und Passwort.
const MAX_LITERAL_VOR_LOGIN: u32 = 1024;
const MAX_FEHLVERSUCHE: u32 = 3;

/// UIDVALIDITY ändert sich bei jedem SELECT: UIDs sind hier nur die Positionen und nicht dauerhaft.
static UIDVALIDITY: AtomicU32 = AtomicU32::new(0);

enum Zustand {
    NichtAngemeldet,
    Angemeldet,
    Ausgewaehlt(Vec<Mail>),
}

pub fn verbindung(mut s: TcpStream, d: &Dienst) -> io::Result<()> {
    s.set_read_timeout(Some(Duration::from_secs(30 * 60)))?;
    UIDVALIDITY
        .compare_exchange(0, startwert(), Ordering::SeqCst, Ordering::SeqCst)
        .ok();
    let gruss = Greeting::ok(None, "mailbridge IMAP bereit").expect("gueltiger Text");
    s.write_all(&GreetingCodec::default().encode(&gruss).dump())?;

    let mut frag = Fragmentizer::new(MAX_BEFEHL);
    let mut zustand = Zustand::NichtAngemeldet;
    let mut fehlversuche = 0;
    let mut puffer = [0u8; 8192];
    loop {
        let Some(info) = frag.progress() else {
            let n = s.read(&mut puffer)?;
            if n == 0 {
                return Ok(());
            }
            frag.enqueue_bytes(&puffer[..n]);
            continue;
        };
        if let FragmentInfo::Line {
            announcement: Some(LiteralAnnouncement { mode: LiteralMode::Sync, length }),
            ..
        } = info
        {
            let vor_login = matches!(zustand, Zustand::NichtAngemeldet);
            if frag.is_max_message_size_exceeded() || (vor_login && length > MAX_LITERAL_VOR_LOGIN) {
                // Literal ablehnen: der Client sendet die Daten dann nicht.
                let tag = frag.decode_tag().map(|t| t.into_static());
                frag.skip_message();
                antwort(&mut s, status(tag.as_ref(), StatusKind::Bad, "Befehl zu lang"))?;
            } else {
                s.write_all(b"+ OK\r\n")?;
            }
            continue;
        }
        if !frag.is_message_complete() {
            continue;
        }
        let ende = match frag.decode_message(&CommandCodec::default()) {
            Ok(befehl) => befehl_ausfuehren(&mut s, d, &mut zustand, &mut fehlversuche, befehl)?,
            Err(_) => {
                antwort(&mut s, status(frag.decode_tag().as_ref(), StatusKind::Bad, "Befehl nicht lesbar"))?;
                false
            }
        };
        if ende {
            return Ok(());
        }
    }
}

fn startwert() -> u32 {
    let sek = std::time::SystemTime::now()
        .duration_since(std::time::UNIX_EPOCH)
        .map(|d| d.as_secs())
        .unwrap_or(1);
    (sek as u32).max(1)
}

fn antwort(s: &mut TcpStream, r: Response) -> io::Result<()> {
    s.write_all(&ResponseCodec::default().encode(&r).dump())
}

fn status(tag: Option<&Tag>, kind: StatusKind, text: &str) -> Response<'static> {
    status_code(tag, kind, None, text)
}

fn status_code(tag: Option<&Tag>, kind: StatusKind, code: Option<Code<'static>>, text: &str) -> Response<'static> {
    let body = StatusBody { kind, code, text: text.to_owned().try_into().expect("ASCII-Text ohne Zeilenumbruch") };
    let tag = tag.map(|t| Tag::try_from(t.as_ref().to_owned()).expect("Tag bleibt gueltig"));
    Response::Status(match tag {
        Some(tag) => Status::Tagged(Tagged { tag, body }),
        None => Status::Untagged(body),
    })
}

/// Gibt `true` zurück, wenn die Verbindung enden soll.
fn befehl_ausfuehren(
    s: &mut TcpStream,
    d: &Dienst,
    zustand: &mut Zustand,
    fehlversuche: &mut u32,
    befehl: Command,
) -> io::Result<bool> {
    let tag = Some(befehl.tag.clone());
    let ok = |text: &str| status(tag.as_ref(), StatusKind::Ok, text);
    let no = |text: &str| status(tag.as_ref(), StatusKind::No, text);
    let bad = |text: &str| status(tag.as_ref(), StatusKind::Bad, text);

    match (befehl.body, &*zustand) {
        (CommandBody::Capability, _) => {
            antwort(s, Response::Data(Data::Capability(Vec1::from(Capability::Imap4Rev1))))?;
            antwort(s, ok("CAPABILITY fertig"))?;
        }
        (CommandBody::Noop, _) => antwort(s, ok("NOOP fertig"))?,
        (CommandBody::Logout, _) => {
            antwort(s, Response::Status(Status::bye(None, "mailbridge beendet die Verbindung").expect("Text")))?;
            antwort(s, ok("LOGOUT fertig"))?;
            return Ok(true);
        }
        (CommandBody::Login { username, password }, Zustand::NichtAngemeldet) => {
            if d.zugang.pruefen(username.as_ref(), password.declassify().as_ref()) {
                *zustand = Zustand::Angemeldet;
                antwort(s, ok("LOGIN fertig"))?;
            } else {
                *fehlversuche += 1;
                eprintln!("IMAP: lokale Anmeldung abgelehnt");
                std::thread::sleep(Duration::from_secs(1));
                antwort(s, no("Anmeldung abgelehnt"))?;
                if *fehlversuche >= MAX_FEHLVERSUCHE {
                    return Ok(true);
                }
            }
        }
        (CommandBody::Authenticate { .. }, Zustand::NichtAngemeldet) => {
            antwort(s, no("AUTHENTICATE nicht unterstuetzt, bitte LOGIN"))?
        }
        (CommandBody::Login { .. } | CommandBody::Authenticate { .. }, _) => antwort(s, bad("bereits angemeldet"))?,
        (_, Zustand::NichtAngemeldet) => antwort(s, bad("bitte zuerst LOGIN"))?,
        (CommandBody::List { reference, mailbox_wildcard }, _) => {
            let referenz_leer = match &reference {
                Mailbox::Inbox => false,
                Mailbox::Other(o) => o.as_ref().is_empty(),
            };
            let muster: &[u8] = match &mailbox_wildcard {
                ListMailbox::Token(t) => t.as_ref(),
                ListMailbox::String(t) => t.as_ref(),
            };
            let trenner = Some(QuotedChar::try_from('/').expect("Zeichen"));
            if muster.is_empty() {
                let wurzel = Mailbox::try_from("").expect("leerer Name");
                antwort(
                    s,
                    Response::Data(Data::List {
                        items: vec![imap_codec::imap_types::flag::FlagNameAttribute::Noselect],
                        delimiter: trenner,
                        mailbox: wurzel,
                    }),
                )?;
            } else if referenz_leer && (muster == b"*" || muster == b"%" || muster.eq_ignore_ascii_case(b"INBOX")) {
                antwort(s, Response::Data(Data::List { items: vec![], delimiter: trenner, mailbox: Mailbox::Inbox }))?;
            }
            antwort(s, ok("LIST fertig"))?;
        }
        (CommandBody::Select { mailbox, .. } | CommandBody::Examine { mailbox, .. }, _) => {
            if mailbox != Mailbox::Inbox {
                *zustand = Zustand::Angemeldet;
                antwort(s, no("nur INBOX verfuegbar"))?;
                return Ok(false);
            }
            match d.konto.posteingang() {
                Ok(mails) => {
                    let n = mails.len() as u32;
                    let uv = UIDVALIDITY.fetch_add(1, Ordering::SeqCst).max(1);
                    let flags = vec![Flag::Seen, Flag::Answered, Flag::Flagged, Flag::Draft];
                    antwort(s, Response::Data(Data::Flags(flags)))?;
                    antwort(s, Response::Data(Data::Exists(n)))?;
                    antwort(s, Response::Data(Data::Recent(0)))?;
                    antwort(s, status_code(None, StatusKind::Ok, Some(Code::uidvalidity(uv).expect("> 0")), "UIDs gelten nur fuer diese Auswahl"))?;
                    antwort(s, status_code(None, StatusKind::Ok, Some(Code::uidnext(n + 1).expect("> 0")), "naechste UID"))?;
                    antwort(s, status_code(None, StatusKind::Ok, Some(Code::PermanentFlags(Vec::<FlagPerm>::new())), "nur lesend"))?;
                    *zustand = Zustand::Ausgewaehlt(mails);
                    antwort(s, status_code(tag.as_ref(), StatusKind::Ok, Some(Code::ReadOnly), "SELECT fertig"))?;
                }
                Err(e) => {
                    *zustand = Zustand::Angemeldet;
                    server_fehler(s, tag.as_ref(), &e)?;
                }
            }
        }
        (CommandBody::Close, Zustand::Ausgewaehlt(_)) => {
            *zustand = Zustand::Angemeldet;
            antwort(s, ok("CLOSE fertig"))?;
        }
        (CommandBody::Fetch { sequence_set, macro_or_item_names, uid, .. }, Zustand::Ausgewaehlt(mails)) => {
            let namen = match macro_or_item_names {
                MacroOrMessageDataItemNames::Macro(m) => m.expand().into_iter().map(|n| n.into_static()).collect(),
                MacroOrMessageDataItemNames::MessageDataItemNames(n) => n,
            };
            if let Some(n) = namen.iter().find(|n| !unterstuetzt(n)) {
                antwort(s, no(&format!("FETCH-Element nicht unterstuetzt: {}", elementname(n))))?;
                return Ok(false);
            }
            for nr in nummern(&sequence_set, mails.len() as u32) {
                let mail = &mails[nr as usize - 1];
                match fetch_antwort(d, nr, mail, &namen, uid) {
                    Ok(r) => antwort(s, r)?,
                    Err(e) => return server_fehler(s, tag.as_ref(), &e).map(|_| false),
                }
            }
            antwort(s, ok("FETCH fertig"))?;
        }
        (CommandBody::Fetch { .. } | CommandBody::Close, _) => antwort(s, bad("zuerst SELECT INBOX"))?,
        (andere, _) => antwort(s, no(&format!("{} nicht unterstuetzt", andere.name())))?,
    }
    Ok(false)
}

fn server_fehler(s: &mut TcpStream, tag: Option<&Tag>, e: &Fehler) -> io::Result<()> {
    eprintln!("IMAP: Server-Zugriff fehlgeschlagen: {e}");
    let text = match e {
        Fehler::Gesperrt => e.to_string(),
        _ => "Server nicht erreichbar oder Fehler am Server".to_owned(),
    };
    antwort(s, status(tag, StatusKind::No, &text))
}

/// Nachrichtennummern aus der Sequenzmenge (UID = Nummer, `*` = letzte). Nur vorhandene Nummern.
fn nummern(menge: &SequenceSet, anzahl: u32) -> Vec<u32> {
    let wert = |x: &SeqOrUid| match x {
        SeqOrUid::Value(v) => v.get(),
        SeqOrUid::Asterisk => anzahl,
    };
    let mut aus: Vec<u32> = Vec::new();
    for seq in menge.0.as_ref() {
        let (a, b) = match seq {
            Sequence::Single(x) => (wert(x), wert(x)),
            Sequence::Range(x, y) => (wert(x).min(wert(y)), wert(x).max(wert(y))),
        };
        aus.extend(a.max(1)..=b.min(anzahl));
    }
    aus.sort_unstable();
    aus.dedup();
    aus
}

fn unterstuetzt(n: &MessageDataItemName) -> bool {
    match n {
        MessageDataItemName::Envelope
        | MessageDataItemName::Flags
        | MessageDataItemName::Uid
        | MessageDataItemName::Rfc822Size
        | MessageDataItemName::Rfc822
        | MessageDataItemName::Rfc822Header
        | MessageDataItemName::Rfc822Text => true,
        MessageDataItemName::BodyExt { section, .. } => {
            matches!(section, None | Some(Section::Header(None)) | Some(Section::Text(None)))
        }
        _ => false,
    }
}

fn elementname(n: &MessageDataItemName) -> &'static str {
    match n {
        MessageDataItemName::Body => "BODY",
        MessageDataItemName::BodyExt { .. } => "BODY[Teil]",
        MessageDataItemName::BodyStructure => "BODYSTRUCTURE",
        MessageDataItemName::InternalDate => "INTERNALDATE",
        _ => "dieses Element",
    }
}

fn fetch_antwort(d: &Dienst, nr: u32, mail: &Mail, namen: &[MessageDataItemName], uid: bool) -> kern::Ergebnis<Response<'static>> {
    let mut roh: Option<Vec<u8>> = None;
    let mut roh_laden = || -> kern::Ergebnis<Vec<u8>> {
        if roh.is_none() {
            roh = Some(d.konto.roh(&mail.blob_id)?);
        }
        Ok(roh.clone().unwrap_or_default())
    };
    let nz = NonZeroU32::new(nr).expect("Nummer ab 1");
    let mut items: Vec<MessageDataItem<'static>> = Vec::new();
    if uid && !namen.contains(&MessageDataItemName::Uid) {
        items.push(MessageDataItem::Uid(nz));
    }
    for n in namen {
        let item = match n {
            MessageDataItemName::Envelope => MessageDataItem::Envelope(umschlag(mail)),
            MessageDataItemName::Flags => MessageDataItem::Flags(markierungen(mail)),
            MessageDataItemName::Uid => MessageDataItem::Uid(nz),
            MessageDataItemName::Rfc822Size => MessageDataItem::Rfc822Size(mail.size.min(u32::MAX as u64) as u32),
            MessageDataItemName::Rfc822 => MessageDataItem::Rfc822(nstring(roh_laden()?)),
            MessageDataItemName::Rfc822Header => MessageDataItem::Rfc822Header(nstring(teilen(&roh_laden()?).0)),
            MessageDataItemName::Rfc822Text => MessageDataItem::Rfc822Text(nstring(teilen(&roh_laden()?).1)),
            MessageDataItemName::BodyExt { section, partial, .. } => {
                let alles = roh_laden()?;
                let teil = match section {
                    Some(Section::Header(None)) => teilen(&alles).0,
                    Some(Section::Text(None)) => teilen(&alles).1,
                    _ => alles,
                };
                let (teil, origin) = match partial {
                    Some((start, laenge)) => {
                        let a = (*start as usize).min(teil.len());
                        let e = a.saturating_add(laenge.get() as usize).min(teil.len());
                        (teil[a..e].to_vec(), Some(*start))
                    }
                    None => (teil, None),
                };
                MessageDataItem::BodyExt { section: section.clone().map(|x| x.into_static()), origin, data: nstring(teil) }
            }
            _ => unreachable!("vorher geprueft"),
        };
        items.push(item);
    }
    let items = Vec1::try_from(items).map_err(|_| kern::Fehler::Sonst("FETCH ohne Elemente".into()))?;
    Ok(Response::Data(Data::Fetch { seq: nz, items }))
}

/// Kopf (bis einschließlich Leerzeile) und Text einer Mail.
fn teilen(roh: &[u8]) -> (Vec<u8>, Vec<u8>) {
    let grenze = roh.windows(4).position(|w| w == b"\r\n\r\n").map(|p| p + 4).unwrap_or(roh.len());
    (roh[..grenze].to_vec(), roh[grenze..].to_vec())
}

fn nstring(daten: Vec<u8>) -> NString<'static> {
    // NUL-Bytes sind in IMAP-Literalen nicht erlaubt; dann bleibt das Feld leer (NIL).
    NString::try_from(daten).unwrap_or(NString::NIL)
}

fn text(t: &Option<String>) -> NString<'static> {
    t.as_ref().and_then(|t| NString::try_from(t.clone()).ok()).unwrap_or(NString::NIL)
}

fn adressen(a: &Option<Vec<Adresse>>) -> Vec<Address<'static>> {
    a.iter()
        .flatten()
        .map(|a| {
            let email = a.email.clone().unwrap_or_default();
            let (lokal, host) = email.rsplit_once('@').map(|(l, h)| (l.to_owned(), h.to_owned())).unwrap_or((email, String::new()));
            Address { name: text(&a.name), adl: NString::NIL, mailbox: text(&Some(lokal)), host: text(&Some(host)) }
        })
        .collect()
}

fn umschlag(m: &Mail) -> Envelope<'static> {
    let von = adressen(&m.from);
    let oder_von = |x: &Option<Vec<Adresse>>| {
        let a = adressen(x);
        if a.is_empty() { von.clone() } else { a }
    };
    let ids = |x: &Option<Vec<String>>| {
        let t = x.as_ref().filter(|v| !v.is_empty()).map(|v| v.iter().map(|i| format!("<{i}>")).collect::<Vec<_>>().join(" "));
        text(&t)
    };
    Envelope {
        date: text(&m.datum.as_ref().map(|d| d.trim().to_owned())),
        subject: text(&m.subject),
        sender: oder_von(&m.sender),
        reply_to: oder_von(&m.reply_to),
        from: von.clone(),
        to: adressen(&m.to),
        cc: adressen(&m.cc),
        bcc: adressen(&m.bcc),
        in_reply_to: ids(&m.in_reply_to),
        message_id: ids(&m.message_id),
    }
}

fn markierungen(m: &Mail) -> Vec<FlagFetch<'static>> {
    [("$seen", Flag::Seen), ("$answered", Flag::Answered), ("$flagged", Flag::Flagged), ("$draft", Flag::Draft)]
        .into_iter()
        .filter(|(k, _)| m.keywords.get(*k).copied().unwrap_or(false))
        .map(|(_, f)| FlagFetch::Flag(f))
        .collect()
}

#[cfg(test)]
mod tests {
    use super::*;

    fn menge(s: &str) -> SequenceSet {
        SequenceSet::try_from(s).unwrap()
    }

    #[test]
    fn nummern_aus_sequenz() {
        assert_eq!(nummern(&menge("1"), 3), vec![1]);
        assert_eq!(nummern(&menge("*"), 3), vec![3]);
        assert_eq!(nummern(&menge("2:*"), 3), vec![2, 3]);
        assert_eq!(nummern(&menge("1,3,1:2"), 3), vec![1, 2, 3]);
        assert_eq!(nummern(&menge("5"), 3), Vec::<u32>::new());
        assert_eq!(nummern(&menge("1:*"), 0), Vec::<u32>::new());
    }

    #[test]
    fn kopf_und_text() {
        let (k, t) = teilen(b"Subject: x\r\n\r\nHallo\r\n");
        assert_eq!(k, b"Subject: x\r\n\r\n");
        assert_eq!(t, b"Hallo\r\n");
    }

    #[test]
    fn umschlag_kodiert() {
        let m: Mail = serde_json::from_value(serde_json::json!({
            "id": "a", "blobId": "b", "size": 3, "subject": "Betreff 1",
            "from": [{"name": "Bob", "email": "bob@example.test"}],
            "to": [{"name": null, "email": "alice@example.test"}],
            "messageId": ["x@example.test"], "header:Date:asRaw": "Tue, 8 Dec 2026 12:00:00 +0000",
            "keywords": {"$seen": true}
        }))
        .unwrap();
        let r = Response::Data(Data::Fetch {
            seq: NonZeroU32::new(1).unwrap(),
            items: Vec1::try_from(vec![MessageDataItem::Envelope(umschlag(&m)), MessageDataItem::Flags(markierungen(&m))]).unwrap(),
        });
        let aus = String::from_utf8(ResponseCodec::default().encode(&r).dump()).unwrap();
        assert_eq!(
            aus,
            "* 1 FETCH (ENVELOPE (\"Tue, 8 Dec 2026 12:00:00 +0000\" \"Betreff 1\" ((\"Bob\" NIL \"bob\" \"example.test\")) \
             ((\"Bob\" NIL \"bob\" \"example.test\")) ((\"Bob\" NIL \"bob\" \"example.test\")) \
             ((NIL NIL \"alice\" \"example.test\")) NIL NIL NIL \"<x@example.test>\") FLAGS (\\Seen))\r\n"
        );
    }
}
