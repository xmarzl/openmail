//! Ablage für Geheimnisse (Refresh-Token, lokales Passwort) und Anmeldedaten.
//! Zwei Umsetzungen: macOS-Schlüsselbund für den echten Betrieb, Arbeitsspeicher für Tests.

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

/// macOS-Schlüsselbund (generisches Passwort, Dienst `dienst`, Konto = Schlüssel).
/// Nie in automatischen Tests aufrufen: der Schlüsselbund kann ein Fenster öffnen.
#[cfg(target_os = "macos")]
pub struct Schluesselbund {
    dienst: String,
}

#[cfg(target_os = "macos")]
impl Schluesselbund {
    pub fn neu(dienst: &str) -> Self {
        Self { dienst: dienst.to_owned() }
    }
}

#[cfg(target_os = "macos")]
const NICHT_GEFUNDEN: i32 = -25300; // errSecItemNotFound

#[cfg(target_os = "macos")]
impl Ablage for Schluesselbund {
    fn lesen(&self, schluessel: &str) -> Ergebnis<Option<String>> {
        use security_framework::passwords::get_generic_password;
        match get_generic_password(&self.dienst, schluessel) {
            Ok(roh) => String::from_utf8(roh)
                .map(Some)
                .map_err(|_| Fehler::Sonst("Schluesselbund: Eintrag ist kein Text".into())),
            Err(e) if e.code() == NICHT_GEFUNDEN => Ok(None),
            Err(e) => Err(Fehler::Sonst(format!("Schluesselbund: Lesen fehlgeschlagen (Code {})", e.code()))),
        }
    }

    fn schreiben(&self, schluessel: &str, wert: &str) -> Ergebnis<()> {
        security_framework::passwords::set_generic_password(&self.dienst, schluessel, wert.as_bytes())
            .map_err(|e| Fehler::Sonst(format!("Schluesselbund: Schreiben fehlgeschlagen (Code {})", e.code())))
    }

    fn loeschen(&self, schluessel: &str) -> Ergebnis<()> {
        match security_framework::passwords::delete_generic_password(&self.dienst, schluessel) {
            Ok(()) => Ok(()),
            Err(e) if e.code() == NICHT_GEFUNDEN => Ok(()),
            Err(e) => Err(Fehler::Sonst(format!("Schluesselbund: Loeschen fehlgeschlagen (Code {})", e.code()))),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn speicher_liest_schreibt_loescht() {
        let a = Speicher::neu();
        assert_eq!(a.lesen(KONTO).unwrap(), None);
        a.schreiben(KONTO, "alice@example.test").unwrap();
        assert_eq!(a.lesen(KONTO).unwrap().as_deref(), Some("alice@example.test"));
        a.loeschen(KONTO).unwrap();
        assert_eq!(a.lesen(KONTO).unwrap(), None);
    }
}
