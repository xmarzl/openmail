//! Meldungen der Bridge: immer nach stderr, mit `--protokoll` zusätzlich in eine Datei im Datenordner.
//! Gemeldet werden nur Ereignisse. Nie Tokens, Passwörter oder Mailinhalt.

use std::fs::{File, OpenOptions};
use std::io::Write;
use std::path::Path;
use std::sync::{Mutex, OnceLock};
use std::time::{SystemTime, UNIX_EPOCH};

static DATEI: OnceLock<Mutex<File>> = OnceLock::new();
const MAX_GROESSE: u64 = 1024 * 1024;

/// Schaltet die Protokolldatei ein. Ist sie größer als 1 MB, beginnt sie neu.
pub fn datei(pfad: &Path) -> std::io::Result<()> {
    let zu_gross = std::fs::metadata(pfad).map(|m| m.len() > MAX_GROESSE).unwrap_or(false);
    let f = OpenOptions::new().create(true).append(!zu_gross).write(true).truncate(zu_gross).open(pfad)?;
    let _ = DATEI.set(Mutex::new(f));
    Ok(())
}

pub fn melden(text: &str) {
    eprintln!("{text}");
    if let Some(f) = DATEI.get()
        && let Ok(mut f) = f.lock()
    {
        let sek = SystemTime::now().duration_since(UNIX_EPOCH).map(|d| d.as_secs()).unwrap_or(0);
        let _ = writeln!(f, "{} {text}", zeit(sek));
    }
}

#[macro_export]
macro_rules! melde {
    ($($a:tt)*) => { $crate::protokoll::melden(&format!($($a)*)) };
}

/// Sekunden seit 1970 als `JJJJ-MM-TT hh:mm:ss` in UTC (Rechnung nach Howard Hinnant, "days from civil").
pub fn zeit(sek: u64) -> String {
    let (tage, rest) = ((sek / 86400) as i64, sek % 86400);
    let z = tage + 719_468;
    let aera = z.div_euclid(146_097);
    let doe = z.rem_euclid(146_097);
    let yoe = (doe - doe / 1460 + doe / 36524 - doe / 146_096) / 365;
    let doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
    let mp = (5 * doy + 2) / 153;
    let tag = doy - (153 * mp + 2) / 5 + 1;
    let monat = if mp < 10 { mp + 3 } else { mp - 9 };
    let jahr = yoe + aera * 400 + i64::from(monat <= 2);
    format!("{jahr:04}-{monat:02}-{tag:02} {:02}:{:02}:{:02}Z", rest / 3600, rest % 3600 / 60, rest % 60)
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn zeit_formatiert() {
        assert_eq!(zeit(0), "1970-01-01 00:00:00Z");
        assert_eq!(zeit(1_796_731_200), "2026-12-08 12:00:00Z");
        assert_eq!(zeit(951_782_399), "2000-02-28 23:59:59Z");
        assert_eq!(zeit(951_868_800), "2000-03-01 00:00:00Z");
    }
}
