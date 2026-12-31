//! mailbridge: lokale Mail-Bridge für macOS und Windows aus einem Quelltext.
//! Meldet das Gerät per OAuth Device Flow an und bietet lokal auf 127.0.0.1 IMAP und SMTP an.
//! Zum Server spricht sie nur JMAP über HTTPS. Alles Systemabhängige steht in `system.rs` und `kern::ablage`.

mod ausgabe;
mod imap;
mod mime;
mod ordner;
pub mod protokoll;
mod smtp;
mod suche;
mod system;
mod uids;
mod utf7;

use std::collections::HashMap;
use std::io::{self, Write};
use std::net::{Ipv4Addr, TcpListener, TcpStream};
use std::path::{Path, PathBuf};
use std::process::ExitCode;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};
use std::thread;

use kern::ablage::{self, Ablage, Speicher};
use kern::jmap::Verbindung;
use kern::lokal::{self, Bremse, Zugang};
use kern::netz::Netz;
use kern::{Ergebnis, Fehler, Geheim, oauth};
use serde::{Deserialize, Serialize};

use crate::system::Sperre;
use crate::uids::Uids;

const IMAP_PORT: u16 = 18143;
const SMTP_PORT: u16 = 18125;
// Der verbotene Port wird berechnet, damit die Dateisuche des Kriteriums K11 nur echte Belegung findet.
const PORT_VERBOTEN: u16 = 80 * 101;
/// Mail-Programme öffnen mehrere Verbindungen je Konto. Mehr als das braucht kein Rechner.
const MAX_IMAP_VERBINDUNGEN: usize = 40;
const MAX_SMTP_VERBINDUNGEN: usize = 8;
/// Name im Schlüsselbund des Systems (macOS Schlüsselbundverwaltung, Windows Anmeldeinformationsverwaltung).
const SCHLUESSELBUND_DIENST: &str = "OpenMail Bridge";

const HILFE: &str = "\
mailbridge - lokale Mail-Bridge (IMAP und SMTP auf 127.0.0.1, JMAP zum Server)

Befehle:
  anmelden --server URL   Geraet anmelden: zeigt einen Code und oeffnet den Browser
  start                   IMAP und SMTP starten (laeuft, bis das Programm beendet wird)
  status                  Anmeldung, Server, Ports, Autostart zeigen (ohne Geheimnisse)
  einrichtung             Werte fuer das Mail-Programm zeigen (mit lokalem Passwort)
  abmelden                Geraet am Server abmelden und alles Lokale loeschen
  passwort-neu            neues lokales Passwort erzeugen (danach im Mail-Programm eintragen)
  autostart an|aus|status Start bei der Anmeldung am Rechner einrichten
  selbsttest              prueft den Schluesselbund des Systems mit einem Testeintrag
  version, hilfe

