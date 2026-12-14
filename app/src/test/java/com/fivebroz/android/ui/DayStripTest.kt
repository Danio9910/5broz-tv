package com.fivebroz.android.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Calendar

/** Day-strip offsets: yesterday/today/tomorrow by local calendar day. */
class DayStripTest {
    private fun at(dayAdd: Int, hour: Int): Long =
        Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, dayAdd)
            set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, 30)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis

    @Test fun offsetsByLocalDay() {
        val now = at(0, 16)
        assertEquals(0, dayOffsetOf(at(0, 23), now))
        assertEquals(0, dayOffsetOf(at(0, 0), now))
        assertEquals(-1, dayOffsetOf(at(-1, 23), now))
        assertEquals(1, dayOffsetOf(at(1, 0), now))
        assertEquals(7, dayOffsetOf(at(7, 20), now))
        assertEquals(-2, dayOffsetOf(at(-2, 20), now))
    }
}
