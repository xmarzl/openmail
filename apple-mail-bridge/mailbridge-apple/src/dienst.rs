//! mailbridge-dienst: dieselbe Bridge für den Autostart. Startet immer `start --protokoll`.
//! Unter Windows ohne Konsolenfenster; Meldungen stehen dann nur in der Protokolldatei im Datenordner.
#![cfg_attr(windows, windows_subsystem = "windows")]

fn main() -> std::process::ExitCode {
    let mut args = vec!["start".to_owned(), "--protokoll".to_owned()];
    args.extend(std::env::args().skip(1));
    mailbridge::lauf(&args)
}
