//! Lokaler IMAP-Dienst (IMAP4rev1 mit IDLE, UIDPLUS, MOVE, SPECIAL-USE, CHILDREN, UNSELECT, NAMESPACE, ID).
//! Befehle liest `imap-codec`. Die Antworten schreibt die Bridge selbst (`ausgabe.rs`).
//! Jede Verbindung hat einen eigenen Thread und ein eigenes Bild des ausgewählten Ordners.
//! Änderungen am Server werden bei NOOP, CHECK und während IDLE abgeholt und gemeldet.

use std::collections::{HashMap, HashSet};
use std::io::{self, BufWriter, Read, Write};
use std::net::TcpStream;
use std::time::{Duration, Instant};

use imap_codec::fragmentizer::{FragmentInfo, Fragmentizer, LiteralAnnouncement};
use imap_codec::imap_types::auth::{AuthMechanism, AuthenticateData};
use imap_codec::imap_types::command::{Command, CommandBody};
use imap_codec::imap_types::core::{Charset, LiteralMode};
use imap_codec::imap_types::extensions::binary::LiteralOrLiteral8;
use imap_codec::imap_types::fetch::{MacroOrMessageDataItemNames, MessageDataItemName, Part, Section};
use imap_codec::imap_types::flag::{Flag, StoreResponse, StoreType};
use imap_codec::imap_types::mailbox::{ListMailbox, Mailbox};
use imap_codec::imap_types::search::SearchKey;
use imap_codec::imap_types::sequence::{SeqOrUid, Sequence, SequenceSet};
use imap_codec::imap_types::status::StatusDataItemName;
use imap_codec::{AuthenticateDataCodec, CommandCodec, IdleDoneCodec};
use kern::Fehler;
use kern::jmap::{Leicht, Mail, Neu};
use serde_json::{Value, json};

use crate::ausgabe;
use crate::mime::{self, Stueck, Teil};
use crate::ordner::{self, Eintrag as OrdnerEintrag, TRENNER};
use crate::{Dienst, melde, suche, utf7};

/// Größter Befehl samt Literalen (APPEND einer Mail).
const MAX_BEFEHL: u32 = 30 * 1024 * 1024;
const MAX_LITERAL: u32 = 26 * 1024 * 1024;
/// Vor der Anmeldung braucht kein Befehl mehr als Benutzername und Passwort.
const MAX_LITERAL_VOR_LOGIN: u32 = 1024;
const MAX_EINGABE_VOR_LOGIN: usize = 16 * 1024;
const MAX_FEHLVERSUCHE: u32 = 3;
const MAX_UNLESBAR: u32 = 20;
/// IMAP verlangt mindestens 30 Minuten bis zum automatischen Abmelden.
const RUHE: Duration = Duration::from_secs(30 * 60);
/// Abstand, in dem IDLE den Server nach Änderungen fragt.
const IDLE_TAKT: Duration = Duration::from_secs(5);
const FAEHIGKEITEN: &str = "IMAP4rev1 AUTH=PLAIN IDLE UIDPLUS MOVE SPECIAL-USE CHILDREN UNSELECT NAMESPACE ID";
const ERLAUBTE_FLAGS: &str = "\\Answered \\Flagged \\Deleted \\Seen \\Draft";

/// Eine Mail im ausgewählten Ordner.
pub struct Eintrag {
    pub uid: u32,
    pub m: Leicht,
}

struct Auswahl {
    ordner_id: String,
    nur_lesen: bool,
    /// Nach UID aufsteigend. Die Nachrichtennummer ist die Position plus 1.
    mails: Vec<Eintrag>,
    /// JMAP-Stand der Mails beim letzten Abgleich.
    stand: String,
}

/// Zuletzt geladene Mail im Rohformat samt Zerlegung. Spart Downloads, wenn ein Programm Teile einzeln holt.
struct Zwischen {
    blob: String,
    roh: Vec<u8>,
    baum: Teil,
}

enum Modus {
    Befehl,
    Auth(String),
    Idle(String, Instant),
}

enum Folge {
    Weiter,
    Ende,
    Auth(String),
    Idle(String),
}

/// Fehler eines Befehls. `Nein` und `Schlecht` gehen als NO und BAD an das Mail-Programm.
enum F {
    Io(io::Error),
    Kern(Fehler),
    Nein(String),
    Schlecht(String),
}

impl From<io::Error> for F {
    fn from(e: io::Error) -> Self {
        F::Io(e)
    }
}

impl From<Fehler> for F {
    fn from(e: Fehler) -> Self {
        F::Kern(e)
    }
}

type R<T> = Result<T, F>;

fn nein<T>(text: &str) -> R<T> {
    Err(F::Nein(text.to_owned()))
}

struct Sitzung<'a> {
    d: &'a Dienst,
    aus: BufWriter<TcpStream>,
    angemeldet: bool,
    fehlversuche: u32,
    auswahl: Option<Auswahl>,
    zwischen: Option<Zwischen>,
}

fn zeit_abgelaufen(e: &io::Error) -> bool {
    matches!(e.kind(), io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut)
}

pub fn verbindung(s: TcpStream, d: &Dienst) -> io::Result<()> {
    s.set_read_timeout(Some(RUHE))?;
    s.set_write_timeout(Some(Duration::from_secs(300)))?;
    let mut leser = s.try_clone()?;
    let mut si = Sitzung { d, aus: BufWriter::new(s), angemeldet: false, fehlversuche: 0, auswahl: None, zwischen: None };
    si.zeile(&format!("* OK [CAPABILITY {FAEHIGKEITEN}] mailbridge IMAP bereit"))?;

    let mut frag = Fragmentizer::new(MAX_BEFEHL);
    let mut modus = Modus::Befehl;
    let mut offen = 0usize;
    let mut unlesbar = 0u32;
    let mut puffer = [0u8; 16 * 1024];
    loop {
        let Some(info) = frag.progress() else {
            si.aus.flush()?;
            match leser.read(&mut puffer) {
                Ok(0) => return Ok(()),
                Ok(n) => {
                    offen += n;
                    if !si.angemeldet && offen > MAX_EINGABE_VOR_LOGIN {
                        si.zeile("* BYE Eingabe vor der Anmeldung zu lang")?;
                        return si.aus.flush();
                    }
                    frag.enqueue_bytes(&puffer[..n]);
                }
                Err(e) if zeit_abgelaufen(&e) => {
                    let Modus::Idle(_, seit) = &modus else { return Ok(()) };
                    if seit.elapsed() > RUHE {
                        si.zeile("* BYE IDLE zu lange ohne DONE")?;
                        return si.aus.flush();
                    }
                    match si.aenderungen_melden() {
                        Ok(()) => {}
                        Err(F::Io(e)) => return Err(e),
                        Err(F::Kern(Fehler::Gesperrt)) => {
                            si.gesperrt();
                            si.zeile("* BYE Geraet gesperrt oder abgemeldet")?;
                            return si.aus.flush();
                        }
                        // Vorübergehender Fehler: beim nächsten Takt erneut versuchen.
                        Err(_) => {}
                    }
                }
                Err(e) => return Err(e),
            }
            continue;
        };
        if let FragmentInfo::Line { announcement: Some(LiteralAnnouncement { mode, length }), .. } = info {
            let grenze = if si.angemeldet { MAX_LITERAL } else { MAX_LITERAL_VOR_LOGIN };
            let zu_gross = length > grenze || frag.is_max_message_size_exceeded();
            match (zu_gross, mode) {
                (true, LiteralMode::Sync) => {
                    // Literal ablehnen: das Programm sendet die Daten dann nicht.
                    let tag = frag.decode_tag().map(|t| t.as_ref().to_owned()).unwrap_or_else(|| "*".to_owned());
                    frag.skip_message();
                    offen = 0;
                    si.zeile(&format!("{tag} BAD Befehl zu lang"))?;
                }
                (true, LiteralMode::NonSync) => {
                    si.zeile("* BYE Befehl zu lang")?;
                    return si.aus.flush();
                }
                (false, LiteralMode::Sync) => {
                    si.aus.write_all(b"+ OK\r\n")?;
                    si.aus.flush()?;
                }
                (false, LiteralMode::NonSync) => {}
            }
            continue;
        }
        if !frag.is_message_complete() {
            continue;
        }
        offen = 0;
        let folge = match &modus {
            Modus::Befehl => match frag.decode_message(&CommandCodec::default()) {
                Ok(befehl) => {
                    unlesbar = 0;
                    si.befehl(befehl)?
                }
                Err(_) => {
                    unlesbar += 1;
                    let tag = frag.decode_tag().map(|t| t.as_ref().to_owned()).unwrap_or_else(|| "*".to_owned());
                    si.zeile(&format!("{tag} BAD Befehl nicht lesbar"))?;
                    if unlesbar >= MAX_UNLESBAR {
                        si.zeile("* BYE zu viele unlesbare Befehle")?;
                        Folge::Ende
                    } else {
                        Folge::Weiter
                    }
                }
            },
            Modus::Auth(tag) => {
                let tag = tag.clone();
                match frag.decode_message(&AuthenticateDataCodec::default()) {
                    Ok(AuthenticateData::Continue(daten)) => si.plain(&tag, daten.declassify())?,
                    _ => {
                        si.zeile(&format!("{tag} BAD Anmeldung abgebrochen"))?;
                        Folge::Weiter
                    }
                }
            }
            Modus::Idle(tag, _) => {
                let tag = tag.clone();
                leser.set_read_timeout(Some(RUHE))?;
                match frag.decode_message(&IdleDoneCodec::default()) {
                    Ok(_) => si.zeile(&format!("{tag} OK IDLE fertig"))?,
                    Err(_) => si.zeile(&format!("{tag} BAD DONE erwartet"))?,
                }
                Folge::Weiter
            }
        };
        modus = match folge {
            Folge::Weiter => Modus::Befehl,
            Folge::Ende => return si.aus.flush(),
            Folge::Auth(tag) => Modus::Auth(tag),
            Folge::Idle(tag) => {
                leser.set_read_timeout(Some(IDLE_TAKT))?;
                Modus::Idle(tag, Instant::now())
            }
        };
    }
}

