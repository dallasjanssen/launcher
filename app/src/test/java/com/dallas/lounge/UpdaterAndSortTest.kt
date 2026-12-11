package com.dallas.lounge

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdaterAndSortTest {
    @Test
    fun buildNumberReadsOnlyBuildTags() {
        assertEquals(42, Updater.buildNumber("build-42"))
        assertEquals(7, Updater.buildNumber("build-007"))
        assertNull(Updater.buildNumber("v1.0"))
        assertNull(Updater.buildNumber("build-"))
        assertNull(Updater.buildNumber("build-12-beta"))
        assertNull(Updater.buildNumber(""))
    }

    private data class App(val pkg: String, val label: String)

    private fun sort(order: List<String>, vararg apps: App) =
        sortByOrder(apps.toList(), order, { it.pkg }, { it.label }).map { it.pkg }

    @Test
    fun savedOrderFirstThenNewAppsAlphabetically() {
        val a = App("p.a", "Zebra")
        val b = App("p.b", "apple")
        val c = App("p.c", "Mango")
        val d = App("p.d", "banana")
        assertEquals(listOf("p.c", "p.a", "p.b", "p.d"), sort(listOf("p.c", "p.a"), a, b, c, d))
    }

    @Test
    fun noSavedOrderIsAlphabeticalIgnoringCase() {
        assertEquals(listOf("p.b", "p.d", "p.c", "p.a"), sort(emptyList(), App("p.a", "Zebra"), App("p.b", "apple"), App("p.c", "Mango"), App("p.d", "banana")))
    }

    @Test
    fun unknownPackagesInTheOrderAreIgnored() {
        assertEquals(listOf("p.b", "p.a"), sort(listOf("gone", "p.b", "p.a"), App("p.a", "A"), App("p.b", "B")))
    }
}
