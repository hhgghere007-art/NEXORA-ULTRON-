package com.nexora.ultron

/**
 * What learning may look at and what it keeps: only the hashtags of reels and shorts you watched
 * for a while. No captions, names, messages or contacts. No Android in here, so it is testable.
 */
object PilotLearnRules {
    private const val WATCHED_MS = 5_000L
    private const val AWAY_MS = 600_000L // longer than this, you had put the phone down
    private const val MOST = 200

    /** Apps learned from, and a part of a view's code name that means a short video is showing. */
    private val PLAYERS = mapOf("com.instagram.android" to "clips_", "com.google.android.youtube" to "reel_")

    fun watched(pkg: String) = pkg in PLAYERS

    /** Fails closed: an unknown screen, or one with a text box (chats, comments, search), teaches nothing. */
    fun isPlayer(pkg: String, viewIds: List<String>, hasTextBox: Boolean): Boolean {
        val mark = PLAYERS[pkg] ?: return false
        return !hasTextBox && viewIds.any { it.substringAfterLast('/').startsWith(mark) }
    }

    private val TAG = Regex("""#[\p{L}\p{M}\p{Nd}_]{2,30}""")
    private val LETTER = Regex("""\p{L}""")

    /** Hashtags only. One without a letter is a number (an order, a code), not an interest. */
    fun tags(texts: List<String>): Set<String> =
        texts.flatMap { t -> TAG.findAll(t).map { it.value.lowercase() } }.filter { LETTER.containsMatchIn(it) }.toSortedSet()

    /** Gives back a reel's hashtags once you have left it, if you stayed long enough. */
    class Dwell {
        private var now: Set<String> = emptySet()
        private var since = 0L

        fun see(tags: Set<String>, at: Long): Set<String> {
            if (tags == now) return emptySet()
            val left = if (at - since in WATCHED_MS..AWAY_MS) now else emptySet()
            now = tags
            since = at
            return left
        }
    }

    fun add(counts: Map<String, Int>, tags: Set<String>): Map<String, Int> {
        val out = LinkedHashMap(counts)
        for (t in tags) out[t] = (out[t] ?: 0) + 1
        // Full: the rarest go, but never the ones just seen, or nothing new could get in.
        for (t in out.entries.filter { it.key !in tags }.sortedBy { it.value }.map { it.key }) {
            if (out.size <= MOST) break
            out.remove(t)
        }
        return out
    }

    fun top(counts: Map<String, Int>, n: Int = 10): List<String> =
        counts.entries.sortedByDescending { it.value }.take(n).map { it.key }
}
