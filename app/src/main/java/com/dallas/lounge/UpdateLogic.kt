package com.dallas.lounge

import java.security.MessageDigest

/** Pure decisions for the updater: digest parsing and comparison, signature precheck, release choice. No Android types. */
object UpdateLogic {
    /** A published build: its number, APK url and the optional GitHub asset digest as lowercase hex. */
    data class Candidate(val code: Int, val apkUrl: String, val sha256: String?)

    /** The hex of a GitHub asset `digest` value such as `sha256:ab12...`, or null for anything else. */
    fun parseDigest(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (!value.startsWith("sha256:", ignoreCase = true)) return null
        val hex = value.substring(7).lowercase()
        return hex.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
    }

    /** True when there is nothing to check against ([expected] null) or the hashes are equal. */
    fun digestMatches(expected: String?, actual: String): Boolean =
        expected == null || expected.equals(actual, ignoreCase = true)

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    fun sha256Hex(bytes: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(bytes))

    /** The newest candidate newer than [currentCode], or null. */
    fun pickLatest(candidates: List<Candidate>, currentCode: Long): Candidate? =
        candidates.filter { it.code > currentCode }.maxByOrNull { it.code }

    enum class SignatureCheck { MATCH, MISMATCH, UNKNOWN }

    /**
     * Compares certificate hashes. [installed] is the installed app's current signers, [installedHistory]
     * its past signers (key rotation), [archive] the new APK's signers. A null or empty set means the
     * platform could not tell (before Android 9, or an unreadable file), which is UNKNOWN.
     */
    fun signatureCheck(installed: Set<String>?, installedHistory: Set<String>, archive: Set<String>?): SignatureCheck {
        if (installed.isNullOrEmpty() || archive.isNullOrEmpty()) return SignatureCheck.UNKNOWN
        if (archive == installed) return SignatureCheck.MATCH
        // After a key rotation the installed app's lineage still lists the old certificate.
        if (archive.size == 1 && archive.first() in installedHistory) return SignatureCheck.MATCH
        return SignatureCheck.MISMATCH
    }

    /**
     * Whether the install may go ahead. A manual install proceeds on UNKNOWN because Android still
     * checks the signature itself; an unattended one needs a positive MATCH.
     */
    fun signatureAllowsInstall(check: SignatureCheck, requireKnown: Boolean): Boolean = when (check) {
        SignatureCheck.MATCH -> true
        SignatureCheck.MISMATCH -> false
        SignatureCheck.UNKNOWN -> !requireKnown
    }

    const val DIFFERENT_KEY_MESSAGE = "This build is signed with a different key"
}