fn ordnername(m: &Mailbox) -> String {
    match m {
        Mailbox::Inbox => "INBOX".to_owned(),
        Mailbox::Other(o) => utf7::dekodieren(o.inner().as_ref()),
    }
}

/// Nachrichtennummern aus der Menge (`*` = letzte). Nur vorhandene Nummern, aufsteigend.
pub fn nummern(menge: &SequenceSet, anzahl: u32) -> Vec<u32> {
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

/// Positionen der Mails, deren UID in der Menge liegt (`*` = höchste UID). Aufsteigend.
pub fn uid_stellen(menge: &SequenceSet, mails: &[Eintrag]) -> Vec<usize> {
    let hoechste = mails.last().map(|e| e.uid).unwrap_or(0);
    let wert = |x: &SeqOrUid| match x {
        SeqOrUid::Value(v) => v.get(),
        SeqOrUid::Asterisk => hoechste,
    };
    let mut aus: Vec<usize> = Vec::new();
    for seq in menge.0.as_ref() {
        let (a, b) = match seq {
            Sequence::Single(x) => (wert(x), wert(x)),
            Sequence::Range(x, y) => (wert(x).min(wert(y)), wert(x).max(wert(y))),
        };
        let von = mails.partition_point(|e| e.uid < a);
        let bis = mails.partition_point(|e| e.uid <= b);
        aus.extend(von..bis);
    }
    aus.sort_unstable();
    aus.dedup();
    aus
}

/// JMAP-Keyword zu einem IMAP-Flag. `None` für Flags, die sich nicht speichern lassen (z. B. \Recent).
fn keyword(f: &Flag) -> Option<String> {
    Some(match f {
        Flag::Seen => "$seen".to_owned(),
        Flag::Answered => "$answered".to_owned(),
        Flag::Flagged => "$flagged".to_owned(),
        Flag::Deleted => "$deleted".to_owned(),
        Flag::Draft => "$draft".to_owned(),
        Flag::Keyword(a) => {
            let k = a.inner().to_ascii_lowercase();
            if !ausgabe::ist_atom(&k) || k.contains(['/', '~']) {
                return None;
            }
            k
        }
        Flag::Extension(_) => return None,
    })
}

/// Maskiert einen Schlüssel für einen JMAP-Patch-Pfad (JSON-Zeiger, RFC 6901).
fn zeiger(s: &str) -> String {
    s.replace('~', "~0").replace('/', "~1")
}

fn teilpfad(p: &Part) -> Vec<u32> {
    p.0.as_ref().iter().map(|n| n.get()).collect()
}

fn pfadtext(p: &[u32]) -> String {
    p.iter().map(u32::to_string).collect::<Vec<_>>().join(".")
}

/// Name einer Kopfzeile, wie ihn JMAP als Eigenschaft annimmt.
fn kopfname_gueltig(n: &[u8]) -> bool {
    !n.is_empty() && n.len() <= 64 && n.iter().all(|b| b.is_ascii_alphanumeric() || *b == b'-' || *b == b'_')
}

/// Der Abschnitt so, wie er in der Antwort wiederholt wird, z. B. `1.2.MIME` oder `HEADER.FIELDS (From To)`.
fn abschnitt_text(s: &Option<Section>) -> Vec<u8> {
    let mit = |p: &Option<Part>, wort: &str| match p {
        Some(p) => format!("{}.{wort}", pfadtext(&teilpfad(p))),
        None => wort.to_owned(),
    };
    let felder = |p: &Option<Part>, wort: &str, namen: &[imap_codec::imap_types::core::AString]| {
        let mut aus = mit(p, wort).into_bytes();
        aus.extend_from_slice(b" (");
        for (i, n) in namen.iter().enumerate() {
            if i > 0 {
                aus.push(b' ');
            }
            let n: &[u8] = n.as_ref();
            if kopfname_gueltig(n) {
                aus.extend_from_slice(n);
            } else {
                ausgabe::zk(&mut aus, n);
            }
        }
        aus.push(b')');
        aus
    };
    match s {
        None => Vec::new(),
        Some(Section::Part(p)) => pfadtext(&teilpfad(p)).into_bytes(),
        Some(Section::Header(p)) => mit(p, "HEADER").into_bytes(),
        Some(Section::Text(p)) => mit(p, "TEXT").into_bytes(),
        Some(Section::Mime(p)) => format!("{}.MIME", pfadtext(&teilpfad(p))).into_bytes(),
        Some(Section::HeaderFields(p, n)) => felder(p, "HEADER.FIELDS", n.as_ref()),
        Some(Section::HeaderFieldsNot(p, n)) => felder(p, "HEADER.FIELDS.NOT", n.as_ref()),
    }
}

/// Schneidet den Abschnitt aus der Mail.
fn abschnitt_daten(z: &Zwischen, s: &Option<Section>) -> Option<Vec<u8>> {
    let namen = |n: &[imap_codec::imap_types::core::AString]| -> Vec<Vec<u8>> { n.iter().map(|a| a.as_ref().to_vec()).collect() };
    let pfad = |p: &Option<Part>| p.as_ref().map(teilpfad).unwrap_or_default();
    match s {
        None => mime::abschnitt(&z.roh, &z.baum, &[], &Stueck::Ganz),
        Some(Section::Part(p)) => mime::abschnitt(&z.roh, &z.baum, &teilpfad(p), &Stueck::Ganz),
        Some(Section::Header(p)) => mime::abschnitt(&z.roh, &z.baum, &pfad(p), &Stueck::Kopf),
        Some(Section::Text(p)) => mime::abschnitt(&z.roh, &z.baum, &pfad(p), &Stueck::Text),
        Some(Section::Mime(p)) => mime::abschnitt(&z.roh, &z.baum, &teilpfad(p), &Stueck::Mime),
        Some(Section::HeaderFields(p, n)) => mime::abschnitt(&z.roh, &z.baum, &pfad(p), &Stueck::KopfFelder(&namen(n.as_ref()), false)),
        Some(Section::HeaderFieldsNot(p, n)) => mime::abschnitt(&z.roh, &z.baum, &pfad(p), &Stueck::KopfFelder(&namen(n.as_ref()), true)),
    }
}

/// Kopfzeilen der Mail selbst, die sich ohne Download über JMAP holen lassen.
fn schnelle_kopfzeilen<'a>(n: &'a MessageDataItemName) -> Option<&'a [imap_codec::imap_types::core::AString<'a>]> {
    match n {
        MessageDataItemName::BodyExt { section: Some(Section::HeaderFields(None, namen)), .. }
            if namen.as_ref().iter().all(|a| kopfname_gueltig(a.as_ref())) =>
        {
            Some(namen.as_ref())
        }
        _ => None,
    }
}

fn braucht_roh(n: &MessageDataItemName) -> bool {
    match n {
        MessageDataItemName::Rfc822
        | MessageDataItemName::Rfc822Header
        | MessageDataItemName::Rfc822Text
        | MessageDataItemName::Body
        | MessageDataItemName::BodyStructure => true,
        MessageDataItemName::BodyExt { .. } => schnelle_kopfzeilen(n).is_none(),
        _ => false,
    }
}

