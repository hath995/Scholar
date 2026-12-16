package com.boox.agent

import com.boox.agent.tools.CalendarTool
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CalendarToolTest {
    @Test
    fun parsesDateTimeAndEpoch() {
        assertEquals(1760000000L, CalendarTool.parseStart("1760000000"))
        assertNotNull(CalendarTool.parseStart("2026-10-06 14:30"))
        assertNotNull(CalendarTool.parseStart("2026-10-06T14:30"))
    }

    @Test
    fun rejectsBadInput() {
        assertNull(CalendarTool.parseStart(""))
        assertNull(CalendarTool.parseStart("tomorrow"))
        assertNull(CalendarTool.parseStart("2026-13-45 99:99"))
    }
}
