//! mailbridge: Kommandozeilen-Programm für macOS und Windows. Alles Weitere steht in `lib.rs`.

fn main() -> std::process::ExitCode {
    let args: Vec<String> = std::env::args().skip(1).collect();
    mailbridge::lauf(&args)
}
