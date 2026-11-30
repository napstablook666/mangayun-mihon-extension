package eu.kanade.tachiyomi.extension.zh.mangayun

import java.security.MessageDigest

const val YM_SALT = "ym-cloud_ream-2026_v9-aegis_3c"
const val YM_FEAT = "f"
const val YM_POW_CHARS = "abcdefghijklmnopqrstuvwxyz0123456789"
const val YM_POW_EPOCH_MS = 300_000L
const val YM_POW_MAX_ITERATIONS = 4096

fun sha256Hex(input: String): String = MessageDigest.getInstance("SHA-256")
    .digest(input.toByteArray(Charsets.UTF_8))
    .joinToString("") { "%02x".format(it) }

fun ymPowChallenge(path: String, epochMillis: Long): String = sha256Hex("$YM_SALT|$epochMillis|${path.take(12)}")

fun ymSolveProof(challenge: String, timestamp: String, nonce: String): Int {
    repeat(YM_POW_MAX_ITERATIONS) { counter ->
        val digest = sha256Hex("$challenge:$timestamp:$nonce:$YM_FEAT:$counter")
        if (digest[0] == '0' && digest[1] == '0') return counter
    }
    return YM_POW_MAX_ITERATIONS
}

fun ymBodyHash(body: String): String = if (body.isEmpty()) "" else sha256Hex(body)

fun ymSignature(
    path: String,
    bodyHash: String,
    timestamp: String,
    nonce: String,
    proof: Int,
    challenge: String,
): String = sha256Hex("$path|$bodyHash|$timestamp|$nonce|$YM_FEAT|$proof|$challenge")
