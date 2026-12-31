//! Alles, was vom Betriebssystem abhängt: Datenordner, Sperre für eine Instanz, Browser öffnen, Autostart.
//! Der Schlüsselbund liegt im Kern (`kern::ablage`). Der Rest der Bridge ist für macOS und Windows gleich.

use std::fs::File;
use std::io;
use std::path::{Path, PathBuf};
use std::process::Command;

/// Ordner für Dateien der Bridge je Benutzer. Darin liegen nie Tokens oder Passwörter.
/// macOS: `~/Library/Application Support/OpenMail Bridge`. Windows: `%LOCALAPPDATA%\OpenMail\Bridge`.
/// Sonst (Linux, nur Entwicklung und Tests): `$XDG_STATE_HOME/openmail-bridge` oder `~/.local/state/openmail-bridge`.
pub fn datenordner() -> Result<PathBuf, String> {
    let var = |n: &str| std::env::var_os(n).filter(|v| !v.is_empty()).map(PathBuf::from);
    let pfad = if cfg!(target_os = "macos") {
        var("HOME").map(|h| h.join("Library").join("Application Support").join("OpenMail Bridge"))
    } else if cfg!(target_os = "windows") {
        var("LOCALAPPDATA").map(|h| h.join("OpenMail").join("Bridge"))
    } else {
        var("XDG_STATE_HOME")
            .or_else(|| var("HOME").map(|h| h.join(".local").join("state")))
            .map(|h| h.join("openmail-bridge"))
    };
    pfad.ok_or_else(|| "Datenordner nicht bestimmbar (HOME bzw. LOCALAPPDATA fehlt). Bitte --datenordner angeben".to_owned())
}

/// Legt den Datenordner an. Unter Unix nur für den Benutzer zugänglich.
pub fn ordner_anlegen(pfad: &Path) -> io::Result<()> {
    std::fs::create_dir_all(pfad)?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        std::fs::set_permissions(pfad, std::fs::Permissions::from_mode(0o700))?;
    }
    Ok(())
}

/// Schreibt eine Datei, die unter Unix nur der Benutzer lesen darf.
pub fn privat_schreiben(pfad: &Path, daten: &[u8]) -> io::Result<()> {
    use std::io::Write;
    let mut o = std::fs::OpenOptions::new();
    o.write(true).create(true).truncate(true);
    #[cfg(unix)]
    {
        use std::os::unix::fs::OpenOptionsExt;
        o.mode(0o600);
    }
    let mut f = o.open(pfad)?;
    f.write_all(daten)?;
    f.sync_all()
}

/// Sperre für "nur eine Instanz je Benutzer". Gilt, solange der Wert lebt.
/// Zwei Instanzen würden das Refresh-Token doppelt senden; der Server löscht dann die Anmeldung.
pub struct Sperre {
    _datei: File,
}

impl Sperre {
    /// `Ok(None)`: eine andere Instanz hält die Sperre.
    pub fn nehmen(datenordner: &Path) -> io::Result<Option<Self>> {
        let datei = std::fs::OpenOptions::new()
            .write(true)
            .create(true)
            .truncate(false)
            .open(datenordner.join("bridge.lock"))?;
        match datei.try_lock() {
            Ok(()) => Ok(Some(Self { _datei: datei })),
            Err(std::fs::TryLockError::WouldBlock) => Ok(None),
            Err(std::fs::TryLockError::Error(e)) => Err(e),
        }
    }
}

/// Öffnet eine Adresse im Standard-Browser. Der Aufrufer prüft vorher, dass sie zum Server gehört.
/// Die Adresse geht als eigenes Argument an das Programm, nie durch eine Shell.
pub fn browser_oeffnen(url: &str) -> bool {
    if !(url.starts_with("https://") || url.starts_with("http://")) || url.chars().any(|c| c.is_control() || c == '"') {
        return false;
    }
    let mut befehl = if cfg!(target_os = "macos") {
        Command::new("open")
    } else if cfg!(target_os = "windows") {
        let mut c = Command::new("rundll32");
        c.arg("url.dll,FileProtocolHandler");
        c
    } else {
        Command::new("xdg-open")
    };
    befehl
        .arg(url)
        .stdin(std::process::Stdio::null())
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::null())
        .spawn()
        .is_ok()
}

