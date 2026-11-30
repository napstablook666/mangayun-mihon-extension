//! The Rust port of `src/eu/kanade/tachiyomi/extension/zh/mangayun/core/`.
//!
//! Port of `MangaYunCore.kt`: the MangaYun request-signing primitives
//! (`sha256Hex`, `ymPowChallenge`, `ymSolveProof`, `ymBodyHash`, `ymSignature`).

#![forbid(unsafe_code)]

use sha2::{Digest, Sha256};

const YM_SALT: &str = "ym-cloud_ream-2026_v9-aegis_3c";
const YM_FEAT: &str = "f";
const YM_POW_MAX_ITERATIONS: i64 = 4096;

fn sha256_hex_bytes(bytes: &[u8]) -> String {
    let mut hasher = Sha256::new();
    hasher.update(bytes);
    let digest = hasher.finalize();
    let mut out = String::with_capacity(64);
    for byte in digest {
        out.push_str(&format!("{byte:02x}"));
    }
    out
}

/// Kotlin's `String.take(n)` counts UTF-16 code units, not characters: an emoji is two.
/// Returns the first `n` UTF-16 code units as UTF-8 bytes, an unpaired surrogate as `?`,
/// as Java's UTF-8 encoder would.
pub fn take_utf16_units(s: &str, n: usize) -> Vec<u8> {
    let units: Vec<u16> = s.encode_utf16().collect();
    let cut = units.len().min(n);
    let mut out = Vec::new();
    let mut chars = units[..cut].iter();
    while let Some(&u) = chars.next() {
        if (0xD800..=0xDBFF).contains(&u) {
            if let Some(&lo) = chars.next().filter(|&&lo| (0xDC00..=0xDFFF).contains(&lo)) {
                let c =
                    char::from_u32(0x10000 + ((u as u32 - 0xD800) << 10) + (lo as u32 - 0xDC00))
                        .unwrap();
                let mut buf = [0u8; 4];
                out.extend_from_slice(c.encode_utf8(&mut buf).as_bytes());
                continue;
            }
            out.push(b'?');
        } else if (0xDC00..=0xDFFF).contains(&u) {
            out.push(b'?');
        } else {
            let c = char::from_u32(u as u32).unwrap();
            let mut buf = [0u8; 4];
            out.extend_from_slice(c.encode_utf8(&mut buf).as_bytes());
        }
    }
    out
}

/// Port of `sha256Hex` (`src/eu/kanade/tachiyomi/extension/zh/mangayun/core/MangaYunCore.kt:11`).
pub fn sha256_hex(input: String) -> Result<String, String> {
    Ok(sha256_hex_bytes(input.as_bytes()))
}

/// Port of `ymPowChallenge` (`src/eu/kanade/tachiyomi/extension/zh/mangayun/core/MangaYunCore.kt:15`).
pub fn ym_pow_challenge(path: String, epoch_millis: i64) -> Result<String, String> {
    let prefix = String::from_utf8(take_utf16_units(&path, 12)).unwrap_or_default();
    let input = format!("{YM_SALT}|{epoch_millis}|{prefix}");
    Ok(sha256_hex_bytes(input.as_bytes()))
}

/// Port of `ymSolveProof` (`src/eu/kanade/tachiyomi/extension/zh/mangayun/core/MangaYunCore.kt:17`).
pub fn ym_solve_proof(challenge: String, timestamp: String, nonce: String) -> Result<i64, String> {
    for counter in 0..YM_POW_MAX_ITERATIONS {
        let input = format!("{challenge}:{timestamp}:{nonce}:{YM_FEAT}:{counter}");
        let digest = sha256_hex_bytes(input.as_bytes());
        if digest.as_str().starts_with("00") {
            return Ok(counter);
        }
    }
    Ok(YM_POW_MAX_ITERATIONS)
}

/// Port of `ymBodyHash` (`src/eu/kanade/tachiyomi/extension/zh/mangayun/core/MangaYunCore.kt:25`).
pub fn ym_body_hash(body: String) -> Result<String, String> {
    if body.is_empty() {
        Ok(String::new())
    } else {
        Ok(sha256_hex_bytes(body.as_bytes()))
    }
}

/// Port of `ymSignature` (`src/eu/kanade/tachiyomi/extension/zh/mangayun/core/MangaYunCore.kt:27`).
pub fn ym_signature(
    path: String,
    body_hash: String,
    timestamp: String,
    nonce: String,
    proof: i64,
    challenge: String,
) -> Result<String, String> {
    let input = format!("{path}|{body_hash}|{timestamp}|{nonce}|{YM_FEAT}|{proof}|{challenge}");
    Ok(sha256_hex_bytes(input.as_bytes()))
}