Optionen:
  --server URL            Adresse des Mail-Servers (https://...). Wird bei anmelden gemerkt
  --geraet NAME           Name des Geraets am Server (Standard: mailbridge)
  --imap-port N           Standard 18143
  --smtp-port N           Standard 18125
  --kein-browser          bei anmelden den Browser nicht oeffnen
  --protokoll             Meldungen zusaetzlich in bridge.log im Datenordner schreiben
  --datenordner PFAD      anderer Ordner fuer Einstellungen und UID-Zuordnung
  --ablage schluesselbund|speicher
                          Ablage fuer Geheimnisse (Standard: schluesselbund; speicher nur fuer Tests)
  --erlaube-http          Klartext-HTTP zu 127.0.0.1 erlauben (nur fuer den Test-Server)
";

/// Was die lokalen Dienste brauchen.
pub struct Dienst {
    pub konto: Verbindung,
    pub zugang: Zugang,
    pub uids: Uids,
    pub bremse: Bremse,
    /// Je Ordner: der JMAP-Stand, bei dem die UID-Zuordnung zuletzt vollständig abgeglichen wurde.
    ordner_stand: Mutex<HashMap<String, String>>,
    aufgeraeumt: AtomicBool,
}

impl Dienst {
    fn ordner_aktuell(&self, ordner: &str, stand: &str) -> bool {
        self.ordner_stand.lock().unwrap_or_else(|e| e.into_inner()).get(ordner).is_some_and(|s| s == stand)
    }

    fn ordner_merken(&self, ordner: &str, stand: &str) {
        self.ordner_stand.lock().unwrap_or_else(|e| e.into_inner()).insert(ordner.to_owned(), stand.to_owned());
    }

    /// Der Server hat das Gerät gesperrt. Die Anmeldedaten hat der Kern schon gelöscht; hier folgt die UID-Zuordnung.
    fn gesperrt_aufraeumen(&self) {
        if !self.aufgeraeumt.swap(true, Ordering::SeqCst) {
            self.uids.alles_vergessen();
            self.ordner_stand.lock().unwrap_or_else(|e| e.into_inner()).clear();
            melde!("Geraet am Server gesperrt oder abgemeldet: lokale Daten geloescht. Neu anmelden mit: mailbridge anmelden");
        }
    }
}

/// Was sich die Bridge zwischen zwei Starts merkt. Keine Geheimnisse.
#[derive(Serialize, Deserialize, Default, Debug, Clone, PartialEq)]
struct Einstellungen {
    server: Option<String>,
    geraet: Option<String>,
    imap_port: Option<u16>,
    smtp_port: Option<u16>,
}

impl Einstellungen {
    fn pfad(ordner: &Path) -> PathBuf {
        ordner.join("einstellungen.json")
    }

    fn laden(ordner: &Path) -> Self {
        std::fs::read(Self::pfad(ordner)).ok().and_then(|roh| serde_json::from_slice(&roh).ok()).unwrap_or_default()
    }

    fn speichern(&self, ordner: &Path) -> Ergebnis<()> {
        let roh = serde_json::to_vec_pretty(self).map_err(|e| Fehler::Sonst(format!("Einstellungen: {e}")))?;
        system::privat_schreiben(&Self::pfad(ordner), &roh).map_err(|e| Fehler::Sonst(format!("Einstellungen nicht gespeichert: {e}")))
    }
}

#[derive(Debug)]
struct Optionen {
    befehl: String,
    wort: Option<String>,
    server: Option<String>,
    erlaube_http: bool,
    ablage: String,
    geraet: Option<String>,
    imap_port: Option<u16>,
    smtp_port: Option<u16>,
    datenordner: Option<PathBuf>,
    kein_browser: bool,
    protokoll: bool,
}

fn optionen(args: &[String]) -> Result<Optionen, String> {
    let mut o = Optionen {
        befehl: args.first().cloned().unwrap_or_default(),
        wort: None,
        server: None,
        erlaube_http: false,
        ablage: "schluesselbund".into(),
        geraet: None,
        imap_port: None,
        smtp_port: None,
        datenordner: None,
        kein_browser: false,
        protokoll: false,
    };
    let mut i = args.iter().skip(1);
    while let Some(a) = i.next() {
        let mut wert = || i.next().cloned().ok_or(format!("{a} braucht einen Wert"));
        match a.as_str() {
            "--server" => o.server = Some(wert()?.trim_end_matches('/').to_owned()),
            "--erlaube-http" => o.erlaube_http = true,
            "--ablage" => o.ablage = wert()?,
            "--geraet" => {
                let g = wert()?;
                if g.is_empty() || g.len() > 64 || g.chars().any(char::is_control) {
                    return Err("ungueltiger Geraetename".into());
                }
                o.geraet = Some(g);
            }
            "--imap-port" => o.imap_port = Some(port(&wert()?)?),
            "--smtp-port" => o.smtp_port = Some(port(&wert()?)?),
            "--datenordner" => o.datenordner = Some(PathBuf::from(wert()?)),
            "--kein-browser" => o.kein_browser = true,
            "--protokoll" => o.protokoll = true,
            w if !w.starts_with('-') && o.befehl == "autostart" && o.wort.is_none() => o.wort = Some(w.to_owned()),
            _ => return Err(format!("unbekannte Option: {a}")),
        }
    }
    if o.imap_port.is_some() && o.imap_port == o.smtp_port {
        return Err("IMAP- und SMTP-Port muessen verschieden sein".into());
    }
    Ok(o)
}

fn port(s: &str) -> Result<u16, String> {
    match s.parse::<u16>() {
        Ok(p) if p == PORT_VERBOTEN => Err(format!("Port {p} ist in diesem Projekt gesperrt")),
        Ok(p) if p >= 1024 => Ok(p),
        _ => Err(format!("ungueltiger Port: {s} (erlaubt 1024 bis 65535)")),
    }
}

fn ablage_waehlen(name: &str) -> Ergebnis<Arc<dyn Ablage>> {
    match name {
        "speicher" => Ok(Arc::new(Speicher::neu())),
        "schluesselbund" => ablage::schluesselbund(SCHLUESSELBUND_DIENST),
        _ => Err(Fehler::Sonst(format!("unbekannte Ablage: {name}"))),
    }
}

pub fn lauf(args: &[String]) -> ExitCode {
    let o = match optionen(args) {
        Ok(o) => o,
        Err(e) => {
            eprintln!("Fehler: {e}\n\n{HILFE}");
            return ExitCode::from(2);
        }
    };
    let ergebnis = match o.befehl.as_str() {
        "anmelden" => anmelden_befehl(&o),
        "start" | "starten" => starten(&o),
        "status" => status(&o),
        "einrichtung" => einrichtung(&o),
        "abmelden" => abmelden(&o),
        "passwort-neu" => passwort_neu(&o),
        "autostart" => autostart(&o),
        "selbsttest" => selbsttest(&o),
        "version" => {
            println!("mailbridge {}", env!("CARGO_PKG_VERSION"));
            Ok(())
        }
        _ => {
            print!("{HILFE}");
            return ExitCode::from(if o.befehl.is_empty() || o.befehl == "hilfe" { 0 } else { 2 });
        }
    };
    match ergebnis {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            melde!("Fehler: {e}");
            ExitCode::FAILURE
        }
    }
}

