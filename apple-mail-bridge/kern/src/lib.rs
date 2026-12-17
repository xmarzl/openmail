//! Gemeinsamer Kern der Mail-Bridge: OAuth Device Flow, JMAP-Client, lokaler Zugang, Ablage für Geheimnisse.
//! Geheimnisse liegen nur in `Geheim` und tauchen nie in Debug-Ausgaben oder Fehlermeldungen auf.

pub mod ablage;
pub mod jmap;
pub mod lokal;
pub mod netz;
pub mod oauth;

use std::fmt;

/// Hülle für Tokens und Passwörter. Debug zeigt nie den Inhalt.
#[derive(Clone, PartialEq, Eq)]
pub struct Geheim(String);

impl Geheim {
    pub fn neu(wert: impl Into<String>) -> Self {
        Self(wert.into())
    }

    /// Nur an der Stelle aufrufen, an der der Wert wirklich gebraucht wird.
    pub fn offen(&self) -> &str {
        &self.0
    }
}

impl fmt::Debug for Geheim {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        f.write_str("Geheim(***)")
    }
}

/// Fehler des Kerns. Die Texte enthalten nie Tokens oder Passwörter.
#[derive(Debug, Clone, PartialEq, Eq)]
pub enum Fehler {
    /// Der Server lehnt die Anmeldung dieses Geräts ab (gesperrt, widerrufen oder abgelaufen).
    Gesperrt,
    /// Es liegt keine Anmeldung in der Ablage.
    NichtAngemeldet,
    /// Adresse ist nicht erlaubt (z. B. HTTP ohne Schalter).
    Adresse(String),
    /// Der Server lehnt die Anfrage dauerhaft ab (z. B. Absender passt zu keiner Identität). Wiederholen hilft nicht.
    Abgelehnt(String),
    /// Netz, Server-Antwort oder Ablage.
    Sonst(String),
}

impl fmt::Display for Fehler {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Fehler::Gesperrt => f.write_str(
                "Server lehnt die Anmeldung ab: Geraet gesperrt oder abgemeldet. Neu anmelden mit: mailbridge anmelden",
            ),
            Fehler::NichtAngemeldet => f.write_str("Nicht angemeldet. Zuerst: mailbridge anmelden"),
            Fehler::Adresse(t) => write!(f, "Adresse nicht erlaubt: {t}"),
            Fehler::Abgelehnt(t) | Fehler::Sonst(t) => f.write_str(t),
        }
    }
}

impl std::error::Error for Fehler {}

pub type Ergebnis<T> = Result<T, Fehler>;
