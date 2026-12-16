package com.techno.kurdtube.backend.utils

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class TimeFormatTest {
    @Test
    fun `formats seconds and minutes`() {
        assertEquals("0:00", TimeFormat.elapsedTime(0))
        assertEquals("0:09", TimeFormat.elapsedTime(9))
        assertEquals("1:05", TimeFormat.elapsedTime(65))
        assertEquals("59:59", TimeFormat.elapsedTime(3599))
    }

    @Test
    fun `formats hours`() {
        assertEquals("1:00:00", TimeFormat.elapsedTime(3600))
        assertEquals("1:02:03", TimeFormat.elapsedTime(3723))
        assertEquals("12:34:56", TimeFormat.elapsedTime(45296))
    }

    @Test
    fun `negative values are shown as zero`() {
        assertEquals("0:00", TimeFormat.elapsedTime(-1))
    }

    @Test
    fun `uses latin digits in a sorani locale`() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("ckb"))
            assertEquals("12:34", TimeFormat.elapsedTime(754))
        } finally {
            Locale.setDefault(previous)
        }
    }
}