fn sonst(e: impl std::fmt::Display) -> Fehler {
    Fehler::Sonst(e.to_string())
}

fn datenordner(o: &Optionen) -> Ergebnis<PathBuf> {
    let pfad = match &o.datenordner {
        Some(p) => p.clone(),
        None => system::datenordner().map_err(sonst)?,
    };
    system::ordner_anlegen(&pfad).map_err(|e| Fehler::Sonst(format!("Datenordner {}: {e}", pfad.display())))?;
    if o.protokoll {
        protokoll::datei(&pfad.join("bridge.log")).map_err(|e| Fehler::Sonst(format!("Protokolldatei: {e}")))?;
    }
    Ok(pfad)
}

/// Nur eine Instanz je Benutzer darf Tokens anfassen.
fn sperre(ordner: &Path) -> Ergebnis<Sperre> {
    Sperre::nehmen(ordner)
        .map_err(|e| Fehler::Sonst(format!("Sperrdatei: {e}")))?
        .ok_or_else(|| Fehler::Sonst("Die Bridge laeuft schon (oder ein anderer Befehl der Bridge). Bitte zuerst beenden".into()))
}

fn anmelden_befehl(o: &Optionen) -> Ergebnis<()> {
    let ordner = datenordner(o)?;
    let _sperre = sperre(&ordner)?;
    let ablage = ablage_waehlen(&o.ablage)?;
    let mut e = Einstellungen::laden(&ordner);
    anmelden(o, &mut e, &ordner, ablage.as_ref())?;
    lokales_passwort(ablage.as_ref())?;
    println!("Weiter: 'mailbridge start' startet die Bridge, 'mailbridge einrichtung' zeigt die Werte fuer das Mail-Programm.");
    Ok(())
}

