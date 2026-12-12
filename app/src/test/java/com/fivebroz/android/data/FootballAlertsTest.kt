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
        assertTrue(FootballAlerts.diff(emptyMap(), listOf(m), now).isEmpty())
        // Score increased since last check: one goal alert.
        val alerts = FootballAlerts.diff(mapOf(1L to (1 to 1)), listOf(m), now)
        assertEquals(listOf("goal"), alerts.map { it.kind })
        // Same score again: silence.
        assertTrue(FootballAlerts.diff(mapOf(1L to (2 to 1)), listOf(m), now).isEmpty())
        // Away goal counts too.
        val m2 = match(start = now - 30 * 60_000, hs = 2, aw = 2)
        assertEquals(1, FootballAlerts.diff(mapOf(1L to (2 to 1)), listOf(m2), now).size)
    }

    @Test fun noGeneralKickoffAlert() {
        val now = 1_000_000_000L
        // A match starting now produces NO kickoff alert from diff: general
        // kickoff alerts were cancelled; only the 15-minute reminder exists.
        val starting = match(start = now, status = "1H", hs = 0, aw = 0)
        assertTrue(FootballAlerts.diff(emptyMap(), listOf(starting), now).isEmpty())
        assertTrue(FootballAlerts.diff(mapOf(1L to (0 to 0)), listOf(starting), now).isEmpty())
    }

    @Test fun preReminderDueOnlyAtMinus15Once() {
        val now = 1_000_000_000L
        val m = match(start = now + 15 * 60_000, status = "NS")
        assertEquals(listOf(1L), FootballAlerts.preDue(listOf(m), emptySet(), now).map { it.id })
        // Too early: nothing.
        assertTrue(FootballAlerts.preDue(listOf(m), emptySet(), now - 60_000).isEmpty())
        // Already announced: never again.
        assertTrue(FootballAlerts.preDue(listOf(m), setOf(1L), now).isEmpty())
        // Long after start: no late reminder masquerading as a kickoff alert.
        assertTrue(FootballAlerts.preDue(listOf(m), emptySet(), now + 40 * 60_000).isEmpty())
    }

    @Test fun strictScopeSelectedOrFavouriteOnly() {
        val now = 1_000_000_000L
        val fav = Football.Team(1, "Al-Hilal", "الهلال", null, 4668)
        val mine = match(id = 1, start = now + 3600_000, status = "NS")
        val other = match(id = 2, start = now + 3600_000, status = "NS")
            .copy(home = "Malaga", away = "Barcelona")
        assertTrue(FootballAlerts.isFavourite(mine, listOf(fav)))
        assertFalse(FootballAlerts.isFavourite(other, listOf(fav)))
        // Favourite team: eligible. Other match: only if Adnan selected it himself.
        assertTrue(FootballAlerts.preEligible(mine, listOf(fav), emptySet()))
        assertFalse(FootballAlerts.preEligible(other, listOf(fav), emptySet()))
        assertTrue(FootballAlerts.preEligible(other, listOf(fav), setOf(2L)))
        // No favourite teams and nothing selected: silence.
        assertFalse(FootballAlerts.preEligible(mine, emptyList(), emptySet()))
    }

    @Test fun goalWindowGuardsBattery() {
        val now = 1_000_000_000L
        assertFalse(FootballAlerts.goalWindowOpen(emptyList(), now))
        assertFalse(FootballAlerts.goalWindowOpen(listOf(match(start = now + 5 * 3600_000, status = "NS")), now))
        assertTrue(FootballAlerts.goalWindowOpen(listOf(match(start = now - 60 * 60_000)), now))
        assertFalse(FootballAlerts.goalWindowOpen(listOf(match(start = now - 60 * 60_000, hs = 1, aw = 1, status = "FT")), now))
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
        assertEquals("ملقا", Football.shortTeam("Malaga"))
        assertEquals("ملقا", Football.shortTeam("Málaga CF"))
        assertEquals("برشلونة", Football.shortTeam("Barcelona"))
        assertEquals("دوري روشن السعودي", Football.leagueLabel(4668, "Saudi-Arabian Pro League"))
        assertEquals("الدوري الإنجليزي", Football.leagueLabel(0, "English Premier League"))
        assertEquals("Some Cup", Football.leagueLabel(0, "Some Cup"))
    }
}
