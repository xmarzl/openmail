//! Ablage für Geheimnisse (Refresh-Token, lokales Passwort) und Anmeldedaten.
//! Zwei Umsetzungen: Schlüsselbund des Systems (macOS Keychain, Windows Credential Manager) für den echten Betrieb,
//! Arbeitsspeicher für Tests. Eine Datei als Ablage gibt es mit Absicht nicht.

use std::collections::HashMap;
use std::sync::Mutex;

use crate::{Ergebnis, Fehler};

pub const REFRESH_TOKEN: &str = "refresh_token";
pub const CLIENT_ID: &str = "client_id";
pub const KONTO: &str = "konto";
pub const LOKALES_PASSWORT: &str = "lokales_passwort";

pub trait Ablage: Send + Sync {
    fn lesen(&self, schluessel: &str) -> Ergebnis<Option<String>>;
    fn schreiben(&self, schluessel: &str, wert: &str) -> Ergebnis<()>;
    fn loeschen(&self, schluessel: &str) -> Ergebnis<()>;
}

/// Nur im Arbeitsspeicher. Endet mit dem Prozess. Für Tests.
#[derive(Default)]
pub struct Speicher {
    werte: Mutex<HashMap<String, String>>,
}

impl Speicher {
    pub fn neu() -> Self {
        Self::default()
    }
}

impl Ablage for Speicher {
    fn lesen(&self, schluessel: &str) -> Ergebnis<Option<String>> {
        Ok(self.werte.lock().expect("Ablage gesperrt").get(schluessel).cloned())
    }

    fn schreiben(&self, schluessel: &str, wert: &str) -> Ergebnis<()> {
        self.werte
            .lock()
            .expect("Ablage gesperrt")
            .insert(schluessel.to_owned(), wert.to_owned());
        Ok(())
    }

    fn loeschen(&self, schluessel: &str) -> Ergebnis<()> {
        self.werte.lock().expect("Ablage gesperrt").remove(schluessel);
        Ok(())
    }
}

/// Ein einzelner Eintrag im Schlüsselbund des Systems. Getrennt von `Gestueckelt`, damit die Stückelung
/// ohne echten Schlüsselbund testbar ist.
pub trait Roh: Send + Sync {
    fn lesen(&self, schluessel: &str) -> Ergebnis<Option<String>>;
    fn schreiben(&self, schluessel: &str, wert: &str) -> Ergebnis<()>;
    fn loeschen(&self, schluessel: &str) -> Ergebnis<()>;
}

impl Roh for Speicher {
    fn lesen(&self, schluessel: &str) -> Ergebnis<Option<String>> {
        Ablage::lesen(self, schluessel)
    }
    fn schreiben(&self, schluessel: &str, wert: &str) -> Ergebnis<()> {
        Ablage::schreiben(self, schluessel, wert)
    }
    fn loeschen(&self, schluessel: &str) -> Ergebnis<()> {
        Ablage::loeschen(self, schluessel)
    }
}

/// Der Windows Credential Manager nimmt je Eintrag höchstens 2560 Byte (UTF-16, also 1280 Zeichen).
/// Längere Werte werden auf mehrere Einträge verteilt: `name` hält `#teile=N`, `name.1` bis `name.N` die Stücke.
const STUECK: usize = 1000;
const MARKE: &str = "#teile=";
const MAX_TEILE: usize = 64;

pub struct Gestueckelt<R: Roh> {
    roh: R,
}

impl<R: Roh> Gestueckelt<R> {
    pub fn neu(roh: R) -> Self {
        Self { roh }
    }

    fn teile(&self, schluessel: &str) -> Ergebnis<usize> {
        Ok(self
            .roh
            .lesen(schluessel)?
            .and_then(|w| w.strip_prefix(MARKE).and_then(|n| n.parse::<usize>().ok()))
            .unwrap_or(0)
            .min(MAX_TEILE))
    }
}