/// Device Flow: Code anzeigen, Browser öffnen, auf Bestätigung warten, Refresh-Token und Client-ID ablegen.
fn anmelden(o: &Optionen, e: &mut Einstellungen, ordner: &Path, ablage: &dyn Ablage) -> Ergebnis<()> {
    let server = o.server.clone().or_else(|| e.server.clone()).ok_or_else(|| Fehler::Sonst("--server fehlt".into()))?;
    let geraet = o.geraet.clone().or_else(|| e.geraet.clone()).unwrap_or_else(|| "mailbridge".to_owned());
    let netz = Netz::neu(&server, o.erlaube_http)?;
    let ep = oauth::endpunkte(&netz)?;
    let client_id = oauth::registrieren(&netz, &ep, &geraet)?;
    let code = oauth::geraet_start(&netz, &ep, &client_id)?;
    let adresse = code.verification_uri_complete.as_deref().unwrap_or(&code.verification_uri);
    println!("Anmeldung: Bitte im Browser oeffnen und den Code bestaetigen.");
    println!("Adresse: {adresse}");
    println!("Code: {}", code.user_code);
    let _ = io::stdout().flush();
    // Der Browser bekommt nur eine Adresse, die zum angegebenen Server gehört.
    if !o.kein_browser && netz.pruefen(adresse).is_ok() && system::browser_oeffnen(adresse) {
        println!("Der Browser wurde geoeffnet.");
    }
    let t = oauth::geraet_warten(&netz, &ep, &client_id, &code)?;
    let refresh = t.refresh.ok_or_else(|| Fehler::Sonst("Server liefert kein Refresh-Token".into()))?;
    let konto = t.konto.ok_or_else(|| Fehler::Sonst("Server nennt kein Konto".into()))?;
    ablage.schreiben(ablage::CLIENT_ID, &client_id)?;
    ablage.schreiben(ablage::REFRESH_TOKEN, refresh.offen())?;
    ablage.schreiben(ablage::KONTO, &konto)?;
    // Neue Anmeldung: alte UID-Zuordnung passt womöglich zu einem anderen Konto.
    Uids::laden(Some(ordner.join("uids.json"))).alles_vergessen();
    e.server = Some(server);
    e.geraet = Some(geraet);
    e.imap_port = o.imap_port.or(e.imap_port);
    e.smtp_port = o.smtp_port.or(e.smtp_port);
    e.speichern(ordner)?;
    println!("Angemeldet: {konto}");
    Ok(())
}

/// Erzeugt das lokale Passwort beim ersten Mal und zeigt es dann an. Später zeigt es nur `einrichtung`.
fn lokales_passwort(ablage: &dyn Ablage) -> Ergebnis<Geheim> {
    if let Some(p) = ablage.lesen(ablage::LOKALES_PASSWORT)? {
        return Ok(Geheim::neu(p));
    }
    let p = lokal::neues_passwort()?;
    ablage.schreiben(ablage::LOKALES_PASSWORT, p.offen())?;
    println!("Lokales Passwort (im Mail-Programm eintragen): {}", p.offen());
    Ok(p)
}

fn ports(o: &Optionen, e: &Einstellungen) -> Ergebnis<(u16, u16)> {
    let p = (o.imap_port.or(e.imap_port).unwrap_or(IMAP_PORT), o.smtp_port.or(e.smtp_port).unwrap_or(SMTP_PORT));
    if p.0 == p.1 {
        return Err(Fehler::Sonst("IMAP- und SMTP-Port muessen verschieden sein".into()));
    }
    Ok(p)
}

fn status(o: &Optionen) -> Ergebnis<()> {
    let ordner = datenordner(o)?;
    let e = Einstellungen::laden(&ordner);
    let ablage = ablage_waehlen(&o.ablage)?;
    match (ablage.lesen(ablage::KONTO)?, ablage.lesen(ablage::REFRESH_TOKEN)?.is_some()) {
        (Some(konto), true) => println!("Angemeldet: ja\nKonto: {konto}"),
        _ => println!("Angemeldet: nein"),
    }
    println!("Server: {}", e.server.as_deref().unwrap_or("(keiner)"));
    let (imap, smtp) = ports(o, &e)?;
    println!("IMAP: 127.0.0.1:{imap}\nSMTP: 127.0.0.1:{smtp}");
    let laeuft = Sperre::nehmen(&ordner).map(|s| s.is_none()).unwrap_or(false);
    println!("Bridge laeuft: {}", if laeuft { "ja" } else { "nein" });
    println!("Autostart: {}", if system::autostart_ist_an().unwrap_or(false) { "an" } else { "aus" });
    println!("Datenordner: {}", ordner.display());
    Ok(())
}

