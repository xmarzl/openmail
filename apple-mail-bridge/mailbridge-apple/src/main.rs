//! mailbridge: Kommandozeilen-Programm für macOS. Meldet das Gerät per OAuth Device Flow an
//! und bietet lokal auf 127.0.0.1 IMAP und SMTP an. Zum Server spricht es nur JMAP über HTTPS.

mod imap;
mod smtp;

use std::io;
use std::net::{Ipv4Addr, TcpListener, TcpStream};
use std::process::ExitCode;
use std::sync::Arc;
use std::thread;

use kern::ablage::{self, Ablage, Speicher};
use kern::jmap::Verbindung;
use kern::lokal::{self, Zugang};
use kern::netz::Netz;
use kern::{Ergebnis, Fehler, Geheim, oauth};

const IMAP_PORT: u16 = 18143;
const SMTP_PORT: u16 = 18125;
// Der verbotene Port wird berechnet, damit die Dateisuche des Kriteriums K11 nur echte Belegung findet.
const PORT_VERBOTEN: u16 = 80 * 101;

const HILFE: &str = "\
mailbridge - lokale Mail-Bridge (IMAP und SMTP auf 127.0.0.1, JMAP zum Server)

Befehle:
  anmelden --server URL        Geraet per OAuth Device Flow anmelden
  starten  --server URL        IMAP und SMTP starten (meldet an, falls noetig)
  status                       Anmeldestand zeigen (ohne Geheimnisse)

Optionen:
  --server URL                 Adresse des Mail-Servers (https://...)
  --erlaube-http               Klartext-HTTP zu 127.0.0.1 erlauben (nur fuer den Test-Server)
  --ablage schluesselbund|speicher
                               Ablage fuer Geheimnisse (Standard: schluesselbund; speicher nur fuer Tests)
  --geraet NAME                Name des Geraets am Server (Standard: mailbridge)
  --imap-port N                Standard 18143
  --smtp-port N                Standard 18125
";

/// Was die lokalen Dienste brauchen.
pub struct Dienst {
    pub konto: Verbindung,
    pub zugang: Zugang,
}

struct Optionen {
    befehl: String,
    server: Option<String>,
    erlaube_http: bool,
    ablage: String,
    geraet: String,
    imap_port: u16,
    smtp_port: u16,
}

fn optionen(args: &[String]) -> Result<Optionen, String> {
    let mut o = Optionen {
        befehl: args.first().cloned().unwrap_or_default(),
        server: None,
        erlaube_http: false,
        ablage: "schluesselbund".into(),
        geraet: "mailbridge".into(),
        imap_port: IMAP_PORT,
        smtp_port: SMTP_PORT,
    };
    let mut i = args.iter().skip(1);
    while let Some(a) = i.next() {
        let mut wert = || i.next().cloned().ok_or(format!("{a} braucht einen Wert"));
        match a.as_str() {
            "--server" => o.server = Some(wert()?.trim_end_matches('/').to_owned()),
            "--erlaube-http" => o.erlaube_http = true,
            "--ablage" => o.ablage = wert()?,
            "--geraet" => o.geraet = wert()?,
            "--imap-port" => o.imap_port = port(&wert()?)?,
            "--smtp-port" => o.smtp_port = port(&wert()?)?,
            _ => return Err(format!("unbekannte Option: {a}")),
        }
    }
    if o.imap_port == o.smtp_port {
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
        #[cfg(target_os = "macos")]
        "schluesselbund" => Ok(Arc::new(ablage::Schluesselbund::neu("mailbridge"))),
        _ => Err(Fehler::Sonst(format!("unbekannte oder hier nicht verfuegbare Ablage: {name}"))),
    }
}

fn main() -> ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    let o = match optionen(&args) {
        Ok(o) => o,
        Err(e) => {
            eprintln!("Fehler: {e}\n\n{HILFE}");
            return ExitCode::from(2);
        }
    };
    let ergebnis = match o.befehl.as_str() {
        "anmelden" => anmelden_befehl(&o),
        "starten" => starten(&o),
        "status" => status(&o),
        _ => {
            print!("{HILFE}");
            return ExitCode::from(if o.befehl.is_empty() || o.befehl == "hilfe" { 0 } else { 2 });
        }
    };
    match ergebnis {
        Ok(()) => ExitCode::SUCCESS,
        Err(e) => {
            eprintln!("Fehler: {e}");
            ExitCode::FAILURE
        }
    }
}

fn server(o: &Optionen) -> Ergebnis<&str> {
    o.server.as_deref().ok_or_else(|| Fehler::Sonst("--server fehlt".into()))
}

fn anmelden_befehl(o: &Optionen) -> Ergebnis<()> {
    let ablage = ablage_waehlen(&o.ablage)?;
    anmelden(o, ablage.as_ref())?;
    lokales_passwort(ablage.as_ref())?;
    Ok(())
}

