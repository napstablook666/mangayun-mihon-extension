package eu.kanade.tachiyomi.extension.zh.mangayun

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pins the request-signing primitives to the values `cases.jsonl` records, so a salt or
 * canonicalization change shows up in the JVM tests as well as in `rust-anything diff`.
 */
class MangaYunSigningTest {
    @Test
    fun `pow challenge uses the current web salt`() {
        assertEquals(
            "9d2366df92f67c4809d5ea0a737a77ae98437e77494d8df7cbbb4a70794c7a8b",
            ymPowChallenge("/api/search", 42),
        )
        assertEquals(
            "66d4ac1433ff00f375e2826d0a8ade247e287441a9ca74228b2276ad7c18da9a",
            ymPowChallenge("a\uD83D\uDE00b\uD83D\uDE00c", 42),
        )
    }

    @Test
    fun `challenge hashes only the first twelve path units`() {
        assertEquals(
            ymPowChallenge("/chapter-images", 7),
            ymPowChallenge("/chapter-images/" + "x".repeat(40), 7),
        )
    }

    @Test
    fun `signature canonicalization`() {
        assertEquals("", ymBodyHash(""))
        assertEquals(
            "8c0a74664ad974a8102d2cc8964e1656b1e86f113819ddf63f5b9c12629d005b",
            ymSignature("/api/search", "abc123", "1700000000000", "nonce123", 123, "c1"),
        )
    }

    @Test
    fun `proof is deterministic and bounded`() {
        val first = ymSolveProof("c", "1", "n")
        assertEquals(first, ymSolveProof("c", "1", "n"))
        assertEquals(true, first in 0..YM_POW_MAX_ITERATIONS)
    }
}
