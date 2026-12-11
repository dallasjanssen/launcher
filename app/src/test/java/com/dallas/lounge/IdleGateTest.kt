package com.dallas.lounge

import com.dallas.lounge.IdleGate.Meta
import com.dallas.lounge.IdleGate.Verdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdleGateTest {
    private val now = 1_000_000_000_000L
    private val hour = 3_600_000L
    private val idle = Meta(0, now - hour)

    private fun decide(h: Int = 3, meta: Meta? = idle, visible: Boolean = false, silent: Boolean = true) =
        IdleGate.decide(h, now, meta, visible, silent)

    @Test fun windowIsTwoToFiveExclusive() {
        assertFalse(IdleGate.inWindow(1))
        assertTrue(IdleGate.inWindow(2))
        assertTrue(IdleGate.inWindow(4))
        assertFalse(IdleGate.inWindow(5))
        assertFalse(IdleGate.inWindow(14))
    }

    @Test fun goesWhenEverythingHolds() = assertEquals(Verdict.GO, decide())

    @Test fun outsideWindow() = assertEquals(Verdict.OUTSIDE_WINDOW, decide(h = 20))

    @Test fun noMetaNeverInstalls() = assertEquals(Verdict.META_UNAVAILABLE, decide(meta = null))

    @Test fun freshBusyBlocks() = assertEquals(Verdict.BUSY, decide(meta = Meta(1, now - hour)))

    @Test fun staleBusyCountsAsIdle() {
        assertEquals(Verdict.GO, decide(meta = Meta(1, now - 7 * hour)))
        assertEquals(Verdict.BUSY, decide(meta = Meta(1, now - 6 * hour)))
        assertEquals(Verdict.GO, decide(meta = Meta(1, 0)))
    }

    @Test fun visibleLoungeBlocks() = assertEquals(Verdict.LOUNGE_VISIBLE, decide(visible = true))

    @Test fun needsSilentInstall() = assertEquals(Verdict.NOT_SILENT, decide(silent = false))
}
