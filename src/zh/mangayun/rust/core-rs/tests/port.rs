use core_rs::port::{
    take_utf16_units, ym_body_hash, ym_pow_challenge, ym_signature, ym_solve_proof,
};

#[test]
fn sha256_hex_known_vectors() {
    assert_eq!(
        core_rs::port::sha256_hex("".to_string()).unwrap(),
        "e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855"
    );
    assert_eq!(
        core_rs::port::sha256_hex("abc".to_string()).unwrap(),
        "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"
    );
}

#[test]
fn body_hash_empty_is_empty() {
    assert_eq!(ym_body_hash("".to_string()).unwrap(), "");
    assert_eq!(
        ym_body_hash("hello".to_string()).unwrap(),
        "2cf24dba5fb0a30e26e83b2ac5b9e29e1b161e5c1fa7425e73043362938b9824"
    );
}

#[test]
fn pow_challenge_vector() {
    assert_eq!(
        ym_pow_challenge("/api/search".to_string(), 42).unwrap(),
        "ae0f856fc20fcd720142a639d8f073c65c6a7443c12ab0f3f3ff302d2c0b12df"
    );
}

#[test]
fn signature_vector() {
    assert_eq!(
        ym_signature(
            "/api/search".to_string(),
            "abc123".to_string(),
            "1700000000000".to_string(),
            "nonce123".to_string(),
            123,
            "c1".to_string(),
        )
        .unwrap(),
        "8c0a74664ad974a8102d2cc8964e1656b1e86f113819ddf63f5b9c12629d005b"
    );
}

#[test]
fn solve_proof_is_deterministic_and_bounded() {
    let a = ym_solve_proof("c".to_string(), "1".to_string(), "n".to_string()).unwrap();
    let b = ym_solve_proof("c".to_string(), "1".to_string(), "n".to_string()).unwrap();
    assert_eq!(a, b);
    assert!((0..=4096).contains(&a));
}

#[test]
fn take_utf16_units_counts_surrogates() {
    assert_eq!(
        take_utf16_units("emoji 👍🏽 mix", 12),
        "emoji 👍🏽 m".as_bytes()
    );
}
