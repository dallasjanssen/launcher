package com.dallas.lounge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReadsTest {
    private fun meta(features: String, busy: Boolean = false, updatedAt: Long = 0L) =
        Meta(2, 140, parseFeatures(features), busy, updatedAt, "")

    @Test
    fun metaFeaturesDecideEverything() {
        assertEquals(Reads(true, true, true, false), decideReads(meta("channels,last,continue,image,busy"), 140))
        assertEquals(Reads(true, false, false, false), decideReads(meta("channels"), 140))
        assertEquals(Reads(false, true, false, false), decideReads(meta("last"), 140))
        assertEquals(Reads(false, false, true, false), decideReads(meta("continue"), 140))
        assertEquals(Reads.NONE, decideReads(meta(""), 140))
        // Meta wins over a version that would have allowed more.
        assertEquals(Reads(true, false, false, false), decideReads(meta("channels"), 500))
    }

    @Test
    fun withoutMetaTheVersionDecides() {
        assertEquals(Reads(false, false, false, true), decideReads(null, 0))
        assertEquals(Reads(false, false, false, true), decideReads(null, 95))
        assertEquals(Reads(true, false, false, false), decideReads(null, 96))
        assertEquals(Reads(true, false, false, false), decideReads(null, 127))
        assertEquals(Reads(true, true, true, false), decideReads(null, 128))
        assertEquals(Reads(true, true, true, false), decideReads(null, 200))
    }

    @Test
    fun notInstalledReadsNothingAndAsksForNothing() {
        assertEquals(Reads.NONE, decideReads(null, null))
    }

    @Test
    fun featuresParseLeniently() {
        assertEquals(setOf("channels", "last"), parseFeatures(" channels, last,,"))
        assertTrue(parseFeatures(null).isEmpty())
    }

    @Test
    fun staleBusyCountsAsNotBusy() {
        val now = 100_000_000_000L
        assertTrue(meta("busy", busy = true, updatedAt = now - 1_000).busyNow(now))
        assertFalse(meta("busy", busy = true, updatedAt = now - Meta.STALE_BUSY_MS - 1).busyNow(now))
        assertFalse(meta("busy", busy = true, updatedAt = 0).busyNow(now))
        assertFalse(meta("busy", busy = false, updatedAt = now).busyNow(now))
    }

    @Test
    fun refreshWaitsForTheEarliestFutureEndPlusOneSecond() {
        assertEquals(31_000L, millisUntilNextRefresh(listOf(100_000, 130_000, 5_000), 100_000 - 30_000))
        assertNull(millisUntilNextRefresh(emptyList(), 0))
        // Ends in the past (stale guide) are ignored, so there is no reload loop.
        assertNull(millisUntilNextRefresh(listOf(0L, 50L, 100L), 100L))
    }

    @Test
    fun progressIsComputedFromTheTimes() {
        assertEquals(0.5f, programProgress(1000, 3000, 2000)!!, 0.0001f)
        assertEquals(0f, programProgress(1000, 3000, 500)!!, 0f)
        assertEquals(1f, programProgress(1000, 3000, 9000)!!, 0f)
        assertNull(programProgress(3000, 3000, 3000))
        assertNull(programProgress(0, 0, 10))
    }
}