impl<R: Roh> Ablage for Gestueckelt<R> {
    fn lesen(&self, schluessel: &str) -> Ergebnis<Option<String>> {
        let Some(kopf) = self.roh.lesen(schluessel)? else { return Ok(None) };
        let Some(n) = kopf.strip_prefix(MARKE).and_then(|n| n.parse::<usize>().ok()) else { return Ok(Some(kopf)) };
        let mut wert = String::new();
        for i in 1..=n.min(MAX_TEILE) {
            match self.roh.lesen(&format!("{schluessel}.{i}"))? {
                Some(t) => wert.push_str(&t),
                None => return Err(Fehler::Sonst("Schluesselbund: Eintrag unvollstaendig".into())),
            }
        }
        Ok(Some(wert))
    }

    fn schreiben(&self, schluessel: &str, wert: &str) -> Ergebnis<()> {
        let alt = self.teile(schluessel)?;
        let zeichen: Vec<char> = wert.chars().collect();
        let neu = if zeichen.len() <= STUECK && !wert.starts_with(MARKE) {
            self.roh.schreiben(schluessel, wert)?;
            0
        } else {
            let stuecke: Vec<String> = zeichen.chunks(STUECK).map(|c| c.iter().collect()).collect();
            if stuecke.len() > MAX_TEILE {
                return Err(Fehler::Sonst("Schluesselbund: Wert zu lang".into()));
            }
            for (i, s) in stuecke.iter().enumerate() {
                self.roh.schreiben(&format!("{schluessel}.{}", i + 1), s)?;
            }
            self.roh.schreiben(schluessel, &format!("{MARKE}{}", stuecke.len()))?;
            stuecke.len()
        };
        for i in neu + 1..=alt {
            self.roh.loeschen(&format!("{schluessel}.{i}"))?;
        }
        Ok(())
    }

    fn loeschen(&self, schluessel: &str) -> Ergebnis<()> {
        for i in 1..=self.teile(schluessel)? {
            self.roh.loeschen(&format!("{schluessel}.{i}"))?;
        }
        self.roh.loeschen(schluessel)
    }
}

/// Schlüsselbund des Systems über das Crate `keyring`: macOS Keychain (generisches Passwort) und
/// Windows Credential Manager. Dienst `dienst`, Konto = Schlüssel.
/// Nie in automatischen Tests aufrufen: der Schlüsselbund kann ein Fenster öffnen.
/// Fehlertexte nennen nur die Art des Fehlers, nie einen Wert.
#[cfg(any(target_os = "macos", target_os = "windows"))]
pub struct SystemEintrag {
    dienst: String,
}

#[cfg(any(target_os = "macos", target_os = "windows"))]
impl SystemEintrag {
    fn eintrag(&self, schluessel: &str) -> Ergebnis<keyring::Entry> {
        keyring::Entry::new(&self.dienst, schluessel).map_err(|e| fehler("Zugriff", &e))
    }
}

#[cfg(any(target_os = "macos", target_os = "windows"))]
fn fehler(was: &str, e: &keyring::Error) -> Fehler {
    let art = match e {
        keyring::Error::NoStorageAccess(_) => "kein Zugriff auf den Schluesselbund",
        keyring::Error::PlatformFailure(_) => "Fehler des Systems",
        keyring::Error::TooLong(_, _) => "Wert zu lang",
        keyring::Error::BadEncoding(_) => "Eintrag ist kein Text",
        _ => "unerwarteter Fehler",
    };
    Fehler::Sonst(format!("Schluesselbund: {was} fehlgeschlagen ({art})"))
}

#[cfg(any(target_os = "macos", target_os = "windows"))]
impl Roh for SystemEintrag {
    fn lesen(&self, schluessel: &str) -> Ergebnis<Option<String>> {
        match self.eintrag(schluessel)?.get_password() {
            Ok(w) => Ok(Some(w)),
            Err(keyring::Error::NoEntry) => Ok(None),
            Err(e) => Err(fehler("Lesen", &e)),
        }
    }

    fn schreiben(&self, schluessel: &str, wert: &str) -> Ergebnis<()> {
        self.eintrag(schluessel)?.set_password(wert).map_err(|e| fehler("Schreiben", &e))
    }