pub const AUTOSTART_NAME: &str = "OpenMail Bridge";
const LAUNCHD_LABEL: &str = "de.openmail.bridge";
const RUN_SCHLUESSEL: &str = r"HKCU\Software\Microsoft\Windows\CurrentVersion\Run";

/// Inhalt der LaunchAgent-Datei für macOS. Startet `PROGRAMM start --protokoll` bei der Anmeldung des Benutzers.
pub fn launchagent(programm: &str) -> String {
    let p = programm.replace('&', "&amp;").replace('<', "&lt;").replace('>', "&gt;");
    format!(
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n\
<!DOCTYPE plist PUBLIC \"-//Apple//DTD PLIST 1.0//EN\" \"http://www.apple.com/DTDs/PropertyList-1.0.dtd\">\n\
<plist version=\"1.0\">\n<dict>\n\
\t<key>Label</key>\n\t<string>{LAUNCHD_LABEL}</string>\n\
\t<key>ProgramArguments</key>\n\t<array>\n\t\t<string>{p}</string>\n\t\t<string>start</string>\n\t\t<string>--protokoll</string>\n\t</array>\n\
\t<key>RunAtLoad</key>\n\t<true/>\n\
\t<key>KeepAlive</key>\n\t<dict>\n\t\t<key>Crashed</key>\n\t\t<true/>\n\t</dict>\n\
\t<key>ThrottleInterval</key>\n\t<integer>30</integer>\n\
\t<key>ProcessType</key>\n\t<string>Background</string>\n\
</dict>\n</plist>\n"
    )
}

/// Argumente für `reg.exe`, die den Autostart unter Windows eintragen (nur für den Benutzer, ohne Adminrechte).
/// Gestartet wird `mailbridge-dienst.exe`: gleiche Bridge, aber ohne Konsolenfenster.
pub fn reg_eintragen(dienst_programm: &str) -> Result<Vec<String>, String> {
    if dienst_programm.contains('"') || dienst_programm.contains('%') {
        return Err("Programmpfad enthaelt Anfuehrungs- oder Prozentzeichen".into());
    }
    Ok(["add", RUN_SCHLUESSEL, "/v", AUTOSTART_NAME, "/t", "REG_SZ", "/d", &format!("\"{dienst_programm}\""), "/f"]
        .map(str::to_owned)
        .to_vec())
}

fn reg(args: &[&str]) -> Result<bool, String> {
    Command::new("reg")
        .args(args)
        .stdin(std::process::Stdio::null())
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::null())
        .status()
        .map(|s| s.success())
        .map_err(|e| format!("reg.exe nicht ausfuehrbar: {e}"))
}

fn launchagent_pfad() -> Result<PathBuf, String> {
    std::env::var_os("HOME")
        .map(|h| PathBuf::from(h).join("Library").join("LaunchAgents").join(format!("{LAUNCHD_LABEL}.plist")))
        .ok_or_else(|| "HOME fehlt".to_owned())
}

fn launchctl(args: &[&str]) -> bool {
    Command::new("launchctl")
        .args(args)
        .stdin(std::process::Stdio::null())
        .stdout(std::process::Stdio::null())
        .stderr(std::process::Stdio::null())
        .status()
        .map(|s| s.success())
        .unwrap_or(false)
}

fn eigenes_programm() -> Result<PathBuf, String> {
    std::env::current_exe().map_err(|e| format!("eigener Programmpfad nicht bestimmbar: {e}"))
}