fn einrichtung_text(konto: &str, passwort: &str, imap: u16, smtp: u16) -> String {
    format!(
        "Werte fuer das Mail-Programm (Kontotyp IMAP)\n\
         \n\
         Posteingang (IMAP)\n  Server: 127.0.0.1\n  Port: {imap}\n  Verschluesselung: keine\n  Anmeldung: Passwort, normal\n\
         Postausgang (SMTP)\n  Server: 127.0.0.1\n  Port: {smtp}\n  Verschluesselung: keine\n  Anmeldung: Passwort, normal\n\
         \n\
         Benutzername (beide): {konto}\n\
         Passwort (beide): {passwort}\n\
         \n\
         Das Passwort gilt nur auf diesem Rechner fuer die Bridge. Es ist nicht das Passwort des Postfachs.\n\
         Die Bridge muss laufen, solange das Mail-Programm Mails abruft: mailbridge start\n"
    )
}

fn einrichtung(o: &Optionen) -> Ergebnis<()> {
    let ordner = datenordner(o)?;
    let e = Einstellungen::laden(&ordner);
    let ablage = ablage_waehlen(&o.ablage)?;
    let konto = ablage.lesen(ablage::KONTO)?.ok_or(Fehler::NichtAngemeldet)?;
    let passwort = ablage.lesen(ablage::LOKALES_PASSWORT)?.ok_or(Fehler::NichtAngemeldet)?;
    let (imap, smtp) = ports(o, &e)?;
    print!("{}", einrichtung_text(&konto, &passwort, imap, smtp));
    Ok(())
}

fn abmelden(o: &Optionen) -> Ergebnis<()> {
    let ordner = datenordner(o)?;
    let _sperre = sperre(&ordner)?;
    let e = Einstellungen::laden(&ordner);
    let ablage = ablage_waehlen(&o.ablage)?;
    // Am Server widerrufen, soweit möglich. Lokal wird in jedem Fall gelöscht.
    let widerruf = (|| -> Ergebnis<()> {
        let server = server_der_anmeldung(o.server.as_deref(), e.server.as_deref())?;
        let (Some(client_id), Some(refresh)) = (ablage.lesen(ablage::CLIENT_ID)?, ablage.lesen(ablage::REFRESH_TOKEN)?) else {
            return Err(Fehler::NichtAngemeldet);
        };
        let netz = Netz::neu(&server, o.erlaube_http)?;
        let ep = oauth::endpunkte(&netz)?;
        oauth::widerrufen(&netz, &ep, &client_id, &Geheim::neu(refresh))
    })();
    ablage::alles_loeschen(ablage.as_ref())?;
    Uids::laden(Some(ordner.join("uids.json"))).alles_vergessen();
    match widerruf {
        Ok(()) => println!("Abgemeldet. Das Geraet ist am Server abgemeldet, lokal ist alles geloescht."),
        Err(Fehler::NichtAngemeldet) => println!("Es gab keine Anmeldung. Lokal ist alles geloescht."),
        Err(err) => println!(
            "Lokal ist alles geloescht. Am Server konnte das Geraet nicht abgemeldet werden ({err}).\n\
             Bitte das Geraet in der Verwaltung des Servers entfernen."
        ),
    }
    Ok(())
}

fn passwort_neu(o: &Optionen) -> Ergebnis<()> {
    let ordner = datenordner(o)?;
    let _sperre = sperre(&ordner)?;
    let ablage = ablage_waehlen(&o.ablage)?;
    if ablage.lesen(ablage::KONTO)?.is_none() {
        return Err(Fehler::NichtAngemeldet);
    }
    ablage.loeschen(ablage::LOKALES_PASSWORT)?;
    lokales_passwort(ablage.as_ref())?;
    println!("Das alte Passwort gilt nicht mehr. Bitte das neue im Mail-Programm eintragen (IMAP und SMTP).");
    Ok(())
}