    fn loeschen(&self, schluessel: &str) -> Ergebnis<()> {
        match self.eintrag(schluessel)?.delete_credential() {
            Ok(()) | Err(keyring::Error::NoEntry) => Ok(()),
            Err(e) => Err(fehler("Loeschen", &e)),
        }
    }
}

/// Ablage im Schlüsselbund des Systems. Auf anderen Systemen als macOS und Windows gibt es sie nicht.
#[cfg(any(target_os = "macos", target_os = "windows"))]
pub fn schluesselbund(dienst: &str) -> Ergebnis<std::sync::Arc<dyn Ablage>> {
    Ok(std::sync::Arc::new(Gestueckelt::neu(SystemEintrag { dienst: dienst.to_owned() })))
}

#[cfg(not(any(target_os = "macos", target_os = "windows")))]
pub fn schluesselbund(_dienst: &str) -> Ergebnis<std::sync::Arc<dyn Ablage>> {
    Err(Fehler::Sonst(
        "Schluesselbund gibt es nur unter macOS und Windows. Tokens werden nie in Dateien abgelegt".into(),
    ))
}

/// Löscht alles, was zu einer Anmeldung gehört (Abmelden, Gerätesperre). Fehler einzelner Einträge halten nicht auf.
pub fn alles_loeschen(ablage: &dyn Ablage) -> Ergebnis<()> {
    let mut erster = Ok(());
    for k in [REFRESH_TOKEN, CLIENT_ID, KONTO, LOKALES_PASSWORT] {
        if let Err(e) = ablage.loeschen(k)
            && erster.is_ok()
        {
            erster = Err(e);
        }
    }
    erster
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn speicher_liest_schreibt_loescht() {
        let a = Speicher::neu();
        assert_eq!(Ablage::lesen(&a, KONTO).unwrap(), None);
        Ablage::schreiben(&a, KONTO, "alice@example.test").unwrap();
        assert_eq!(Ablage::lesen(&a, KONTO).unwrap().as_deref(), Some("alice@example.test"));
        Ablage::loeschen(&a, KONTO).unwrap();
        assert_eq!(Ablage::lesen(&a, KONTO).unwrap(), None);
    }

    fn anzahl(g: &Gestueckelt<Speicher>) -> usize {
        g.roh.werte.lock().unwrap().len()
    }

    #[test]
    fn lange_werte_werden_gestueckelt() {
        let g = Gestueckelt::neu(Speicher::neu());
        g.schreiben("t", "kurz").unwrap();
        assert_eq!((g.lesen("t").unwrap().as_deref(), anzahl(&g)), (Some("kurz"), 1));
        let lang: String = (0..2500).map(|i| char::from(b'a' + (i % 26) as u8)).collect();
        g.schreiben("t", &lang).unwrap();
        assert_eq!(g.lesen("t").unwrap().as_deref(), Some(lang.as_str()));
        assert_eq!(anzahl(&g), 4);
        assert!(g.roh.werte.lock().unwrap().values().all(|v| v.chars().count() <= STUECK));
        // Kürzerer Wert räumt die alten Stücke weg.
        g.schreiben("t", "kurz").unwrap();
        assert_eq!((g.lesen("t").unwrap().as_deref(), anzahl(&g)), (Some("kurz"), 1));
        g.schreiben("t", &lang).unwrap();
        g.loeschen("t").unwrap();
        assert_eq!((g.lesen("t").unwrap(), anzahl(&g)), (None, 0));
    }

    #[test]
    fn wert_mit_marke_bleibt_lesbar() {
        let g = Gestueckelt::neu(Speicher::neu());
        g.schreiben("t", "#teile=3").unwrap();
        assert_eq!(g.lesen("t").unwrap().as_deref(), Some("#teile=3"));
    }

    #[test]
    fn alles_loeschen_leert_die_anmeldung() {
        let a = Speicher::neu();
        for k in [REFRESH_TOKEN, CLIENT_ID, KONTO, LOKALES_PASSWORT] {
            Ablage::schreiben(&a, k, "x").unwrap();
        }
        alles_loeschen(&a).unwrap();
        assert!(a.werte.lock().unwrap().is_empty());
    }
}