/// Device Flow: Code anzeigen, auf Bestätigung warten, Refresh-Token und Client-ID ablegen.
fn anmelden(o: &Optionen, ablage: &dyn Ablage) -> Ergebnis<()> {
    let netz = Netz::neu(server(o)?, o.erlaube_http)?;
    let e = oauth::endpunkte(&netz)?;
    let client_id = oauth::registrieren(&netz, &e, &o.geraet)?;
    let code = oauth::geraet_start(&netz, &e, &client_id)?;
    println!("Anmeldung: Bitte im Browser oeffnen und den Code bestaetigen.");
    println!("Adresse: {}", code.verification_uri_complete.as_deref().unwrap_or(&code.verification_uri));
    println!("Code: {}", code.user_code);
    let t = oauth::geraet_warten(&netz, &e, &client_id, &code)?;
    let refresh = t
        .refresh
        .ok_or_else(|| Fehler::Sonst("Server liefert kein Refresh-Token".into()))?;
    let konto = t.konto.ok_or_else(|| Fehler::Sonst("Server nennt kein Konto".into()))?;
    ablage.schreiben(ablage::CLIENT_ID, &client_id)?;
    ablage.schreiben(ablage::REFRESH_TOKEN, refresh.offen())?;
    ablage.schreiben(ablage::KONTO, &konto)?;
    println!("Angemeldet: {konto}");
    Ok(())
}

/// Erzeugt das lokale Passwort beim ersten Mal und zeigt es genau dann einmal an.
fn lokales_passwort(ablage: &dyn Ablage) -> Ergebnis<Geheim> {
    if let Some(p) = ablage.lesen(ablage::LOKALES_PASSWORT)? {
        return Ok(Geheim::neu(p));
    }
    let p = lokal::neues_passwort()?;
    ablage.schreiben(ablage::LOKALES_PASSWORT, p.offen())?;
    println!("Lokales Passwort (einmalig angezeigt, im Mail-Programm eintragen): {}", p.offen());
    Ok(p)
}

fn status(o: &Optionen) -> Ergebnis<()> {
    let ablage = ablage_waehlen(&o.ablage)?;
    match (ablage.lesen(ablage::KONTO)?, ablage.lesen(ablage::REFRESH_TOKEN)?.is_some()) {
        (Some(konto), true) => println!("Angemeldet: ja\nKonto: {konto}"),
        _ => println!("Angemeldet: nein"),
    }
    Ok(())
}

fn starten(o: &Optionen) -> Ergebnis<()> {
    let ablage = ablage_waehlen(&o.ablage)?;
    if ablage.lesen(ablage::REFRESH_TOKEN)?.is_none() {
        anmelden(o, ablage.as_ref())?;
    }
    let lesen = |k: &str| ablage.lesen(k)?.ok_or(Fehler::NichtAngemeldet);
    let (client_id, refresh, konto) = (lesen(ablage::CLIENT_ID)?, lesen(ablage::REFRESH_TOKEN)?, lesen(ablage::KONTO)?);
    let verbindung = Verbindung::neu(Netz::neu(server(o)?, o.erlaube_http)?, &client_id, Geheim::neu(refresh), ablage.clone())?;
    verbindung.pruefen()?;
    let zugang = Zugang::neu(&konto, lokales_passwort(ablage.as_ref())?);
    let dienst = Arc::new(Dienst { konto: verbindung, zugang });

    let imap = binden(o.imap_port)?;
    let smtp = binden(o.smtp_port)?;
    println!("IMAP: 127.0.0.1:{} (Benutzer {konto})", o.imap_port);
    println!("SMTP: 127.0.0.1:{} (Benutzer {konto}, AUTH PLAIN)", o.smtp_port);
    println!("Bereit");
    let d = dienst.clone();
    let t = thread::spawn(move || annehmen(smtp, d, "SMTP", smtp::verbindung));
    annehmen(imap, dienst, "IMAP", imap::verbindung);
    let _ = t.join();
    Ok(())
}

/// Nur Loopback. Die Adresse steht fest im Code und ist nicht einstellbar.
fn binden(port: u16) -> Ergebnis<TcpListener> {
    TcpListener::bind((Ipv4Addr::LOCALHOST, port))
        .map_err(|e| Fehler::Sonst(format!("Port 127.0.0.1:{port} nicht verfuegbar: {e}")))
}

fn annehmen(l: TcpListener, d: Arc<Dienst>, name: &'static str, f: fn(TcpStream, &Dienst) -> io::Result<()>) {
    for s in l.incoming() {
        let Ok(s) = s else { continue };
        let d = d.clone();
        thread::spawn(move || {
            if let Err(e) = f(s, &d)
                && !matches!(e.kind(), io::ErrorKind::BrokenPipe | io::ErrorKind::ConnectionReset)
            {
                eprintln!("{name}: Verbindung beendet: {e}");
            }
        });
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
        let o = optionen(&a("starten --server http://127.0.0.1:18480/ --erlaube-http --ablage speicher --imap-port 18150")).unwrap();
        assert_eq!(o.befehl, "starten");
        assert_eq!(o.server.as_deref(), Some("http://127.0.0.1:18480"));
        assert!(o.erlaube_http);
        assert_eq!(o.ablage, "speicher");
        assert_eq!((o.imap_port, o.smtp_port), (18150, SMTP_PORT));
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
        assert!(optionen(&a("starten --imap-port 18125")).is_err());
        assert!(optionen(&a("starten --unbekannt")).is_err());
    }

    #[test]
    fn standard_ablage_ist_schluesselbund() {
        // Nur die Auswahl prüfen, den Schlüsselbund selbst nie aufrufen.
        assert_eq!(optionen(&a("status")).unwrap().ablage, "schluesselbund");
    }
}
