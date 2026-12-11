package com.dallas.lounge

import com.dallas.lounge.UpdateLogic.SignatureCheck
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateLogicTest {
    private val hex = "a".repeat(64)

    @Test fun parsesSha256Digest() {
        assertEquals(hex, UpdateLogic.parseDigest("sha256:$hex"))
        assertEquals(hex, UpdateLogic.parseDigest(" SHA256:${hex.uppercase()} "))
    }

    @Test fun rejectsOtherDigests() {
        assertNull(UpdateLogic.parseDigest(null))
        assertNull(UpdateLogic.parseDigest(""))
        assertNull(UpdateLogic.parseDigest("sha1:$hex"))
        assertNull(UpdateLogic.parseDigest("sha256:abc"))
        assertNull(UpdateLogic.parseDigest("sha256:" + "z".repeat(64)))
    }

    @Test fun digestCompare() {
        assertTrue(UpdateLogic.digestMatches(null, hex))
        assertTrue(UpdateLogic.digestMatches(hex, hex.uppercase()))
        assertFalse(UpdateLogic.digestMatches(hex, "b".repeat(64)))
    }

    @Test fun sha256OfKnownInput() {
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", UpdateLogic.sha256Hex("abc".toByteArray()))
    }

    @Test fun picksNewestAboveCurrent() {
        val list = listOf(
            UpdateLogic.Candidate(5, "u5", null),
            UpdateLogic.Candidate(9, "u9", hex),
            UpdateLogic.Candidate(7, "u7", null),
        )
        assertEquals(9, UpdateLogic.pickLatest(list, 7)?.code)
        assertNull(UpdateLogic.pickLatest(list, 9))
        assertNull(UpdateLogic.pickLatest(emptyList(), 0))
    }

    @Test fun signatureDecisions() {
        val a = setOf("aa")
        val b = setOf("bb")
        assertEquals(SignatureCheck.MATCH, UpdateLogic.signatureCheck(a, a, a))
        assertEquals(SignatureCheck.MISMATCH, UpdateLogic.signatureCheck(a, a, b))
        assertEquals(SignatureCheck.MATCH, UpdateLogic.signatureCheck(b, setOf("aa", "bb"), a))
        assertEquals(SignatureCheck.UNKNOWN, UpdateLogic.signatureCheck(null, emptySet(), a))
        assertEquals(SignatureCheck.UNKNOWN, UpdateLogic.signatureCheck(a, a, emptySet()))
    }

    @Test fun precheckPolicy() {
        assertTrue(UpdateLogic.signatureAllowsInstall(SignatureCheck.MATCH, true))
        assertFalse(UpdateLogic.signatureAllowsInstall(SignatureCheck.MISMATCH, false))
        assertTrue(UpdateLogic.signatureAllowsInstall(SignatureCheck.UNKNOWN, false))
        assertFalse(UpdateLogic.signatureAllowsInstall(SignatureCheck.UNKNOWN, true))
    }
}
