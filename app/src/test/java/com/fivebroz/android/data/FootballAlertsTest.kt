package com.fivebroz.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Goal/kickoff alert decisions and Arabic error copy. */
class FootballAlertsTest {

    private fun match(
        id: Long = 1, start: Long, hs: Int? = null, aw: Int? = null, status: String = "1H",
    ) = Football.Match(
        id = id, leagueId = 4668, leagueName = "Saudi-Arabian Pro League",
        home = "Al-Hilal", away = "Al-Nassr", homeBadge = null, awayBadge = null,
        start = start, homeScore = hs, awayScore = aw, status = status,
        venue = "", round = "", apiId = id, minute = 30,
    )

    @Test fun goalFiresOnlyOnIncreaseAfterFirstSighting() {
        val now = 1_000_000_000L
        val m = match(start = now - 30 * 60_000, hs = 2, aw = 1)
        // First sighting: no goal announcement for goals we never saw happen.
        assertTrue(FootballAlerts.diff(emptyMap(), setOf(1L), listOf(m), now).isEmpty())
        // Score increased since last check: one goal alert.
        val alerts = FootballAlerts.diff(mapOf(1L to (1 to 1)), setOf(1L), listOf(m), now)
        assertEquals(listOf("goal"), alerts.map { it.kind })
        // Same score again: silence.
        assertTrue(FootballAlerts.diff(mapOf(1L to (2 to 1)), setOf(1L), listOf(m), now).isEmpty())
        // Away goal counts too.
        val m2 = match(start = now - 30 * 60_000, hs = 2, aw = 2)
        assertEquals(1, FootballAlerts.diff(mapOf(1L to (2 to 1)), setOf(1L), listOf(m2), now).size)
    }

    @Test fun kickoffOnceInsideWindow() {
        val now = 1_000_000_000L
        val soon = match(start = now + 10 * 60_000, status = "NS")
        assertEquals(listOf("kickoff"), FootballAlerts.diff(emptyMap(), emptySet(), listOf(soon), now).map { it.kind })
        // Already announced: never again.
        assertTrue(FootballAlerts.diff(emptyMap(), setOf(1L), listOf(soon), now).isEmpty())
        // Far future: not yet.
        val far = match(start = now + 3 * 3600_000, status = "NS")
        assertTrue(FootballAlerts.diff(emptyMap(), emptySet(), listOf(far), now).isEmpty())
        // Long finished: no kickoff.
        val done = match(start = now - 3 * 3600_000, hs = 1, aw = 0, status = "FT")
        assertTrue(FootballAlerts.diff(emptyMap(), emptySet(), listOf(done), now).isEmpty())
    }

    @Test fun windowOpenGuardsBattery() {
        val now = 1_000_000_000L
        assertFalse(FootballAlerts.windowOpen(emptyList(), now))
        assertFalse(FootballAlerts.windowOpen(listOf(match(start = now + 5 * 3600_000, status = "NS")), now))
        assertTrue(FootballAlerts.windowOpen(listOf(match(start = now - 60 * 60_000)), now))
        assertTrue(FootballAlerts.windowOpen(listOf(match(start = now + 15 * 60_000, status = "NS")), now))
        assertFalse(FootballAlerts.windowOpen(listOf(match(start = now - 60 * 60_000, hs = 1, aw = 1, status = "FT")), now))
    }

    @Test fun arabicErrorsHaveCauseAndStep() {
        for (kind in listOf("channel", "lineup", "football", "guide", "update", "other")) {
            val msg = ArabicErrors.describe(kind)
            assertTrue(kind, msg.any { it in '؀'..'ۿ' })
            assertTrue(kind, msg.length > 30)
        }
        assertTrue(ArabicErrors.describe("lineup", "HTTP 401").contains("الاشتراك"))
        assertTrue(ArabicErrors.describe("x", "UnknownHostException").contains("النت"))
    }

    @Test fun consistentArabicNames() {
        assertEquals("الهلال", Football.shortTeam("Al-Hilal"))
        assertEquals("الهلال", Football.shortTeam("Al Hilal Saudi"))
        assertEquals("دوري روشن السعودي", Football.leagueLabel(4668, "Saudi-Arabian Pro League"))
        assertEquals("الدوري الإنجليزي", Football.leagueLabel(0, "English Premier League"))
        assertEquals("Some Cup", Football.leagueLabel(0, "Some Cup"))
    }
}
