package com.fivebroz.android.ui

import com.fivebroz.android.data.Football
import com.fivebroz.android.data.Live
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Channel matching (guide -> match) and lineup pitch geometry. */
class GuideAndLineupTest {

    private val start = 1_700_000_000_000L
    private val match = Football.Match(
        id = -42, leagueId = 4668, leagueName = "Saudi-Arabian Pro League",
        home = "Al-Hilal", away = "Al-Kholood", homeBadge = null, awayBadge = null,
        start = start, homeScore = null, awayScore = null, status = "NS",
        venue = "", round = "", apiId = 42,
    )

    private fun index(title: String, channelName: String = "Thmanyah 1"): GuideIndex {
        val ch = Live.Channel(7, channelName, null, "sports", 1)
        val prog = Live.Programme(7, title, "", start - 30 * 60_000, start + 2 * 3600_000)
        return GuideIndex(
            Live.Lineup(emptyList(), listOf(ch), 0),
            Live.Guide(mapOf(7L to listOf(prog)), 0),
        )
    }

    @Test fun bothTeamsArabicTitleMatchesHigh() {
        val found = index("الهلال × الخلود — دوري روشن").channelMatch(match)
        assertNotNull(found)
        assertEquals(7L, found!!.first.id)
        assertTrue(found.third >= 90)
    }

    @Test fun providerSpellingVariantsMatch() {
        // Providers write Alkholood / Alhilal without the hyphen or space.
        val found = index("Alhilal vs Alkholood").channelMatch(match)
        assertNotNull(found)
        assertTrue(found!!.third >= 80)
    }

    @Test fun genericLeagueTitleIsNotACandidate() {
        // League words + broadcaster alone stay below the honesty threshold.
        assertNull(index("دوري روشن — الاستوديو التحليلي", channelName = "قناة عامة").channelMatch(match))
    }

    @Test fun unrelatedProgrammeDoesNotMatch() {
        assertNull(index("نشرة الأخبار").channelMatch(match))
    }

    @Test fun normFoldsArabicVariants() {
        assertEquals(GuideIndex.norm("الإتحاد"), GuideIndex.norm("الاتحاد"))
        assertTrue(" الهلال " in GuideIndex.norm("مباراة الهلال اليوم"))
    }

    private fun team(grids: List<String>, pos: String = "M"): Football.TeamLineup =
        Football.TeamLineup(
            team = "Al-Hilal", formation = "4-3-3",
            start = grids.mapIndexed { i, g -> Football.PlayerLine("P$i", i + 1, pos, g) },
        )

    @Test fun pitchSpotsFromGridHomeAndAwayMirror() {
        val grids = listOf(
            "1:1", "2:1", "2:2", "2:3", "2:4",
            "3:1", "3:2", "3:3", "4:1", "4:2", "4:3",
        )
        val home = pitchSpots(team(grids), home = true)
        val away = pitchSpots(team(grids), home = false)
        assertEquals(11, home.size)
        // Goalkeeper nearest own goal: home bottom (y high), away top (y low).
        assertTrue(home[0].third > 0.9f)
        assertTrue(away[0].third < 0.1f)
        // Forwards nearest halfway.
        assertTrue(home.last().third < home[0].third)
        assertTrue(away.last().third > away[0].third)
        // All spots inside the pitch.
        home.forEach { assertTrue(it.second in 0.07f..0.93f) }
        away.forEach { assertTrue(it.second in 0.07f..0.93f) }
    }

    @Test fun pitchSpotsFallbackByPosition() {
        val players = listOf(
            Football.PlayerLine("GK", 1, "G"),
            Football.PlayerLine("D1", 2, "D"), Football.PlayerLine("D2", 3, "D"),
            Football.PlayerLine("D3", 4, "D"), Football.PlayerLine("D4", 5, "D"),
            Football.PlayerLine("M1", 6, "M"), Football.PlayerLine("M2", 7, "M"),
            Football.PlayerLine("M3", 8, "M"),
            Football.PlayerLine("F1", 9, "F"), Football.PlayerLine("F2", 10, "F"),
            Football.PlayerLine("F3", 11, "F"),
            Football.PlayerLine("Sub", 12, "F"),
        )
        val spots = pitchSpots(Football.TeamLineup("Al-Hilal", start = players), home = true)
        assertEquals(11, spots.size) // bench never reaches the pitch
        val gk = spots.first { it.first.name == "GK" }
        val fw = spots.first { it.first.name == "F2" }
        assertTrue(gk.third > fw.third)
    }
}
