package com.fivebroz.android.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Real Torrentio texts: flag rows are subtitle languages and "Dubbed" can mean
 * an English dub beside Arabic subtitles. Neither may pose as Arabic sound.
 */
class ArabicEvidenceTest {

    @Test fun englishDubArabicSubIsNotArabicAudio() {
        val e = arabicEvidence(
            "Naruto Collection [DB 1080p][ Dual Audio ][ English & Arabic Sub ]\n" +
                "👤 3 💾 253 MB ⚙️ NyaaSi\nDubbed / Dual Audio / 🇬🇧 / 🇸🇦",
        )
        assertFalse(e.audio)
        assertFalse(e.dub)
        assertTrue(e.subs)
    }

    @Test fun flagRowAloneProvesNothing() {
        val e = arabicEvidence("[One Pace][1-7] Romance Dawn [1080p]\n👤 132\n🇬🇧 / 🇮🇹 / 🇹🇷 / 🇸🇦")
        assertEquals(ArabicEvidence(false, false, false), e)
    }

    @Test fun araInSubtitleListIsSubtitles() {
        val e = arabicEvidence("[Erai-raws] One Piece [Multiple Subtitle] [ENG][ARA][FRE]\nMulti Subs / 🇬🇧 / 🇸🇦")
        assertFalse(e.audio)
        assertTrue(e.subs)
    }

    @Test fun bareArabicIsUnknown() {
        assertFalse(arabicEvidence("Toy Story 1 [1995] 1080p Arabic\n👤 3\n🇸🇦").audio)
    }

    @Test fun explicitArabicDubCounts() {
        assertTrue(arabicEvidence("Toy Story.Trilogy.720p.Bluray Arabic Dubbed").dub)
        assertTrue(arabicEvidence("Frozen.2013.720p.Bluray.Arabic.مدبلج").dub)
        assertTrue(arabicEvidence("Spirited Away [Dub - Japanese English Arabic] [Sub - English Arabic]").dub)
    }

    @Test fun explicitArabicAudioCounts() {
        val e = arabicEvidence("Frozen 2013 720p Bluray Arabic Audio")
        assertTrue(e.audio)
        assertFalse(e.dub)
    }
}
