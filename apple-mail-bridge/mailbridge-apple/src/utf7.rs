//! Ordnernamen in IMAP: "modified UTF-7" (RFC 3501, 5.1.3). Intern rechnet die Bridge mit UTF-8.

use base64::Engine;
use base64::engine::general_purpose::STANDARD_NO_PAD;

pub fn kodieren(name: &str) -> String {
    let mut aus = String::new();
    let mut warte: Vec<u16> = Vec::new();
    let leeren = |warte: &mut Vec<u16>, aus: &mut String| {
        if warte.is_empty() {
            return;
        }
        let roh: Vec<u8> = warte.iter().flat_map(|u| u.to_be_bytes()).collect();
        aus.push('&');
        aus.push_str(&STANDARD_NO_PAD.encode(roh).replace('/', ","));
        aus.push('-');
        warte.clear();
    };
    for c in name.chars() {
        if (' '..='~').contains(&c) {
            leeren(&mut warte, &mut aus);
            if c == '&' {
                aus.push_str("&-");
            } else {
                aus.push(c);
            }
        } else {
            let mut puffer = [0u16; 2];
            warte.extend_from_slice(c.encode_utf16(&mut puffer));
        }
    }
    leeren(&mut warte, &mut aus);
    aus
}

/// Unlesbare Namen bleiben, wie sie sind (verlustbehaftet als UTF-8 gelesen).
pub fn dekodieren(roh: &[u8]) -> String {
    let text = String::from_utf8_lossy(roh);
    let mut aus = String::new();
    let mut rest = text.as_ref();
    while let Some(p) = rest.find('&') {
        aus.push_str(&rest[..p]);
        rest = &rest[p + 1..];
        let Some(e) = rest.find('-') else {
            return text.into_owned();
        };
        if e == 0 {
            aus.push('&');
        } else {
            let Ok(bytes) = STANDARD_NO_PAD.decode(rest[..e].replace(',', "/")) else {
                return text.into_owned();
            };
            if bytes.len() % 2 != 0 {
                return text.into_owned();
            }
            let worte: Vec<u16> = bytes.chunks(2).map(|c| u16::from_be_bytes([c[0], c[1]])).collect();
            match String::from_utf16(&worte) {
                Ok(s) => aus.push_str(&s),
                Err(_) => return text.into_owned(),
            }
        }
        rest = &rest[e + 1..];
    }
    aus.push_str(rest);
    aus
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn hin_und_zurueck() {
        for (klar, kodiert) in [
            ("INBOX", "INBOX"),
            ("Entwürfe", "Entw&APw-rfe"),
            ("A & B", "A &- B"),
            ("Gelöschte Elemente", "Gel&APY-schte Elemente"),
            ("日本語", "&ZeVnLIqe-"),
            ("a/😀", "a/&2D3eAA-"),
        ] {
            assert_eq!(kodieren(klar), kodiert);
            assert_eq!(dekodieren(kodiert.as_bytes()), klar);
        }
    }

    #[test]
    fn kaputte_namen_bleiben() {
        assert_eq!(dekodieren(b"a&b"), "a&b");
        assert_eq!(dekodieren(b"a&!!-b"), "a&!!-b");
    }
}
