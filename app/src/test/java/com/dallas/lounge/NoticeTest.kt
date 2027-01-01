package com.dallas.lounge

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

class NoticeTest {
    private val received = LinkedBlockingQueue<TvNotice>()
    private val server = NoticeServer(0, "secret") { received.add(it) }

    @Before
    fun start() {
        server.start()
        val deadline = System.currentTimeMillis() + 5_000
        while (server.boundPort == 0 && System.currentTimeMillis() < deadline) Thread.sleep(5)
    }

    @After
    fun stop() = server.stop()

    private fun raw(request: ByteArray): String =
        Socket(InetAddress.getLoopbackAddress(), server.boundPort).use {
            it.soTimeout = 5_000
            it.getOutputStream().write(request)
            it.getInputStream().readBytes().toString(Charsets.UTF_8)
        }

    private fun send(
        body: String,
        key: String? = "secret",
        method: String = "POST",
        path: String = "/notify",
    ): String {
        val bytes = body.toByteArray()
        val auth = if (key == null) "" else "authorization: Bearer $key\r\n"
        return raw("$method $path HTTP/1.1\r\nHost: tv\r\n${auth}Content-Length: ${bytes.size}\r\n\r\n".toByteArray() + bytes)
    }

    @Test
    fun aMessageArrives() {
        assertTrue(send("""{"title": "Café door", "message": "Open"}""").startsWith("HTTP/1.1 200 OK"))
        assertEquals(TvNotice("Café door", "Open"), received.poll(2, TimeUnit.SECONDS))
    }

    @Test
    fun theKeyIsRequired() {
        assertTrue(send("""{"title": "x"}""", key = null).startsWith("HTTP/1.1 401"))
        assertTrue(send("""{"title": "x"}""", key = "secre").startsWith("HTTP/1.1 401"))
        assertTrue(send("""{"title": "x"}""", key = "", path = "/other").startsWith("HTTP/1.1 401"))
        assertNull(received.poll())
    }

    @Test
    fun otherRequestsAreRefused() {
        assertTrue(send("", method = "GET").startsWith("HTTP/1.1 405"))
        assertTrue(send("{}", path = "/").startsWith("HTTP/1.1 404"))
        assertTrue(send("not json").contains("JSON object"))
        assertTrue(raw("POST /notify HTTP/1.1\r\nContent-Length: 99999999\r\n\r\n".toByteArray()).startsWith("HTTP/1.1 413"))
        assertTrue(raw("nonsense\r\n\r\n".toByteArray()).startsWith("HTTP/1.1 401"))
        assertNull(received.poll())
        // Still answering afterwards.
        assertTrue(send("""{"message": "x"}""").startsWith("HTTP/1.1 200"))
    }

    @Test
    fun everyField() {
        val n = TvNotice.parse(
            """{"title": " Door ", "message": "Hi", "image": "http://ha/x.jpg", "color": "#FF5252", "duration": "20", "tag": "door"}"""
        )
        assertEquals(TvNotice("Door", "Hi", "http://ha/x.jpg", 0xFFFF5252.toInt(), 20, "door"), n)
    }

    @Test
    fun emptyFieldsFromTemplatesCountAsMissing() {
        val n = TvNotice.parse("""{"title": "Door", "message": null, "image": "", "color": "", "duration": null, "tag": ""}""")
        assertEquals(TvNotice("Door", ""), n)
    }

    @Test
    fun durationsStayReasonable() {
        assertEquals(120, TvNotice.parse("""{"title": "x", "duration": 99999}""").seconds)
        assertEquals(1, TvNotice.parse("""{"title": "x", "duration": 0.5}""").seconds)
    }

    @Test
    fun badFieldsSayWhatIsWrong() {
        for (body in listOf(
            "{}", """{"title": " "}""", """{"title": "x", "image": "file:///data/x"}""",
            """{"title": "x", "color": "red"}""", """{"title": "x", "color": "-12345"}""",
            """{"title": "x", "duration": "soon"}""", """{"title": "x", "duration": -1}""",
        )) {
            try {
                TvNotice.parse(body)
                fail("Accepted $body")
            } catch (e: TvNotice.Invalid) {
                assertTrue(e.message!!.isNotBlank())
            }
        }
    }
}
