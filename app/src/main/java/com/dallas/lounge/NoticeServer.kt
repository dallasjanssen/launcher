package com.dallas.lounge

import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Listens on the home network for messages from Home Assistant: POST /notify with a JSON body and
 * "Authorization: Bearer <key>". It answers that one request and nothing else.
 *
 * [onNotice] runs on a background thread.
 */
class NoticeServer(
    private val port: Int,
    private val key: String,
    private val onNotice: (TvNotice) -> Unit,
) {
    @Volatile private var stopped = false
    @Volatile private var socket: ServerSocket? = null

    // Two at a time with a short queue, so a flood of connections can't pile up threads.
    private val workers = ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS, ArrayBlockingQueue(8))
        .apply { allowCoreThreadTimeOut(true) }

    /** The port in use, or 0 before it is listening. */
    val boundPort: Int get() = socket?.localPort ?: 0

    fun start() {
        thread(name = "notices", isDaemon = true) {
            while (!stopped) {
                // The port can still be taken for a moment after Lounge updates itself, so keep trying.
                runCatching { listen() }
                if (!stopped) runCatching { Thread.sleep(RETRY_MS) }
            }
        }
    }

    fun stop() {
        stopped = true
        runCatching { socket?.close() }
        workers.shutdownNow()
    }

    private fun listen() {
        ServerSocket().use { server ->
            server.reuseAddress = true
            server.bind(InetSocketAddress(port), 8)
            socket = server
            // stop() may have run before there was a socket to close.
            while (!stopped) {
                val client = server.accept()
                try {
                    workers.execute { client.use { runCatching { answer(it) } } }
                } catch (e: RejectedExecutionException) {
                    runCatching { client.close() }
                }
            }
        }
    }

    private class Refused(val status: String, message: String) : Exception(message)

    private fun answer(client: Socket) {
        client.soTimeout = READ_TIMEOUT_MS
        val (status, body) = try {
            onNotice(read(BufferedInputStream(client.getInputStream())))
            "200 OK" to JSONObject().put("ok", true)
        } catch (e: Refused) {
            e.status to JSONObject().put("ok", false).put("error", e.message)
        } catch (e: TvNotice.Invalid) {
            "400 Bad Request" to JSONObject().put("ok", false).put("error", e.message)
        }
        val bytes = body.toString().toByteArray()
        client.getOutputStream().apply {
            write(
                ("HTTP/1.1 $status\r\nContent-Type: application/json\r\n" +
                    "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray()
            )
            write(bytes)
            flush()
        }
    }

    private fun read(input: InputStream): TvNotice {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(REQUEST_LIMIT_MS)
        val head = readHead(input, deadline).split("\r\n")
        val headers = head.drop(1).mapNotNull { line ->
            val colon = line.indexOf(':')
            if (colon < 1) null else line.substring(0, colon).trim().lowercase() to line.substring(colon + 1).trim()
        }.toMap()

        val length = headers["content-length"]?.toIntOrNull() ?: 0
        if (length !in 0..MAX_BODY) throw Refused("413 Content Too Large", "The message is too long")
        // Read the body before refusing anything, or closing the socket could cut the answer off.
        val body = ByteArray(length)
        var got = 0
        while (got < length) {
            checkTime(deadline)
            val n = input.read(body, got, length - got)
            if (n < 0) throw IOException("Connection closed early")
            got += n
        }

        // The key comes first, so nothing about the service shows without it.
        val sent = headers["authorization"].orEmpty()
        if (!MessageDigest.isEqual(sent.toByteArray(), "Bearer $key".toByteArray())) {
            throw Refused("401 Unauthorized", "Wrong or missing key")
        }
        val request = head[0].split(' ')
        if (request.getOrNull(1)?.substringBefore('?') != "/notify") throw Refused("404 Not Found", "Use /notify")
        if (request[0] != "POST") throw Refused("405 Method Not Allowed", "Use POST")
        if (headers["content-length"] == null) throw Refused("411 Length Required", "Send Content-Length")
        return TvNotice.parse(body.toString(Charsets.UTF_8))
    }

    /** The request line and headers, without the blank line that ends them. */
    private fun readHead(input: InputStream, deadline: Long): String {
        val head = StringBuilder()
        while (!head.endsWith("\r\n\r\n")) {
            if (head.length >= MAX_HEAD) throw Refused("431 Request Header Fields Too Large", "Too many headers")
            checkTime(deadline)
            val b = input.read()
            if (b < 0) throw IOException("Connection closed early")
            head.append(b.toChar())
        }
        return head.toString().trimEnd()
    }

    /** One slow byte at a time would never trip the socket's own timeout. */
    private fun checkTime(deadline: Long) {
        if (System.nanoTime() > deadline) throw IOException("Request took too long")
    }

    companion object {
        const val PORT = 8767
        private const val RETRY_MS = 5_000L
        private const val READ_TIMEOUT_MS = 5_000
        private const val REQUEST_LIMIT_MS = 10_000L
        private const val MAX_HEAD = 8 * 1024
        private const val MAX_BODY = 32 * 1024
    }
}