fn setzt_gesehen(n: &MessageDataItemName) -> bool {
    matches!(n, MessageDataItemName::Rfc822 | MessageDataItemName::Rfc822Text | MessageDataItemName::BodyExt { peek: false, .. })
}

fn ausschnitt(daten: Vec<u8>, teil: &Option<(u32, std::num::NonZeroU32)>) -> (Vec<u8>, Option<u32>) {
    match teil {
        Some((start, laenge)) => {
            let a = (*start as usize).min(daten.len());
            let e = a.saturating_add(laenge.get() as usize).min(daten.len());
            (daten[a..e].to_vec(), Some(*start))
        }
        None => (daten, None),
    }
}

fn roh_holen<'c>(d: &Dienst, zwischen: &'c mut Option<Zwischen>, blob: &str) -> Result<Option<&'c Zwischen>, Fehler> {
    if zwischen.as_ref().is_none_or(|z| z.blob != blob) {
        *zwischen = None;
        match d.konto.roh(blob) {
            Ok(roh) => {
                let baum = mime::zerlegen(&roh);
                *zwischen = Some(Zwischen { blob: blob.to_owned(), roh, baum });
            }
            // Die Mail ist inzwischen gelöscht.
            Err(Fehler::Abgelehnt(_)) => return Ok(None),
            Err(e) => return Err(e),
        }
    }
    Ok(zwischen.as_ref())
}