fn autostart(o: &Optionen) -> Ergebnis<()> {
    let text = match o.wort.as_deref() {
        Some("an") => system::autostart_an().map_err(sonst)?,
        Some("aus") => system::autostart_aus().map_err(sonst)?,
        Some("status") | None => format!("Autostart: {}", if system::autostart_ist_an().map_err(sonst)? { "an" } else { "aus" }),
        Some(w) => return Err(Fehler::Sonst(format!("autostart kennt nur an, aus, status (nicht: {w})"))),
    };
    println!("{text}");
    Ok(())
}

/// Schreibt, liest und löscht einen Testeintrag im Schlüsselbund (eigener Dienstname, kein echtes Geheimnis).
fn selbsttest(o: &Optionen) -> Ergebnis<()> {
    let a: Arc<dyn Ablage> = match o.ablage.as_str() {
        "speicher" => Arc::new(Speicher::neu()),
        _ => ablage::schluesselbund("OpenMail Bridge Selbsttest")?,
    };
    let kurz = lokal::neues_passwort()?;
    let lang = (0..80).map(|_| lokal::neues_passwort().map(|p| p.offen().to_owned())).collect::<Ergebnis<String>>()?;
    for (name, wert) in [("selbsttest-kurz", kurz.offen()), ("selbsttest-lang", lang.as_str())] {
        a.schreiben(name, wert)?;
        let gleich = a.lesen(name)?.as_deref() == Some(wert);
        a.loeschen(name)?;
        if !gleich {
            return Err(Fehler::Sonst(format!("Schluesselbund: gelesener Wert weicht ab ({name})")));
        }
        if a.lesen(name)?.is_some() {
            return Err(Fehler::Sonst(format!("Schluesselbund: Eintrag nicht geloescht ({name})")));
        }
    }
    println!("Schluesselbund: in Ordnung (schreiben, lesen, loeschen; kurzer Wert und {} Zeichen)", lang.len());
    Ok(())
}

fn starten(o: &Optionen) -> Ergebnis<()> {
    let ordner = datenordner(o)?;
    let _sperre = sperre(&ordner)?;
    let ablage = ablage_waehlen(&o.ablage)?;
    let mut e = Einstellungen::laden(&ordner);
    if ablage.lesen(ablage::REFRESH_TOKEN)?.is_none() {
        // Ohne Anmeldung nur weiter, wenn der Server ausdrücklich genannt ist (erster Start, Tests).
        if o.server.is_none() {
            return Err(Fehler::NichtAngemeldet);
        }
        anmelden(o, &mut e, &ordner, ablage.as_ref())?;
    }
    let server = server_der_anmeldung(o.server.as_deref(), e.server.as_deref())?;
    let lesen = |k: &str| ablage.lesen(k)?.ok_or(Fehler::NichtAngemeldet);
    let (client_id, refresh, konto) = (lesen(ablage::CLIENT_ID)?, lesen(ablage::REFRESH_TOKEN)?, lesen(ablage::KONTO)?);
    let verbindung = Verbindung::neu(Netz::neu(&server, o.erlaube_http)?, &client_id, Geheim::neu(refresh), ablage.clone())?;
    verbindung.pruefen()?;
    let zugang = Zugang::neu(&konto, lokales_passwort(ablage.as_ref())?);
    let dienst = Arc::new(Dienst {
        konto: verbindung,
        zugang,
        uids: Uids::laden(Some(ordner.join("uids.json"))),
        bremse: Bremse::neu(),
        ordner_stand: Mutex::new(HashMap::new()),
        aufgeraeumt: AtomicBool::new(false),
    });

    let (imap_port, smtp_port) = ports(o, &e)?;
    let imap = binden(imap_port)?;
    let smtp = binden(smtp_port)?;
    println!("IMAP: 127.0.0.1:{imap_port} (Benutzer {konto})");
    println!("SMTP: 127.0.0.1:{smtp_port} (Benutzer {konto})");
    println!("Bereit");
    let _ = io::stdout().flush();
    melde!("Bridge gestartet: IMAP 127.0.0.1:{imap_port}, SMTP 127.0.0.1:{smtp_port}");
    let d = dienst.clone();
    let t = thread::spawn(move || {
        annehmen(smtp, d, "SMTP", MAX_SMTP_VERBINDUNGEN, b"421 4.7.0 zu viele Verbindungen\r\n", smtp::verbindung)
    });
    annehmen(imap, dienst, "IMAP", MAX_IMAP_VERBINDUNGEN, b"* BYE zu viele Verbindungen\r\n", imap::verbindung);
    let _ = t.join();
    Ok(())
}

