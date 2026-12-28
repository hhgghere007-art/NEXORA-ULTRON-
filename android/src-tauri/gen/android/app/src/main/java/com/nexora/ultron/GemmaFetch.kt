package com.nexora.ultron

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * A big download that carries on from where it stopped: after a pause, a lost connection or the app
 * being closed, only the missing bytes are asked for. No Android in here, so it is testable.
 */
class GemmaFetch(
    private val url: String,
    private val part: File,
    private val size: Long,
    private val stopped: () -> Boolean,
    /** False while the network must not be used, when roaming for example. */
    private val mayUse: () -> Boolean = { true },
    private val waiting: (Boolean) -> Unit = {},
    private val pause: (Long) -> Unit = { Thread.sleep(it) },
    private val tries: Int = 40,
) {
    /** True: every byte is in [part]. False: stopped, or it kept failing; what arrived stays there. */
    fun run(): Boolean {
        var failures = 0
        while (!stopped()) {
            if (part.length() > size) part.delete()
            val had = part.length()
            if (had == size) return true
            if (!mayUse()) {
                waiting(true)
                pause(5_000)
                continue
            }
            try {
                more(had)
            } catch (_: IOException) {
                // the loop asks for the rest
            }
            if (stopped()) break
            if (part.length() == size) return true
            // Any progress starts the count again: a weak signal may drop many times on 2.5 GB.
            failures = if (part.length() > had) 0 else failures + 1
            if (failures >= tries) break
            waiting(true)
            pause(minOf(1_000L + failures * 2_000L, 30_000L))
        }
        return false
    }

    private fun more(had: Long) {
        var at = URL(url)
        repeat(5) {
            val c = at.openConnection() as HttpURLConnection
            try {
                c.instanceFollowRedirects = false // followed here, so that Range goes along
                c.connectTimeout = 15_000
                c.readTimeout = 30_000 // a silent connection is dropped and opened again
                c.setRequestProperty("Accept-Encoding", "identity")
                if (had > 0) c.setRequestProperty("Range", "bytes=$had-")
                val code = c.responseCode
                if (code in listOf(301, 302, 303, 307, 308)) {
                    val next = URL(at, c.getHeaderField("Location") ?: throw IOException("Redirect to nowhere"))
                    if (next.protocol != at.protocol) throw IOException("Redirect leaves ${at.protocol}")
                    at = next
                    return@repeat
                }
                val append = when {
                    code == 206 && c.getHeaderField("Content-Range")?.startsWith("bytes $had-") == true -> true
                    code == 200 -> false // the server sent the whole file again
                    else -> {
                        if (code == 416 || code == 206) part.delete() // what we have doesn't fit theirs
                        throw IOException("HTTP $code")
                    }
                }
                c.inputStream.use { from ->
                    FileOutputStream(part, append).use { to ->
                        val buf = ByteArray(1 shl 16)
                        while (!stopped() && mayUse()) {
                            val n = from.read(buf)
                            if (n < 0) break
                            to.write(buf, 0, n)
                            waiting(false)
                        }
                    }
                }
                return
            } finally {
                c.disconnect()
            }
        }
        throw IOException("Too many redirects")
    }
}