impl Sitzung<'_> {
    fn zeile(&mut self, text: &str) -> io::Result<()> {
        self.aus.write_all(text.as_bytes())?;
        self.aus.write_all(b"\r\n")
    }

    /// Die Anmeldung am Server gilt nicht mehr: der Kern hat die Anmeldedaten gelöscht, hier folgt die UID-Zuordnung.
    fn gesperrt(&mut self) {
        self.auswahl = None;
        self.d.gesperrt_aufraeumen();
    }

    fn befehl(&mut self, befehl: Command) -> io::Result<Folge> {
        let tag = befehl.tag.as_ref().to_owned();
        match self.ausfuehren(&tag, befehl.body) {
            Ok(f) => Ok(f),
            Err(F::Io(e)) => Err(e),
            Err(F::Nein(t)) => self.zeile(&format!("{tag} NO {t}")).map(|_| Folge::Weiter),
            Err(F::Schlecht(t)) => self.zeile(&format!("{tag} BAD {t}")).map(|_| Folge::Weiter),
            Err(F::Kern(e)) => {
                melde!("IMAP: Server-Zugriff fehlgeschlagen: {e}");
                let text = match &e {
                    Fehler::Gesperrt => {
                        self.gesperrt();
                        e.to_string()
                    }
                    Fehler::Abgelehnt(_) => "vom Server abgelehnt".to_owned(),
                    _ => "Server nicht erreichbar oder Fehler am Server".to_owned(),
                };
                self.zeile(&format!("{tag} NO {text}")).map(|_| Folge::Weiter)
            }
        }
    }

    fn anmelden(&mut self, tag: &str, benutzer: &[u8], passwort: &[u8]) -> io::Result<Folge> {
        if self.d.zugang.pruefen(benutzer, passwort) {
            self.angemeldet = true;
            self.zeile(&format!("{tag} OK [CAPABILITY {FAEHIGKEITEN}] angemeldet"))?;
            return Ok(Folge::Weiter);
        }
        self.fehlversuche += 1;
        melde!("IMAP: lokale Anmeldung abgelehnt");
        self.aus.flush()?;
        std::thread::sleep(self.d.bremse.fehlversuch());
        if self.fehlversuche >= MAX_FEHLVERSUCHE {
            self.zeile(&format!("{tag} NO Anmeldung abgelehnt"))?;
            self.zeile("* BYE zu viele Fehlversuche")?;
            return Ok(Folge::Ende);
        }
        self.zeile(&format!("{tag} NO [AUTHENTICATIONFAILED] Anmeldung abgelehnt"))?;
        Ok(Folge::Weiter)
    }

    /// SASL PLAIN (RFC 4616): `[authzid] NUL authcid NUL passwd`.
    fn plain(&mut self, tag: &str, daten: &[u8]) -> io::Result<Folge> {
        let teile: Vec<&[u8]> = daten.split(|b| *b == 0).collect();
        match teile.as_slice() {
            [authz, authc, pw] if authz.is_empty() || authz.eq_ignore_ascii_case(authc) => self.anmelden(tag, authc, pw),
            _ => self.anmelden(tag, b"", b""),
        }
    }

    fn baum(&self) -> R<(Vec<OrdnerEintrag>, String)> {
        let (liste, stand) = self.d.konto.ordner()?;
        Ok((ordner::baum(liste), stand))
    }

    fn ausfuehren(&mut self, tag: &str, body: CommandBody) -> R<Folge> {
        match body {
            CommandBody::Capability => {
                self.zeile(&format!("* CAPABILITY {FAEHIGKEITEN}"))?;
                self.zeile(&format!("{tag} OK CAPABILITY fertig"))?;
            }
            CommandBody::Logout => {
                self.zeile("* BYE mailbridge beendet die Verbindung")?;
                self.zeile(&format!("{tag} OK LOGOUT fertig"))?;
                return Ok(Folge::Ende);
            }
            CommandBody::Id { .. } => {
                self.zeile("* ID (\"name\" \"mailbridge\")")?;
                self.zeile(&format!("{tag} OK ID fertig"))?;
            }
            CommandBody::Noop if !self.angemeldet => self.zeile(&format!("{tag} OK NOOP fertig"))?,
            CommandBody::Login { username, password } if !self.angemeldet => {
                return Ok(self.anmelden(tag, username.as_ref(), password.declassify().as_ref())?);
            }
            CommandBody::Authenticate { mechanism: AuthMechanism::Plain, initial_response } if !self.angemeldet => {
                return Ok(match initial_response {
                    Some(r) => self.plain(tag, r.declassify())?,
                    None => {
                        self.aus.write_all(b"+ \r\n")?;
                        Folge::Auth(tag.to_owned())
                    }
                });
            }
            CommandBody::Authenticate { .. } if !self.angemeldet => return nein("nur AUTHENTICATE PLAIN oder LOGIN"),
            CommandBody::Login { .. } | CommandBody::Authenticate { .. } => return Err(F::Schlecht("bereits angemeldet".into())),
            _ if !self.angemeldet => return Err(F::Schlecht("bitte zuerst anmelden".into())),
            CommandBody::Noop | CommandBody::Check => {
                self.aenderungen_melden()?;
                self.zeile(&format!("{tag} OK fertig"))?;
            }
            CommandBody::Namespace => {
                self.zeile(&format!("* NAMESPACE ((\"\" \"{TRENNER}\")) NIL NIL"))?;
                self.zeile(&format!("{tag} OK NAMESPACE fertig"))?;
            }
            CommandBody::Enable { .. } => {
                self.zeile("* ENABLED")?;
                self.zeile(&format!("{tag} OK nichts eingeschaltet"))?;
            }
            CommandBody::List { reference, mailbox_wildcard } => self.list(tag, &reference, &mailbox_wildcard, false)?,
            CommandBody::Lsub { reference, mailbox_wildcard } => self.list(tag, &reference, &mailbox_wildcard, true)?,
            CommandBody::Status { mailbox, item_names } => self.status(tag, &mailbox, &item_names)?,
            CommandBody::Select { mailbox } => self.select(tag, &mailbox, false)?,
            CommandBody::Examine { mailbox } => self.select(tag, &mailbox, true)?,
            CommandBody::Create { mailbox } => self.create(tag, &mailbox)?,
            CommandBody::Delete { mailbox } => self.delete(tag, &mailbox)?,
            CommandBody::Rename { from, to } => self.rename(tag, &from, &to)?,
            // Alle Ordner gelten als abonniert (LSUB zeigt alle). SUBSCRIBE ändert nichts.
            CommandBody::Subscribe { mailbox } => {
                let (baum, _) = self.baum()?;
                if ordner::finden(&baum, &ordnername(&mailbox)).is_none() {
                    return nein("Ordner nicht gefunden");
                }
                self.zeile(&format!("{tag} OK alle Ordner sind abonniert"))?;
            }
            CommandBody::Unsubscribe { .. } => return nein("Abbestellen nicht unterstuetzt: alle Ordner sind abonniert"),
            CommandBody::Append { mailbox, flags, date, message } => {
                let daten: &[u8] = match &message {
                    LiteralOrLiteral8::Literal(l) => l.data(),
                    LiteralOrLiteral8::Literal8(l) => &l.data,
                };
                let datum = date.map(|d| d.as_ref().naive_utc().format("%Y-%m-%dT%H:%M:%SZ").to_string());
                self.append(tag, &mailbox, &flags, datum.as_deref(), daten)?;
            }
            CommandBody::Idle => {
                self.aenderungen_melden()?;
                self.aus.write_all(b"+ idling\r\n")?;
                return Ok(Folge::Idle(tag.to_owned()));
            }
            CommandBody::Close => {
                if let Some(a) = &self.auswahl
                    && !a.nur_lesen
                {
                    self.expunge(None, true)?;
                }
                if self.auswahl.take().is_none() {
                    return Err(F::Schlecht("kein Ordner ausgewaehlt".into()));
                }
                self.zeile(&format!("{tag} OK CLOSE fertig"))?;
            }
            CommandBody::Unselect => {
                if self.auswahl.take().is_none() {
                    return Err(F::Schlecht("kein Ordner ausgewaehlt".into()));
                }
                self.zeile(&format!("{tag} OK UNSELECT fertig"))?;
            }
            CommandBody::Expunge => {
                self.schreibbar()?;
                self.expunge(None, false)?;
                self.zeile(&format!("{tag} OK EXPUNGE fertig"))?;
            }
            CommandBody::ExpungeUid { sequence_set } => {
                self.schreibbar()?;
                self.expunge(Some(&sequence_set), false)?;
                self.zeile(&format!("{tag} OK UID EXPUNGE fertig"))?;
            }
            CommandBody::Fetch { sequence_set, macro_or_item_names, uid } => {
                let namen: Vec<MessageDataItemName> = match &macro_or_item_names {
                    MacroOrMessageDataItemNames::Macro(m) => m.expand(),
                    MacroOrMessageDataItemNames::MessageDataItemNames(n) => n.clone(),
                };
                self.fetch(&sequence_set, &namen, uid)?;
                self.zeile(&format!("{tag} OK FETCH fertig"))?;
            }
            CommandBody::Store { sequence_set, kind, response, flags, uid } => {
                self.schreibbar()?;
                self.store(&sequence_set, &kind, matches!(response, StoreResponse::Silent), &flags, uid)?;
                self.zeile(&format!("{tag} OK STORE fertig"))?;
            }
            CommandBody::Search { charset, criteria, uid } => self.search(tag, &charset, criteria.as_ref(), uid)?,
            CommandBody::Copy { sequence_set, mailbox, uid } => self.copy(tag, &sequence_set, &mailbox, uid)?,
            CommandBody::Move { sequence_set, mailbox, uid } => {
                self.schreibbar()?;
                self.verschieben(tag, &sequence_set, &mailbox, uid)?;
            }
            andere => return nein(&format!("{} nicht unterstuetzt", andere.name())),
        }
        Ok(Folge::Weiter)
    }

    fn auswahl(&self) -> R<&Auswahl> {
        self.auswahl.as_ref().ok_or_else(|| F::Schlecht("kein Ordner ausgewaehlt".into()))
    }

    fn schreibbar(&self) -> R<()> {
        if self.auswahl()?.nur_lesen {
            return nein("Ordner ist nur lesend geoeffnet (EXAMINE)");
        }
        Ok(())
    }

    /// Positionen der gemeinten Mails in der Auswahl.
    fn stellen(&self, menge: &SequenceSet, uid: bool) -> R<Vec<usize>> {
        let a = self.auswahl()?;
        Ok(if uid {
            uid_stellen(menge, &a.mails)
        } else {
            nummern(menge, a.mails.len() as u32).into_iter().map(|n| n as usize - 1).collect()
        })
    }

    fn list(&mut self, tag: &str, bezug: &Mailbox, muster: &ListMailbox, lsub: bool) -> R<()> {
        let wort = if lsub { "LSUB" } else { "LIST" };
        let muster: &[u8] = match muster {
            ListMailbox::Token(t) => t.as_ref(),
            ListMailbox::String(t) => t.as_ref(),
        };
        if muster.is_empty() {
            self.zeile(&format!("* {wort} (\\Noselect) \"{TRENNER}\" \"\""))?;
            return Ok(self.zeile(&format!("{tag} OK {wort} fertig"))?);
        }
        let bezug = match bezug {
            Mailbox::Inbox => "INBOX".to_owned(),
            Mailbox::Other(o) => utf7::dekodieren(o.inner().as_ref()),
        };
        let muster = format!("{bezug}{}", utf7::dekodieren(muster));
        let (baum, _) = self.baum()?;
        for e in baum.iter().filter(|e| ordner::passt(&muster, &e.pfad)) {
            let mut z = format!("* {wort} (").into_bytes();
            if !lsub {
                z.extend_from_slice(if e.hat_kinder { b"\\HasChildren" } else { b"\\HasNoChildren" });
                if let Some(s) = ordner::sonderordner(e.ordner.role.as_deref()) {
                    z.push(b' ');
                    z.extend_from_slice(s.as_bytes());
                }
            }
            z.extend_from_slice(format!(") \"{TRENNER}\" ").as_bytes());
            ausgabe::zk(&mut z, utf7::kodieren(&e.pfad).as_bytes());
            z.extend_from_slice(b"\r\n");
            self.aus.write_all(&z)?;
        }
        Ok(self.zeile(&format!("{tag} OK {wort} fertig"))?)
    }

    fn status(&mut self, tag: &str, m: &Mailbox, posten: &[StatusDataItemName]) -> R<()> {
        let (baum, stand) = self.baum()?;
        let Some(e) = ordner::finden(&baum, &ordnername(m)) else { return nein("Ordner nicht gefunden") };
        let braucht_uids = posten.iter().any(|p| matches!(p, StatusDataItemName::UidNext | StatusDataItemName::UidValidity));
        if braucht_uids && !self.d.ordner_aktuell(&e.ordner.id, &stand) {
            // UIDNEXT stimmt nur, wenn alle Mails des Ordners schon eine UID haben.
            let ids = self.d.konto.mail_ids(&e.ordner.id, None)?;
            self.d.uids.abgleichen(&e.ordner.id, &ids);
            self.d.ordner_merken(&e.ordner.id, &stand);
        }
        let (uidvalidity, uidnext) = if braucht_uids { self.d.uids.stand(&e.ordner.id) } else { (0, 0) };
        let mut teile: Vec<String> = Vec::new();
        for p in posten {
            match p {
                StatusDataItemName::Messages => teile.push(format!("MESSAGES {}", e.ordner.total_emails)),
                StatusDataItemName::Recent => teile.push("RECENT 0".to_owned()),
                StatusDataItemName::UidNext => teile.push(format!("UIDNEXT {uidnext}")),
                StatusDataItemName::UidValidity => teile.push(format!("UIDVALIDITY {uidvalidity}")),
                StatusDataItemName::Unseen => teile.push(format!("UNSEEN {}", e.ordner.unread_emails)),
                _ => {}
            }
        }
        let mut z = b"* STATUS ".to_vec();
        ausgabe::zk(&mut z, utf7::kodieren(&e.pfad).as_bytes());
        z.extend_from_slice(format!(" ({})\r\n", teile.join(" ")).as_bytes());
        self.aus.write_all(&z)?;
        Ok(self.zeile(&format!("{tag} OK STATUS fertig"))?)
    }

    fn select(&mut self, tag: &str, m: &Mailbox, nur_lesen: bool) -> R<()> {
        self.auswahl = None;
        self.zwischen = None;
        let (baum, stand) = self.baum()?;
        let Some(e) = ordner::finden(&baum, &ordnername(m)) else { return nein("Ordner nicht gefunden") };
        let id = e.ordner.id.clone();
        let ids = self.d.konto.mail_ids(&id, None)?;
        let ab = self.d.uids.abgleichen(&id, &ids);
        self.d.ordner_merken(&id, &stand);
        let mut meta: HashMap<String, Leicht> = self.d.konto.leicht(&ids)?.into_iter().map(|l| (l.id.clone(), l)).collect();
        let mails: Vec<Eintrag> = ab.mails.into_iter().filter_map(|(uid, id)| meta.remove(&id).map(|m| Eintrag { uid, m })).collect();
        self.zeile(&format!("* FLAGS ({ERLAUBTE_FLAGS})"))?;
        self.zeile(&format!("* {} EXISTS", mails.len()))?;
        self.zeile("* 0 RECENT")?;
        if let Some(p) = mails.iter().position(|e| !e.m.keywords.get("$seen").copied().unwrap_or(false)) {
            self.zeile(&format!("* OK [UNSEEN {}] erste ungelesene Mail", p + 1))?;
        }
        self.zeile(&format!("* OK [UIDVALIDITY {}] UIDs bleiben gueltig", ab.uidvalidity))?;
        self.zeile(&format!("* OK [UIDNEXT {}] naechste UID", ab.uidnext))?;
        if nur_lesen {
            self.zeile("* OK [PERMANENTFLAGS ()] nur lesend")?;
        } else {
            self.zeile(&format!("* OK [PERMANENTFLAGS ({ERLAUBTE_FLAGS} \\*)] Markierungen werden gespeichert"))?;
        }
        self.auswahl = Some(Auswahl { ordner_id: id, nur_lesen, mails, stand });
        let art = if nur_lesen { "READ-ONLY" } else { "READ-WRITE" };
        Ok(self.zeile(&format!("{tag} OK [{art}] Ordner ausgewaehlt"))?)
    }

    /// Holt Änderungen vom Server und meldet sie für den ausgewählten Ordner: EXPUNGE, EXISTS, geänderte FLAGS.
    fn aenderungen_melden(&mut self) -> R<()> {
        let Some(a) = self.auswahl.as_mut() else { return Ok(()) };
        let neu = self.d.konto.geaendert(&a.stand)?;
        if neu.ids.is_empty() && !neu.alles {
            a.stand = neu.stand;
            return Ok(());
        }
        let ids = self.d.konto.mail_ids(&a.ordner_id, None)?;
        let ab = self.d.uids.abgleichen(&a.ordner_id, &ids);
        let bekannt: HashSet<&str> = a.mails.iter().map(|e| e.m.id.as_str()).collect();
        let holen: Vec<String> = ab
            .mails
            .iter()
            .filter(|(_, id)| neu.alles || neu.ids.contains(id) || !bekannt.contains(id.as_str()))
            .map(|(_, id)| id.clone())
            .collect();
        let mut frisch: HashMap<String, Leicht> = self.d.konto.leicht(&holen)?.into_iter().map(|l| (l.id.clone(), l)).collect();
        let bleibt: HashSet<u32> = ab.mails.iter().map(|(uid, _)| *uid).collect();
        let mut z = Vec::new();
        // Von hinten nach vorn, damit die gemeldeten Nummern stimmen.
        for i in (0..a.mails.len()).rev() {
            if !bleibt.contains(&a.mails[i].uid) {
                a.mails.remove(i);
                z.extend_from_slice(format!("* {} EXPUNGE\r\n", i + 1).as_bytes());
            }
        }
        let mut alt: HashMap<u32, Eintrag> = std::mem::take(&mut a.mails).into_iter().map(|e| (e.uid, e)).collect();
        let vorher = alt.len();
        let mut geaendert: Vec<u32> = Vec::new();
        for (uid, id) in ab.mails {
            match (alt.remove(&uid), frisch.remove(&id)) {
                (Some(e), Some(m)) => {
                    if ausgabe::flag_namen(&e.m.keywords) != ausgabe::flag_namen(&m.keywords) {
                        geaendert.push(uid);
                    }
                    a.mails.push(Eintrag { uid, m });
                }
                (Some(e), None) => a.mails.push(e),
                (None, Some(m)) => a.mails.push(Eintrag { uid, m }),
                // Zwischen den zwei Abfragen gelöscht: beim nächsten Abgleich ist sie weg.
                (None, None) => {}
            }
        }
        if a.mails.len() != vorher {
            z.extend_from_slice(format!("* {} EXISTS\r\n", a.mails.len()).as_bytes());
        }
        for uid in geaendert {
            if let Ok(i) = a.mails.binary_search_by_key(&uid, |e| e.uid) {
                z.extend_from_slice(format!("* {} FETCH (UID {uid} ", i + 1).as_bytes());
                ausgabe::flags(&mut z, &a.mails[i].m.keywords);
                z.extend_from_slice(b")\r\n");
            }
        }
        a.stand = neu.stand;
        self.aus.write_all(&z)?;
        Ok(())
    }

    /// Nach APPEND oder COPY in den gerade ausgewählten Ordner: die neue Mail sofort melden (EXISTS).
    fn offenen_ordner_nachziehen(&mut self, ordner: &str) -> R<()> {
        if self.auswahl.as_ref().is_some_and(|a| a.ordner_id == ordner) {
            self.aenderungen_melden()?;
        }
        Ok(())
    }

    fn fetch(&mut self, menge: &SequenceSet, namen: &[MessageDataItemName], uid: bool) -> R<()> {
        if namen.iter().any(|n| matches!(n, MessageDataItemName::Binary { .. } | MessageDataItemName::BinarySize { .. })) {
            return nein("BINARY nicht unterstuetzt");
        }
        let stellen = self.stellen(menge, uid)?;
        let d = self.d;
        let a = self.auswahl.as_mut().expect("geprueft in stellen");
        let will_umschlag = namen.contains(&MessageDataItemName::Envelope);
        let roh_noetig = namen.iter().any(braucht_roh);
        // Kopfzeilen, die ohne Download der Mail über JMAP kommen (nur wenn sonst nichts die ganze Mail braucht).
        let mut kopf_namen: Vec<String> = Vec::new();
        if !roh_noetig {
            for n in namen.iter().filter_map(schnelle_kopfzeilen).flatten() {
                let n = String::from_utf8_lossy(n.as_ref()).into_owned();
                if !kopf_namen.iter().any(|k| k.eq_ignore_ascii_case(&n)) {
                    kopf_namen.push(n);
                }
            }
        }
        let markiert = !a.nur_lesen && namen.iter().any(setzt_gesehen);
        let mut gesehen: Vec<(String, Value)> = Vec::new();
        for teil in stellen.chunks(50) {
            let ids: Vec<String> = teil.iter().map(|i| a.mails[*i].m.id.clone()).collect();
            let umschlaege: HashMap<String, Mail> = if will_umschlag {
                d.konto.mails(&ids)?.into_iter().map(|m| (m.id.clone(), m)).collect()
            } else {
                HashMap::new()
            };
            let koepfe = if kopf_namen.is_empty() { HashMap::new() } else { d.konto.kopfzeilen(&ids, &kopf_namen)? };
            'mail: for i in teil {
                let e = &mut a.mails[*i];
                let z = if roh_noetig {
                    match roh_holen(d, &mut self.zwischen, &e.m.blob_id)? {
                        Some(z) => Some(z),
                        None => continue 'mail,
                    }
                } else {
                    None
                };
                let mut flags_dabei = false;
                if markiert && !e.m.keywords.get("$seen").copied().unwrap_or(false) {
                    e.m.keywords.insert("$seen".to_owned(), true);
                    gesehen.push((e.m.id.clone(), json!({"keywords/$seen": true})));
                    flags_dabei = true;
                }
                let mut aus = format!("* {} FETCH (", i + 1).into_bytes();
                let anfang = aus.len();
                let neu = |aus: &mut Vec<u8>| {
                    if aus.len() > anfang {
                        aus.push(b' ');
                    }
                };
                if uid && !namen.contains(&MessageDataItemName::Uid) {
                    neu(&mut aus);
                    aus.extend_from_slice(format!("UID {}", e.uid).as_bytes());
                }
                for n in namen {
                    neu(&mut aus);
                    match n {
                        MessageDataItemName::Uid => aus.extend_from_slice(format!("UID {}", e.uid).as_bytes()),
                        MessageDataItemName::Flags => {
                            ausgabe::flags(&mut aus, &e.m.keywords);
                            flags_dabei = false;
                        }
                        MessageDataItemName::InternalDate => {
                            aus.extend_from_slice(format!("INTERNALDATE \"{}\"", ausgabe::internaldate(e.m.received_at.as_deref())).as_bytes())
                        }
                        MessageDataItemName::Rfc822Size => aus.extend_from_slice(format!("RFC822.SIZE {}", e.m.size).as_bytes()),
                        MessageDataItemName::Envelope => {
                            let Some(m) = umschlaege.get(&e.m.id) else { continue 'mail };
                            aus.extend_from_slice(b"ENVELOPE ");
                            ausgabe::umschlag(&mut aus, &ausgabe::umschlag_aus_jmap(m));
                        }
                        MessageDataItemName::BodyExt { section, partial, .. } => {
                            let daten = match (z, schnelle_kopfzeilen(n)) {
                                (Some(z), _) => abschnitt_daten(z, section),
                                (None, Some(gefragt)) => {
                                    let Some(zeilen) = koepfe.get(&e.m.id) else { continue 'mail };
                                    let mut k = Vec::new();
                                    for g in gefragt {
                                        let g = String::from_utf8_lossy(g.as_ref());
                                        for (nr, wert) in zeilen {
                                            if kopf_namen[*nr].eq_ignore_ascii_case(&g) {
                                                let wert = wert.trim_end_matches(['\r', '\n']);
                                                k.extend_from_slice(g.as_bytes());
                                                k.push(b':');
                                                if !wert.starts_with([' ', '\t']) {
                                                    k.push(b' ');
                                                }
                                                k.extend_from_slice(wert.as_bytes());
                                                k.extend_from_slice(b"\r\n");
                                            }
                                        }
                                    }
                                    k.extend_from_slice(b"\r\n");
                                    Some(k)
                                }
                                (None, None) => None,
                            };
                            aus.extend_from_slice(b"BODY[");
                            aus.extend_from_slice(&abschnitt_text(section));
                            aus.push(b']');
                            match daten {
                                Some(daten) => {
                                    let (daten, ab) = ausschnitt(daten, partial);
                                    if let Some(ab) = ab {
                                        aus.extend_from_slice(format!("<{ab}>").as_bytes());
                                    }
                                    aus.push(b' ');
                                    ausgabe::literal(&mut aus, &daten);
                                }
                                None => aus.extend_from_slice(b" NIL"),
                            }
                        }
                        MessageDataItemName::Rfc822 | MessageDataItemName::Rfc822Header | MessageDataItemName::Rfc822Text => {
                            let z = z.expect("roh_noetig");
                            let (wort, stueck) = match n {
                                MessageDataItemName::Rfc822 => ("RFC822", Stueck::Ganz),
                                MessageDataItemName::Rfc822Header => ("RFC822.HEADER", Stueck::Kopf),
                                _ => ("RFC822.TEXT", Stueck::Text),
                            };
                            aus.extend_from_slice(format!("{wort} ").as_bytes());
                            ausgabe::literal(&mut aus, &mime::abschnitt(&z.roh, &z.baum, &[], &stueck).unwrap_or_default());
                        }
                        MessageDataItemName::Body | MessageDataItemName::BodyStructure => {
                            let z = z.expect("roh_noetig");
                            let erweitert = matches!(n, MessageDataItemName::BodyStructure);
                            aus.extend_from_slice(if erweitert { b"BODYSTRUCTURE " } else { b"BODY " });
                            ausgabe::struktur(&mut aus, &z.roh, &z.baum, erweitert);
                        }
                        MessageDataItemName::Binary { .. } | MessageDataItemName::BinarySize { .. } => {}
                    }
                }
                if flags_dabei {
                    neu(&mut aus);
                    ausgabe::flags(&mut aus, &e.m.keywords);
                }
                aus.extend_from_slice(b")\r\n");
                self.aus.write_all(&aus)?;
            }
            self.aus.flush()?;
        }
        if !gesehen.is_empty() {
            d.konto.aktualisieren(&gesehen)?;
        }
        Ok(())
    }

    fn store(&mut self, menge: &SequenceSet, art: &StoreType, still: bool, flags: &[Flag], uid: bool) -> R<()> {
        let mut kw: Vec<String> = Vec::new();
        for f in flags {
            match keyword(f) {
                Some(k) => kw.push(k),
                None => return nein("diese Markierung laesst sich nicht speichern"),
            }
        }
        let stellen = self.stellen(menge, uid)?;
        let d = self.d;
        let a = self.auswahl.as_mut().expect("geprueft in stellen");
        let mut patches: Vec<(String, Value)> = Vec::new();
        let mut neu: HashMap<usize, HashMap<String, bool>> = HashMap::new();
        for i in &stellen {
            let alt = &a.mails[*i].m.keywords;
            let mut ziel: HashMap<String, bool> = alt.iter().filter(|(_, an)| **an).map(|(k, _)| (k.clone(), true)).collect();
            let patch = match art {
                StoreType::Replace => {
                    ziel = kw.iter().map(|k| (k.clone(), true)).collect();
                    json!({"keywords": ziel})
                }
                StoreType::Add => {
                    let mut p = serde_json::Map::new();
                    for k in &kw {
                        if ziel.insert(k.clone(), true).is_none() {
                            p.insert(format!("keywords/{}", zeiger(k)), Value::Bool(true));
                        }
                    }
                    Value::Object(p)
                }
                StoreType::Remove => {
                    let mut p = serde_json::Map::new();
                    for k in &kw {
                        if ziel.remove(k).is_some() {
                            p.insert(format!("keywords/{}", zeiger(k)), Value::Null);
                        }
                    }
                    Value::Object(p)
                }
            };
            let unveraendert = match art {
                StoreType::Replace => ausgabe::flag_namen(alt) == ausgabe::flag_namen(&ziel),
                _ => patch.as_object().is_some_and(|p| p.is_empty()),
            };
            if !unveraendert {
                patches.push((a.mails[*i].m.id.clone(), patch));
                neu.insert(*i, ziel);
            }
        }
        let nicht: HashSet<String> = d.konto.aktualisieren(&patches)?.into_iter().collect();
        let mut z = Vec::new();
        for i in stellen {
            let e = &mut a.mails[i];
            if nicht.contains(&e.m.id) {
                continue;
            }
            if let Some(k) = neu.remove(&i) {
                e.m.keywords = k;
            }
            if !still {
                z.extend_from_slice(format!("* {} FETCH (", i + 1).as_bytes());
                if uid {
                    z.extend_from_slice(format!("UID {} ", e.uid).as_bytes());
                }
                ausgabe::flags(&mut z, &e.m.keywords);
                z.extend_from_slice(b")\r\n");
            }
        }
        self.aus.write_all(&z)?;
        Ok(())
    }

    /// Entfernt Mails mit \Deleted aus dem Ordner (mit `nur`: nur diese UIDs).
    /// Liegt eine Mail noch in einem anderen Ordner, bleibt sie dort. Sonst wird sie am Server gelöscht.
    fn expunge(&mut self, nur: Option<&SequenceSet>, still: bool) -> R<()> {
        let d = self.d;
        let a = self.auswahl.as_mut().ok_or_else(|| F::Schlecht("kein Ordner ausgewaehlt".into()))?;
        let erlaubt: Option<HashSet<usize>> = nur.map(|m| uid_stellen(m, &a.mails).into_iter().collect());
        let stellen: Vec<usize> = (0..a.mails.len())
            .filter(|i| a.mails[*i].m.keywords.get("$deleted").copied().unwrap_or(false))
            .filter(|i| erlaubt.as_ref().is_none_or(|e| e.contains(i)))
            .collect();
        if stellen.is_empty() {
            return Ok(());
        }
        let ids: Vec<String> = stellen.iter().map(|i| a.mails[*i].m.id.clone()).collect();
        let wo = d.konto.ordner_der_mails(&ids)?;
        let (mut loeschen, mut austragen): (Vec<String>, Vec<(String, Value)>) = (Vec::new(), Vec::new());
        for id in &ids {
            match wo.get(id) {
                // Schon weg.
                None => {}
                Some(o) if o.iter().any(|x| *x != a.ordner_id) => {
                    let mut p = serde_json::Map::new();
                    p.insert(format!("mailboxIds/{}", zeiger(&a.ordner_id)), Value::Null);
                    p.insert("keywords/$deleted".to_owned(), Value::Null);
                    austragen.push((id.clone(), Value::Object(p)));
                }
                Some(_) => loeschen.push(id.clone()),
            }
        }
        let mut nicht: HashSet<String> = d.konto.zerstoeren(&loeschen)?.into_iter().collect();
        nicht.extend(d.konto.aktualisieren(&austragen)?);
        let mut z = Vec::new();
        for i in stellen.into_iter().rev() {
            if nicht.contains(&a.mails[i].m.id) {
                continue;
            }
            a.mails.remove(i);
            if !still {
                z.extend_from_slice(format!("* {} EXPUNGE\r\n", i + 1).as_bytes());
            }
        }
        self.aus.write_all(&z)?;
        if !nicht.is_empty() {
            return nein("einige Mails konnte der Server nicht loeschen");
        }
        Ok(())
    }

    fn ziel(&self, m: &Mailbox) -> R<OrdnerEintrag> {
        let (baum, _) = self.baum()?;
        match ordner::finden(&baum, &ordnername(m)) {
            Some(e) => Ok(e.clone()),
            None => nein("[TRYCREATE] Zielordner nicht gefunden"),
        }
    }

    /// COPY legt im Ziel eine eigene Mail an (Email/import aus demselben Blob), damit Markierungen getrennt bleiben.
    fn copy(&mut self, tag: &str, menge: &SequenceSet, m: &Mailbox, uid: bool) -> R<()> {
        let stellen = self.stellen(menge, uid)?;
        let ziel = self.ziel(m)?;
        let a = self.auswahl()?;
        let neu: Vec<Neu> = stellen
            .iter()
            .map(|i| {
                let l = &a.mails[*i].m;
                Neu {
                    blob: l.blob_id.clone(),
                    keywords: l.keywords.iter().filter(|(k, an)| **an && k.as_str() != "$deleted").map(|(k, _)| k.clone()).collect(),
                    empfangen: l.received_at.clone(),
                }
            })
            .collect();
        let quelle: Vec<u32> = stellen.iter().map(|i| a.mails[*i].uid).collect();
        let ergebnis = self.d.konto.importieren_viele(&ziel.ordner.id, &neu)?;
        let (mut von, mut ids) = (Vec::new(), Vec::new());
        for (uid, id) in quelle.iter().zip(ergebnis) {
            if let Some(id) = id {
                von.push(*uid);
                ids.push(id);
            }
        }
        if ids.len() < quelle.len() {
            return nein("einige Mails konnte der Server nicht kopieren");
        }
        let (uv, nach) = self.d.uids.vergeben(&ziel.ordner.id, &ids);
        self.offenen_ordner_nachziehen(&ziel.ordner.id)?;
        if von.is_empty() {
            return Ok(self.zeile(&format!("{tag} OK COPY fertig (nichts zu kopieren)"))?);
        }
        Ok(self.zeile(&format!("{tag} OK [COPYUID {uv} {} {}] COPY fertig", ausgabe::menge(&von), ausgabe::menge(&nach)))?)
    }

    /// MOVE hängt dieselbe Mail am Server in den Zielordner um.
    fn verschieben(&mut self, tag: &str, menge: &SequenceSet, m: &Mailbox, uid: bool) -> R<()> {
        let stellen = self.stellen(menge, uid)?;
        let ziel = self.ziel(m)?;
        let d = self.d;
        let a = self.auswahl.as_mut().expect("geprueft in stellen");
        if ziel.ordner.id == a.ordner_id {
            return nein("Quelle und Ziel sind derselbe Ordner");
        }
        let patches: Vec<(String, Value)> = stellen
            .iter()
            .map(|i| {
                let mut p = serde_json::Map::new();
                p.insert(format!("mailboxIds/{}", zeiger(&a.ordner_id)), Value::Null);
                p.insert(format!("mailboxIds/{}", zeiger(&ziel.ordner.id)), Value::Bool(true));
                p.insert("keywords/$deleted".to_owned(), Value::Null);
                (a.mails[*i].m.id.clone(), Value::Object(p))
            })
            .collect();
        let nicht: HashSet<String> = d.konto.aktualisieren(&patches)?.into_iter().collect();
        let bewegt: Vec<usize> = stellen.into_iter().filter(|i| !nicht.contains(&a.mails[*i].m.id)).collect();
        let von: Vec<u32> = bewegt.iter().map(|i| a.mails[*i].uid).collect();
        let ids: Vec<String> = bewegt.iter().map(|i| a.mails[*i].m.id.clone()).collect();
        let (uv, nach) = d.uids.vergeben(&ziel.ordner.id, &ids);
        let mut z = Vec::new();
        if !von.is_empty() {
            z.extend_from_slice(format!("* OK [COPYUID {uv} {} {}] verschoben\r\n", ausgabe::menge(&von), ausgabe::menge(&nach)).as_bytes());
        }
        for i in bewegt.into_iter().rev() {
            a.mails.remove(i);
            z.extend_from_slice(format!("* {} EXPUNGE\r\n", i + 1).as_bytes());
        }
        self.aus.write_all(&z)?;
        if !nicht.is_empty() {
            return nein("einige Mails konnte der Server nicht verschieben");
        }
        Ok(self.zeile(&format!("{tag} OK MOVE fertig"))?)
    }

    fn append(&mut self, tag: &str, m: &Mailbox, flags: &[Flag], datum: Option<&str>, daten: &[u8]) -> R<()> {
        let ziel = self.ziel(m)?;
        if daten.is_empty() {
            return nein("leere Mail");
        }
        let mut kw: Vec<String> = Vec::new();
        for f in flags {
            // Unbekannte Flags (z. B. \Recent) werden beim Ablegen still weggelassen.
            if let Some(k) = keyword(f)
                && !kw.contains(&k)
            {
                kw.push(k);
            }
        }
        // "Gesendet": Hat die Bridge dieselbe Mail schon beim Senden abgelegt, entsteht kein Doppel.
        let vorhanden = match (ziel.ordner.role.as_deref(), mime::message_id(daten)) {
            (Some("sent"), Some(mid)) => self.d.konto.mit_message_id(&ziel.ordner.id, &mid)?,
            _ => None,
        };
        let id = match vorhanden {
            Some(id) => id,
            None => {
                let blob = self.d.konto.hochladen(daten)?;
                self.d.konto.importieren(&blob, &ziel.ordner.id, &kw, datum)?
            }
        };
        let (uv, uids) = self.d.uids.vergeben(&ziel.ordner.id, &[id]);
        self.offenen_ordner_nachziehen(&ziel.ordner.id)?;
        Ok(self.zeile(&format!("{tag} OK [APPENDUID {uv} {}] APPEND fertig", uids[0]))?)
    }

    fn search(&mut self, tag: &str, zeichensatz: &Option<Charset>, kriterien: &[SearchKey], uid: bool) -> R<()> {
        if let Some(c) = zeichensatz {
            let name = match c {
                Charset::Atom(a) => a.inner().to_owned(),
                Charset::Quoted(q) => q.inner().to_owned(),
            };
            if !name.eq_ignore_ascii_case("utf-8") && !name.eq_ignore_ascii_case("us-ascii") {
                return nein("[BADCHARSET (UTF-8)] nur UTF-8");
            }
        }
        let a = self.auswahl()?;
        let mut treffer = vec![true; a.mails.len()];
        for k in kriterien {
            let r = suche::auswerten(&self.d.konto, &a.ordner_id, &a.mails, k, 0)?;
            treffer.iter_mut().zip(r).for_each(|(x, y)| *x &= y);
        }
        let zahlen: Vec<String> = treffer
            .iter()
            .enumerate()
            .filter(|(_, t)| **t)
            .map(|(i, _)| if uid { a.mails[i].uid.to_string() } else { (i + 1).to_string() })
            .collect();
        let z = if zahlen.is_empty() { "* SEARCH".to_owned() } else { format!("* SEARCH {}", zahlen.join(" ")) };
        self.zeile(&z)?;
        Ok(self.zeile(&format!("{tag} OK SEARCH fertig"))?)
    }

    /// Legt den Ordner samt fehlenden Eltern an.
    fn anlegen(&self, name: &str) -> R<String> {
        let name = ordner::normal(name);
        if name.is_empty() || name == "INBOX" || name.len() > 400 || name.chars().any(char::is_control) {
            return nein("Ordnername nicht erlaubt");
        }
        let (baum, _) = self.baum()?;
        if ordner::finden(&baum, &name).is_some() {
            return nein("[ALREADYEXISTS] Ordner gibt es schon");
        }
        let teile: Vec<&str> = name.split(TRENNER).collect();
        if teile.iter().any(|t| t.is_empty()) || teile.len() > 10 {
            return nein("Ordnername nicht erlaubt");
        }
        let mut eltern: Option<String> = None;
        let mut pfad = String::new();
        for t in teile {
            if !pfad.is_empty() {
                pfad.push(TRENNER);
            }
            pfad.push_str(t);
            eltern = Some(match ordner::finden(&baum, &pfad) {
                Some(e) => e.ordner.id.clone(),
                None => self.d.konto.ordner_anlegen(t, eltern.as_deref())?,
            });
        }
        Ok(eltern.expect("mindestens ein Teil"))
    }

    fn create(&mut self, tag: &str, m: &Mailbox) -> R<()> {
        self.anlegen(&ordnername(m))?;
        Ok(self.zeile(&format!("{tag} OK CREATE fertig"))?)
    }

    fn delete(&mut self, tag: &str, m: &Mailbox) -> R<()> {
        let (baum, _) = self.baum()?;
        let Some(e) = ordner::finden(&baum, &ordnername(m)) else { return nein("[NONEXISTENT] Ordner nicht gefunden") };
        if e.ordner.role.is_some() {
            return nein("Systemordner lassen sich nicht loeschen");
        }
        if e.hat_kinder {
            return nein("Ordner hat Unterordner");
        }
        self.d.konto.ordner_loeschen(&e.ordner.id)?;
        self.d.uids.ordner_vergessen(&e.ordner.id);
        if self.auswahl.as_ref().is_some_and(|a| a.ordner_id == e.ordner.id) {
            self.auswahl = None;
        }
        Ok(self.zeile(&format!("{tag} OK DELETE fertig"))?)
    }

    fn rename(&mut self, tag: &str, von: &Mailbox, nach: &Mailbox) -> R<()> {
        let (baum, _) = self.baum()?;
        let Some(e) = ordner::finden(&baum, &ordnername(von)) else { return nein("[NONEXISTENT] Ordner nicht gefunden") };
        if e.ordner.role.is_some() {
            return nein("Systemordner lassen sich nicht umbenennen");
        }
        let ziel = ordner::normal(&ordnername(nach));
        if ziel.is_empty() || ziel == "INBOX" || ziel.len() > 400 || ziel.chars().any(char::is_control) {
            return nein("Ordnername nicht erlaubt");
        }
        if ordner::finden(&baum, &ziel).is_some() {
            return nein("[ALREADYEXISTS] Ordner gibt es schon");
        }
        if ziel.starts_with(&format!("{}{TRENNER}", e.pfad)) {
            return nein("Ordner kann nicht in sich selbst verschoben werden");
        }
        let (eltern, blatt) = match ziel.rsplit_once(TRENNER) {
            Some((eltern, blatt)) if !blatt.is_empty() => {
                let id = match ordner::finden(&baum, eltern) {
                    Some(p) => p.ordner.id.clone(),
                    None => self.anlegen(eltern)?,
                };
                (Some(id), blatt)
            }
            Some(_) => return nein("Ordnername nicht erlaubt"),
            None => (None, ziel.as_str()),
        };
        self.d.konto.ordner_aendern(&e.ordner.id, blatt, eltern.as_deref())?;
        Ok(self.zeile(&format!("{tag} OK RENAME fertig"))?)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn menge(s: &str) -> SequenceSet {
        SequenceSet::try_from(s).unwrap()
    }

    fn mails(uids: &[u32]) -> Vec<Eintrag> {
        uids.iter()
            .map(|u| Eintrag {
                uid: *u,
                m: serde_json::from_value(json!({"id": format!("m{u}"), "blobId": "b", "size": 1})).unwrap(),
            })
            .collect()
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
    fn stellen_aus_uids() {
        let m = mails(&[2, 5, 9]);
        assert_eq!(uid_stellen(&menge("1:*"), &m), vec![0, 1, 2]);
        assert_eq!(uid_stellen(&menge("5"), &m), vec![1]);
        assert_eq!(uid_stellen(&menge("3:8"), &m), vec![1]);
        assert_eq!(uid_stellen(&menge("6,2"), &m), vec![0]);
        // Größer als die höchste UID: `n:*` meint mindestens die letzte Mail (RFC 3501).
        assert_eq!(uid_stellen(&menge("10:*"), &m), vec![2]);
        assert_eq!(uid_stellen(&menge("*"), &m), vec![2]);
        assert_eq!(uid_stellen(&menge("1:*"), &[]), Vec::<usize>::new());
    }

    #[test]
    fn flags_zu_keywords() {
        assert_eq!(keyword(&Flag::Seen).as_deref(), Some("$seen"));
        assert_eq!(keyword(&Flag::Deleted).as_deref(), Some("$deleted"));
        let f = Flag::Keyword("$Forwarded".try_into().unwrap());
        assert_eq!(keyword(&f).as_deref(), Some("$forwarded"));
        assert_eq!(keyword(&Flag::Keyword("a/b".try_into().unwrap())), None);
    }

    fn befehl(text: &str) -> CommandBody<'static> {
        use imap_codec::decode::Decoder;
        use imap_codec::imap_types::IntoStatic;
        let roh = format!("a {text}\r\n");
        let (_, c) = CommandCodec::default().decode(roh.as_bytes()).unwrap();
        c.body.into_static()
    }

    #[test]
    fn abschnitt_wird_wiederholt() {
        let CommandBody::Fetch { macro_or_item_names: MacroOrMessageDataItemNames::MessageDataItemNames(n), .. } =
            befehl("FETCH 1 (BODY.PEEK[HEADER.FIELDS (From To)] BODY[1.2.MIME] BODY[]<0.10> BODY[2.TEXT] BODY[HEADER.FIELDS.NOT (\"x y\")])")
        else {
            panic!("FETCH erwartet")
        };
        let texte: Vec<String> = n
            .iter()
            .map(|n| match n {
                MessageDataItemName::BodyExt { section, .. } => String::from_utf8(abschnitt_text(section)).unwrap(),
                _ => String::new(),
            })
            .collect();
        assert_eq!(texte, vec!["HEADER.FIELDS (From To)", "1.2.MIME", "", "2.TEXT", "HEADER.FIELDS.NOT (\"x y\")"]);
        assert!(schnelle_kopfzeilen(&n[0]).is_some() && !braucht_roh(&n[0]));
        assert!(braucht_roh(&n[1]) && braucht_roh(&n[4]));
        assert!(!setzt_gesehen(&n[0]) && setzt_gesehen(&n[1]));
    }

    #[test]
    fn teilbereich() {
        let n = |a, l| Some((a, std::num::NonZeroU32::new(l).unwrap()));
        assert_eq!(ausschnitt(b"0123456789".to_vec(), &n(2, 3)), (b"234".to_vec(), Some(2)));
        assert_eq!(ausschnitt(b"0123456789".to_vec(), &n(8, 100)), (b"89".to_vec(), Some(8)));
        assert_eq!(ausschnitt(b"0123456789".to_vec(), &n(50, 5)), (Vec::new(), Some(50)));
        assert_eq!(ausschnitt(b"01".to_vec(), &None), (b"01".to_vec(), None));
    }

    #[test]
    fn befehle_der_mail_programme_sind_lesbar() {
        // Abläufe, wie Apple Mail, Thunderbird und Outlook sie senden.
        for t in [
            "UID FETCH 1:* (UID RFC822.SIZE FLAGS BODY.PEEK[HEADER.FIELDS (From To Cc Bcc Subject Date Message-ID Priority X-Priority References Newsgroups In-Reply-To Content-Type Reply-To)])",
            "UID FETCH 5 (UID RFC822.SIZE BODY.PEEK[]<0.65536>)",
            "UID FETCH 1:* (INTERNALDATE UID RFC822.SIZE FLAGS BODY.PEEK[HEADER.FIELDS (date subject from to cc message-id in-reply-to references content-type x-priority x-uniform-type-identifier x-universally-unique-identifier list-id list-unsubscribe)])",
            "UID FETCH 7 (BODYSTRUCTURE BODY.PEEK[HEADER])",
            "UID FETCH 7 BODY.PEEK[1.2]",
            "UID STORE 3,5 +FLAGS.SILENT (\\Seen $Forwarded)",
            "UID SEARCH UID 1:* NOT DELETED",
            "UID SEARCH CHARSET UTF-8 OR SUBJECT \"x\" FROM \"y\" SINCE 1-Dec-2026",
            "LIST \"\" \"*\"",
            "LIST \"\" \"INBOX/%\"",
            "LSUB \"\" \"*\"",
            "STATUS \"Entw&APw-rfe\" (MESSAGES UIDNEXT UIDVALIDITY UNSEEN)",
            "UID MOVE 4 \"Trash\"",
            "UID COPY 4:6 Archive",
            "UID EXPUNGE 4",
            "APPEND Sent (\\Seen) \"08-Dec-2026 12:00:00 +0100\" {5}\r\nabcde",
            "NAMESPACE",
            "ID (\"name\" \"Thunderbird\" \"version\" \"140.0\")",
            "ID NIL",
            "IDLE",
            "AUTHENTICATE PLAIN",
            "UNSELECT",
            "ENABLE UTF8=ACCEPT",
        ] {
            let _ = befehl(t);
        }
    }

    #[test]
    fn append_datum_wird_utc() {
        let CommandBody::Append { date: Some(d), .. } = befehl("APPEND Sent \"08-Dec-2026 12:00:00 +0100\" {1}\r\nx") else { panic!() };
        assert_eq!(d.as_ref().naive_utc().format("%Y-%m-%dT%H:%M:%SZ").to_string(), "2026-12-08T11:00:00Z");
    }
}