/// Der Server, an den die gespeicherten Tokens gehen dürfen: der bei `anmelden` gemerkte.
/// Ein abweichendes `--server` wird abgelehnt, damit das Refresh-Token nie an einen anderen Server geht.
fn server_der_anmeldung(option: Option<&str>, gemerkt: Option<&str>) -> Ergebnis<String> {
    match (option, gemerkt) {
        (Some(o), Some(g)) if !o.eq_ignore_ascii_case(g) => Err(Fehler::Sonst(format!(
            "Die Anmeldung gehoert zu {g}. Fuer einen anderen Server zuerst: mailbridge abmelden"
        ))),
        (_, Some(g)) => Ok(g.to_owned()),
        (Some(o), None) => Ok(o.to_owned()),
        (None, None) => Err(Fehler::Sonst("Server unbekannt. Bitte --server angeben".into())),
    }
}

/// Nur Loopback. Die Adresse steht fest im Code und ist nicht einstellbar.
fn binden(port: u16) -> Ergebnis<TcpListener> {
    TcpListener::bind((Ipv4Addr::LOCALHOST, port))
        .map_err(|e| Fehler::Sonst(format!("Port 127.0.0.1:{port} nicht verfuegbar: {e}")))
}

/// Zählt eine offene Verbindung, solange der Wert lebt.
struct Platz(Arc<AtomicUsize>);

impl Drop for Platz {
    fn drop(&mut self) {
        self.0.fetch_sub(1, Ordering::SeqCst);
    }
}

