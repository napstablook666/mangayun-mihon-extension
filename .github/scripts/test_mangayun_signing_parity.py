"""Replay the MangaYun signing fixtures and compare the Kotlin and Rust constants.

The Rust port (`src/zh/mangayun/rust/core-rs`) is not built by the release workflow,
and the challenge salt lives in both the Kotlin core and the Rust port. A rotation
that updates only one side, or a `cases.jsonl` left on an old salt, would otherwise
ship silently.
"""

from __future__ import annotations

import hashlib
import json
import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
CORE = ROOT / "src/zh/mangayun/src/eu/kanade/tachiyomi/extension/zh/mangayun/core/MangaYunCore.kt"
PORT = ROOT / "src/zh/mangayun/rust/core-rs/src/port.rs"
CASES = ROOT / "src/zh/mangayun/rust/core-rs/cases.jsonl"


def kotlin_constant(name: str) -> str:
    text = CORE.read_text(encoding="utf-8")
    match = re.search(rf'const val {name} = ("[^"]*"|\d+)', text)
    if match is None:
        raise ValueError(f"constant {name} not found in {CORE}")
    value = match.group(1)
    return value[1:-1] if value.startswith('"') else value


def rust_constant(name: str) -> str:
    text = PORT.read_text(encoding="utf-8")
    match = re.search(rf'const {name}: &str = "([^"]*)";', text)
    if match is None:
        raise ValueError(f"constant {name} not found in {PORT}")
    return match.group(1)


def rust_number(name: str) -> str:
    text = PORT.read_text(encoding="utf-8")
    match = re.search(rf"const {name}: \w+ = (\d+);", text)
    if match is None:
        raise ValueError(f"constant {name} not found in {PORT}")
    return match.group(1)


def utf8(text: str) -> bytes:
    """Java's UTF-8 encoder turns an unpaired surrogate into `?`."""
    return text.encode("utf-8", errors="replace")


def take_utf16_units(text: str, count: int) -> bytes:
    """Kotlin's `String.take(n)` counts UTF-16 code units, not code points."""
    cut = text.encode("utf-16-le", errors="surrogatepass")[: count * 2]
    return utf8(cut.decode("utf-16-le", errors="surrogatepass"))


def pow_challenge(path: str, epoch_millis: int, salt: str) -> str:
    return hashlib.sha256(
        utf8(salt) + b"|" + str(epoch_millis).encode() + b"|" + take_utf16_units(path, 12),
    ).hexdigest()


def solve_proof(challenge: str, timestamp: str, nonce: str, feat: str, cap: int) -> int:
    for counter in range(cap):
        digest = hashlib.sha256(utf8(f"{challenge}:{timestamp}:{nonce}:{feat}:{counter}")).hexdigest()
        if digest.startswith("00"):
            return counter
    return cap


def body_hash(body: str) -> str:
    return "" if body == "" else hashlib.sha256(utf8(body)).hexdigest()


def signature(path: str, digest: str, timestamp: str, nonce: str, proof: str, challenge: str, feat: str) -> str:
    return hashlib.sha256(utf8(f"{path}|{digest}|{timestamp}|{nonce}|{feat}|{proof}|{challenge}")).hexdigest()


class MangaYunSigningParityTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls) -> None:
        cls.salt = kotlin_constant("YM_SALT")
        cls.feat = kotlin_constant("YM_FEAT")
        cls.cap = int(kotlin_constant("YM_POW_MAX_ITERATIONS"))

    def test_rust_port_constants_match_kotlin(self) -> None:
        self.assertEqual(self.salt, rust_constant("YM_SALT"))
        self.assertEqual(self.feat, rust_constant("YM_FEAT"))
        self.assertEqual(str(self.cap), rust_number("YM_POW_MAX_ITERATIONS"))

    def test_fixtures_replay_against_kotlin_salt(self) -> None:
        replay = {
            "sha256Hex": lambda text: hashlib.sha256(utf8(text)).hexdigest(),
            "ymPowChallenge": lambda path, epoch: pow_challenge(path, epoch, self.salt),
            "ymSolveProof": lambda challenge, ts, nonce: solve_proof(challenge, ts, nonce, self.feat, self.cap),
            "ymBodyHash": body_hash,
            "ymSignature": lambda path, digest, ts, nonce, proof, challenge: signature(
                path,
                digest,
                ts,
                nonce,
                proof,
                challenge,
                self.feat,
            ),
        }
        seen: dict[str, int] = {}
        lines = CASES.read_text(encoding="utf-8").splitlines()
        for line_number, line in enumerate(lines, 1):
            if not line.strip():
                continue
            case = json.loads(line)
            name = case["fn"]
            self.assertIn(name, replay, f"cases.jsonl:{line_number}")
            actual = replay[name](*case["args"])
            self.assertEqual(case["ok"], actual, f"cases.jsonl:{line_number} {name}")
            seen[name] = seen.get(name, 0) + 1
        self.assertEqual(set(seen), set(replay), "every signing primitive needs fixtures")
        self.assertGreater(seen["ymPowChallenge"], 0)


if __name__ == "__main__":
    unittest.main()
