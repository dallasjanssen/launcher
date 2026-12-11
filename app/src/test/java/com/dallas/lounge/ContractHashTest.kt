package com.dallas.lounge

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.security.MessageDigest

/** Contract.kt is copied into Cable TV too. Both repos pin the same hash so the copies cannot drift apart. */
class ContractHashTest {
    private fun projectFile(relative: String): File {
        // Gradle runs unit tests with the module directory (app) as the working directory.
        val inModule = File(relative)
        return if (inModule.exists()) inModule else File("app/$relative")
    }

    @Test
    fun sourceMatchesCheckedInHash() {
        val source = projectFile("src/main/java/com/dallas/lounge/Contract.kt").readText(Charsets.UTF_8)
        val body = source.replace("\r\n", "\n").split("\n")
            .let { lines ->
                val i = lines.indexOfFirst { it.startsWith("package ") }
                lines.filterIndexed { index, _ -> index != i }
            }
            .joinToString("\n")
        val actual = MessageDigest.getInstance("SHA-256").digest(body.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        val expected = (projectFile("../contract.sha256").takeIf { it.exists() } ?: File("contract.sha256"))
            .readText().trim()
        assertEquals(expected, actual)
    }

    @Test
    fun columnPositionsMatchTheNames() {
        assertEquals("id", COL_ID)
        assertEquals("number", COL_NUMBER)
        assertEquals("name", COL_NAME)
        assertEquals("logo", COL_LOGO)
        assertEquals("now_title", COL_NOW_TITLE)
        assertEquals("now_start", COL_NOW_START)
        assertEquals("now_end", COL_NOW_END)
        assertEquals("next_title", COL_NEXT_TITLE)
        assertEquals(listOf("id", "title", "subtitle", "progress", "minutes_left", "image"),
            listOf(COL_C_ID, COL_C_TITLE, COL_C_SUBTITLE, COL_C_PROGRESS, COL_C_MINUTES_LEFT, COL_C_IMAGE))
        assertEquals(listOf("contract", "build", "features", "busy", "updated_at", "profile"),
            listOf(COL_M_CONTRACT, COL_M_BUILD, COL_M_FEATURES, COL_M_BUSY, COL_M_UPDATED_AT, COL_M_PROFILE))
    }
}