/// Richtet den Start bei der Anmeldung des Benutzers ein. Gibt einen Hinweistext zurück.
pub fn autostart_an() -> Result<String, String> {
    let programm = eigenes_programm()?;
    if cfg!(target_os = "macos") {
        let pfad = launchagent_pfad()?;
        let text = programm.to_str().ok_or("Programmpfad ist kein gueltiger Text")?;
        if let Some(o) = pfad.parent() {
            std::fs::create_dir_all(o).map_err(|e| format!("LaunchAgents-Ordner: {e}"))?;
        }
        std::fs::write(&pfad, launchagent(text)).map_err(|e| format!("LaunchAgent nicht geschrieben: {e}"))?;
        let p = pfad.to_string_lossy().into_owned();
        launchctl(&["unload", &p]);
        let geladen = launchctl(&["load", "-w", &p]);
        Ok(format!(
            "Autostart eingerichtet: {p}\n{}",
            if geladen { "Die Bridge laeuft jetzt im Hintergrund." } else { "Start ab der naechsten Anmeldung am Mac." }
        ))
    } else if cfg!(target_os = "windows") {
        let dienst = programm.with_file_name("mailbridge-dienst.exe");
        if !dienst.exists() {
            return Err(format!("{} fehlt (muss neben mailbridge.exe liegen)", dienst.display()));
        }
        let text = dienst.to_str().ok_or("Programmpfad ist kein gueltiger Text")?;
        let args = reg_eintragen(text)?;
        let args: Vec<&str> = args.iter().map(String::as_str).collect();
        if !reg(&args)? {
            return Err("Autostart-Eintrag nicht geschrieben".into());
        }
        Ok("Autostart eingerichtet (Start ohne Fenster ab der naechsten Anmeldung an Windows).".into())
    } else {
        Err("Autostart gibt es nur unter macOS und Windows".into())
    }
}

pub fn autostart_aus() -> Result<String, String> {
    if cfg!(target_os = "macos") {
        let pfad = launchagent_pfad()?;
        if pfad.exists() {
            launchctl(&["unload", "-w", &pfad.to_string_lossy()]);
            std::fs::remove_file(&pfad).map_err(|e| format!("LaunchAgent nicht entfernt: {e}"))?;
        }
        Ok("Autostart entfernt.".into())
    } else if cfg!(target_os = "windows") {
        if autostart_ist_an()? && !reg(&["delete", RUN_SCHLUESSEL, "/v", AUTOSTART_NAME, "/f"])? {
            return Err("Autostart-Eintrag nicht entfernt".into());
        }
        Ok("Autostart entfernt.".into())
    } else {
        Err("Autostart gibt es nur unter macOS und Windows".into())
    }
}

pub fn autostart_ist_an() -> Result<bool, String> {
    if cfg!(target_os = "macos") {
        Ok(launchagent_pfad()?.exists())
    } else if cfg!(target_os = "windows") {
        reg(&["query", RUN_SCHLUESSEL, "/v", AUTOSTART_NAME])
    } else {
        Ok(false)
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn launchagent_maskiert_den_pfad() {
        let t = launchagent("/Users/a&b/<x>/mailbridge");
        assert!(t.contains("<string>/Users/a&amp;b/&lt;x&gt;/mailbridge</string>"));
        assert!(t.contains("<string>start</string>") && t.contains("<string>--protokoll</string>"));
        assert!(t.contains("<key>RunAtLoad</key>"));
    }

    #[test]
    fn reg_argumente() {
        let a = reg_eintragen(r"C:\Program Files\OpenMail\mailbridge-dienst.exe").unwrap();
        assert_eq!(a[0], "add");
        assert_eq!(a[7], "\"C:\\Program Files\\OpenMail\\mailbridge-dienst.exe\"");
        assert!(reg_eintragen("C:\\a\"b.exe").is_err());
        assert!(reg_eintragen("C:\\%TEMP%\\b.exe").is_err());
    }

    #[test]
    fn browser_nur_http_adressen() {
        assert!(!browser_oeffnen("file:///etc/passwd"));
        assert!(!browser_oeffnen("javascript:alert(1)"));
        assert!(!browser_oeffnen("https://mail.example.test/\" & calc"));
    }

    #[test]
    fn sperre_nur_einmal() {
        let ordner = std::env::temp_dir().join(format!("mailbridge-sperre-{}", std::process::id()));
        ordner_anlegen(&ordner).unwrap();
        let a = Sperre::nehmen(&ordner).unwrap();
        assert!(a.is_some());
        assert!(Sperre::nehmen(&ordner).unwrap().is_none());
        drop(a);
        assert!(Sperre::nehmen(&ordner).unwrap().is_some());
        std::fs::remove_dir_all(&ordner).unwrap();
    }
}