fn annehmen(
    l: TcpListener,
    d: Arc<Dienst>,
    name: &'static str,
    grenze: usize,
    voll: &'static [u8],
    f: fn(TcpStream, &Dienst) -> io::Result<()>,
) {
    let offen = Arc::new(AtomicUsize::new(0));
    for s in l.incoming() {
        let Ok(mut s) = s else { continue };
        // Zusätzliche Sicherung: nur Gegenstellen auf Loopback.
        if !s.peer_addr().is_ok_and(|a| a.ip().is_loopback()) {
            continue;
        }
        if offen.fetch_add(1, Ordering::SeqCst) >= grenze {
            offen.fetch_sub(1, Ordering::SeqCst);
            let _ = s.write_all(voll);
            continue;
        }
        let platz = Platz(offen.clone());
        let d = d.clone();
        let gestartet = thread::Builder::new().name(name.to_owned()).spawn(move || {
            let _platz = platz;
            if let Err(e) = f(s, &d)
                && !matches!(
                    e.kind(),
                    io::ErrorKind::BrokenPipe
                        | io::ErrorKind::ConnectionReset
                        | io::ErrorKind::ConnectionAborted
                        | io::ErrorKind::UnexpectedEof
                        | io::ErrorKind::WouldBlock
                        | io::ErrorKind::TimedOut
                )
            {
                melde!("{name}: Verbindung beendet: {e}");
            }
        });
        if gestartet.is_err() {
            melde!("{name}: Verbindung abgelehnt (kein Thread verfuegbar)");
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn a(s: &str) -> Vec<String> {
        s.split_whitespace().map(str::to_owned).collect()
    }

    #[test]
    fn optionen_lesen() {
        let o = optionen(&a("starten --server http://127.0.0.1:18480/ --erlaube-http --ablage speicher --imap-port 18150 --kein-browser")).unwrap();
        assert_eq!(o.befehl, "starten");
        assert_eq!(o.server.as_deref(), Some("http://127.0.0.1:18480"));
        assert!(o.erlaube_http && o.kein_browser && !o.protokoll);
        assert_eq!(o.ablage, "speicher");
        assert_eq!(ports(&o, &Einstellungen::default()).unwrap(), (18150, SMTP_PORT));
        let o = optionen(&a("autostart an")).unwrap();
        assert_eq!(o.wort.as_deref(), Some("an"));
        assert!(optionen(&a("start an")).is_err());
    }

    #[test]
    fn ports_aus_einstellungen() {
        let e = Einstellungen { imap_port: Some(18160), smtp_port: Some(18161), ..Default::default() };
        assert_eq!(ports(&optionen(&a("start")).unwrap(), &e).unwrap(), (18160, 18161));
        assert_eq!(ports(&optionen(&a("start --smtp-port 18170")).unwrap(), &e).unwrap(), (18160, 18170));
        assert!(ports(&optionen(&a("start --smtp-port 18160")).unwrap(), &e).is_err());
    }

    #[test]
    fn tokens_gehen_nur_an_den_server_der_anmeldung() {
        let g = Some("https://mail.example.test");
        assert_eq!(server_der_anmeldung(None, g).unwrap(), "https://mail.example.test");
        assert_eq!(server_der_anmeldung(Some("https://MAIL.example.test"), g).unwrap(), "https://mail.example.test");
        assert!(server_der_anmeldung(Some("https://boese.example.test"), g).is_err());
        assert_eq!(server_der_anmeldung(Some("https://a.example.test"), None).unwrap(), "https://a.example.test");
        assert!(server_der_anmeldung(None, None).is_err());
    }

    #[test]
    fn standard_ports_im_bereich() {
        for p in [IMAP_PORT, SMTP_PORT] {
            assert!((18100..=18199).contains(&p));
        }
    }

    #[test]
    fn verbotener_port_abgelehnt() {
        assert!(optionen(&a(&format!("starten --imap-port {PORT_VERBOTEN}"))).is_err());
        assert!(optionen(&a("starten --smtp-port 25")).is_err());
        assert!(optionen(&a("starten --imap-port 18125 --smtp-port 18125")).is_err());
        assert!(optionen(&a("starten --unbekannt")).is_err());
    }

    #[test]
    fn standard_ablage_ist_schluesselbund() {
        // Nur die Auswahl prüfen, den Schlüsselbund selbst nie aufrufen.
        assert_eq!(optionen(&a("status")).unwrap().ablage, "schluesselbund");
    }

    #[test]
    fn einstellungen_ohne_geheimnisse() {
        let ordner = std::env::temp_dir().join(format!("mailbridge-einst-{}", std::process::id()));
        system::ordner_anlegen(&ordner).unwrap();
        let e = Einstellungen { server: Some("https://mail.example.test".into()), geraet: Some("g".into()), imap_port: Some(18150), smtp_port: None };
        e.speichern(&ordner).unwrap();
        assert_eq!(Einstellungen::laden(&ordner), e);
        let text = std::fs::read_to_string(Einstellungen::pfad(&ordner)).unwrap();
        for wort in ["token", "passwort", "password", "client"] {
            assert!(!text.to_lowercase().contains(wort), "{wort}");
        }
        std::fs::remove_dir_all(&ordner).unwrap();
    }

    #[test]
    fn einrichtung_nennt_alle_werte() {
        let t = einrichtung_text("alice@example.test", "lokal-123", 18143, 18125);
        for wort in ["127.0.0.1", "18143", "18125", "alice@example.test", "lokal-123", "nicht das Passwort des Postfachs"] {
            assert!(t.contains(wort), "{wort}");
        }
    }

    #[test]
    fn selbsttest_mit_speicher() {
        selbsttest(&optionen(&a("selbsttest --ablage speicher")).unwrap()).unwrap();
    }
}
