package com.nexora.ultron

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PilotLearnRulesTest {
    private val insta = "com.instagram.android"

    @Test fun looksOnlyAtShortVideoScreens() {
        assertTrue(PilotLearnRules.isPlayer(insta, listOf("$insta:id/clips_viewer_view_pager"), false))
        assertFalse(PilotLearnRules.isPlayer(insta, listOf("$insta:id/clips_viewer_view_pager"), true)) // comments open
        assertFalse(PilotLearnRules.isPlayer(insta, listOf("$insta:id/direct_thread"), false)) // a chat
        assertFalse(PilotLearnRules.isPlayer("com.whatsapp", listOf("com.whatsapp:id/clips_x"), false))
    }

    @Test fun keepsOnlyHashtags() {
        assertEquals(setOf("#cricket", "#রান্না"), PilotLearnRules.tags(listOf("Rahim: great match #Cricket", "#রান্না order #48291")))
    }

    @Test fun countsOnlyWhatYouStayedOn() {
        val d = PilotLearnRules.Dwell()
        assertEquals(emptySet<String>(), d.see(setOf("#a"), 1_000_000))
        assertEquals(emptySet<String>(), d.see(setOf("#a"), 1_003_000))
        assertEquals(setOf("#a"), d.see(setOf("#b"), 1_006_000))
        assertEquals(emptySet<String>(), d.see(setOf("#c"), 1_007_000)) // #b swiped away
        assertEquals(emptySet<String>(), d.see(emptySet(), 2_000_000)) // phone was left lying
    }

    @Test fun staysSmallAndRanks() {
        var counts = mapOf<String, Int>()
        repeat(250) { counts = PilotLearnRules.add(counts, setOf("#t$it")) }
        assertEquals(200, counts.size)
        assertTrue("#t249" in counts)
        counts = PilotLearnRules.add(counts, setOf("#t249"))
        assertEquals("#t249", PilotLearnRules.top(counts, 1).single())
    }
}
