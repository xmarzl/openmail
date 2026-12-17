//! Lokaler Zugang zur Bridge: Zufalls-Passwort je Installation, Prüfung in konstanter Zeit.

use base64::Engine;
use base64::engine::general_purpose::URL_SAFE_NO_PAD;
use aws_lc_rs::constant_time::verify_slices_are_equal;
use aws_lc_rs::digest::{SHA256, digest};
use aws_lc_rs::rand::{SecureRandom, SystemRandom};

use crate::{Ergebnis, Fehler, Geheim};

/// 24 Zufallsbytes aus dem CSPRNG von aws-lc-rs, base64url ohne Auffüllung (32 Zeichen).
pub fn neues_passwort() -> Ergebnis<Geheim> {
    let mut roh = [0u8; 24];
    SystemRandom::new()
        .fill(&mut roh)
        .map_err(|_| Fehler::Sonst("Zufallsquelle nicht verfuegbar".into()))?;
    Ok(Geheim::neu(URL_SAFE_NO_PAD.encode(roh)))
}

/// Benutzername (Postfach-Adresse) und lokales Passwort, mit denen sich ein Mail-Programm an der Bridge anmeldet.
pub struct Zugang {
    benutzer: String,
    passwort: Geheim,
}

impl Zugang {
    pub fn neu(benutzer: &str, passwort: Geheim) -> Self {
        Self { benutzer: benutzer.to_owned(), passwort }
    }

    pub fn benutzer(&self) -> &str {
        &self.benutzer
    }

    /// Passwortvergleich in konstanter Zeit über SHA-256-Werte (aws-lc-rs), damit auch die Länge nicht durchsickert.
    /// Der Benutzername ist kein Geheimnis.
    pub fn pruefen(&self, benutzer: &[u8], passwort: &[u8]) -> bool {
        let soll = digest(&SHA256, self.passwort.offen().as_bytes());
        let ist = digest(&SHA256, passwort);
        let passwort_ok = verify_slices_are_equal(soll.as_ref(), ist.as_ref()).is_ok();
        passwort_ok & benutzer.eq_ignore_ascii_case(self.benutzer.as_bytes())
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn passwort_ist_zufaellig_und_lang() {
        let a = neues_passwort().unwrap();
        let b = neues_passwort().unwrap();
        assert_ne!(a, b);
        assert_eq!(a.offen().len(), 32);
    }

    #[test]
    fn pruefen() {
        let z = Zugang::neu("alice@example.test", Geheim::neu("geheim-123"));
        assert!(z.pruefen(b"alice@example.test", b"geheim-123"));
        assert!(z.pruefen(b"ALICE@example.test", b"geheim-123"));
        assert!(!z.pruefen(b"alice@example.test", b"geheim-124"));
        assert!(!z.pruefen(b"alice@example.test", b"geheim-12"));
        assert!(!z.pruefen(b"bob@example.test", b"geheim-123"));
        assert!(!z.pruefen(b"alice@example.test", b""));
    }

    #[test]
    fn debug_zeigt_kein_geheimnis() {
        assert_eq!(format!("{:?}", Geheim::neu("x-geheim")), "Geheim(***)");
    }
}
