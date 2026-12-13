package com.fivebroz.android.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * RTL score direction + Arabic labels. Regression: Atlético (home, right
 * side of the card) 2-1 Valencia displayed with an LTR isolate, so the 2
 * sat next to Valencia and read as Valencia winning; the 18' own goal was
 * dropped by a takeLast(3) on hero events.
 */
class FootballDisplayTest {

    @Test fun homeScoreDigitIsFirstInRtlOrder() {
        // Home=2 (Atlético), away=1 (Valencia): RLI isolate, home first,
        // so the home digit renders rightmost, beside the home team.
        assertEquals("\u20672 \u2013 1\u2069", Football.scoreText(2, 1))
        assertEquals("\u20671 \u2013 2\u2069", Football.scoreText(1, 2))
        assertFalse(Football.scoreText(2, 1).startsWith("\u2066"))
    }

    @Test fun regularSeasonRoundIsArabic() {
        assertEquals("الجولة 16", Football.arabicRound("Regular Season - 16"))
        assertEquals("الموسم الاعتيادي", Football.arabicRound("Regular"))
        assertEquals("دور الـ16", Football.arabicRound("Round of 16"))
        assertEquals("", Football.arabicRound(""))
        assertFalse(Football.arabicRound("Regular Season - 16").contains("Regular"))
    }

    @Test fun venueIsArabic() {
        assertEquals("رياض إير ميتروبوليتانو", Football.arabicVenue("Riyadh Air Metropolitano"))
        assertEquals("ميستايا", Football.arabicVenue("Mestalla"))
    }

    @Test fun ownGoalEventIsArabicWithPlayerName() {
        val e = Football.arabicEvent("18' · ⚽ · José Manuel Copete · Own Goal · Valencia")
        assertTrue(e.contains("هدف عكسي"))
        assertTrue(e.contains("خوسيه مانويل كوبيت"))
        assertTrue(e.contains("فالنسيا"))
    }

    @Test fun knownPlayersArabic() {
        assertEquals("عمر صادق", Football.arabicPlayer("Umar Sadiq"))
        assertEquals("أليكس غريمالدو", Football.arabicPlayer("Alejandro Grimaldo"))
        assertTrue(Football.arabicEvent("34' · ⚽ · Alejandro Grimaldo · Normal Goal · Atletico Madrid")
            .contains("أليكس غريمالدو"))
        // Unknown names pass through untouched, never invented.
        assertEquals("Some Player", Football.arabicPlayer("Some Player"))
    }
}
