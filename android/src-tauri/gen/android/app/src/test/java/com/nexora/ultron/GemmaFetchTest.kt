package com.nexora.ultron

import java.io.File
import java.net.ServerSocket
import kotlin.concurrent.thread
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GemmaFetchTest {
    private val whole = ByteArray(300_000) { (it * 31 % 251).toByte() }
    private val part = File.createTempFile("gemma", ".download").apply { delete() }
    private val server = ServerSocket(0)
    private val asked = mutableListOf<String>()

    /** Each connection: redirect /start, then send at most [most] bytes and hang up. */
    private fun serve(most: Int, ranges: Boolean = true) = thread(isDaemon = true) {
        while (!server.isClosed) try {
            server.accept().use { s ->
                val head = generateSequence(s.getInputStream().bufferedReader()::readLine).takeWhile { it.isNotEmpty() }.toList()
                val range = head.firstOrNull { it.startsWith("Range:", true) }?.substringAfter("bytes=")?.substringBefore('-')?.toInt()
                val out = s.getOutputStream()
                if (head[0].contains("/start")) {
                    out.write("HTTP/1.1 302 Found\r\nLocation: /file\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray())
                } else {
                    asked.add(range?.toString() ?: "all")
                    val from = if (ranges) range ?: 0 else 0
                    val status = if (ranges && range != null) "206 Partial Content\r\nContent-Range: bytes $from-${whole.size - 1}/${whole.size}" else "200 OK"
                    out.write("HTTP/1.1 $status\r\nContent-Length: ${whole.size - from}\r\nConnection: close\r\n\r\n".toByteArray())
                    out.write(whole, from, minOf(most, whole.size - from))
                }
                out.flush()
            }
        } catch (_: Exception) {
        }
    }

    private fun fetch(stopped: () -> Boolean = { false }, tries: Int = 3) =
        GemmaFetch("http://127.0.0.1:${server.localPort}/start", part, whole.size.toLong(), stopped, pause = {}, tries = tries).run()

    @After fun close() {
        server.close()
        part.delete()
    }

    @Test fun carriesOnAfterEveryDroppedConnection() {
        serve(100_000)
        assertTrue(fetch())
        assertArrayEquals(whole, part.readBytes())
        assertEquals(listOf("all", "100000", "200000"), asked)
    }

    @Test fun startsFromWhatIsAlreadyThere() {
        part.writeBytes(whole.copyOf(250_000))
        serve(whole.size)
        assertTrue(fetch())
        assertArrayEquals(whole, part.readBytes())
        assertEquals(listOf("250000"), asked)
    }

    @Test fun aPauseKeepsWhatArrived() {
        part.writeBytes(whole.copyOf(1000))
        assertFalse(fetch(stopped = { true }))
        assertEquals(1000L, part.length())
    }

    @Test fun startsOverIfTheServerIgnoresRanges() {
        part.writeBytes(ByteArray(5000))
        serve(whole.size, ranges = false)
        assertTrue(fetch())
        assertArrayEquals(whole, part.readBytes())
    }

    @Test fun givesUpButKeepsThePart() {
        part.writeBytes(whole.copyOf(1000))
        serve(0)
        assertFalse(fetch())
        assertEquals(1000L, part.length())
    }
}
