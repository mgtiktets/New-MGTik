package ps.mgtik.hotspot.ui.util

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.Instant
import java.util.Locale
import java.util.TimeZone

class DateDisplayTest {

    private lateinit var oldLocale: Locale
    private lateinit var oldZone: TimeZone

    @Before
    fun setUp() {
        oldLocale = Locale.getDefault()
        oldZone = TimeZone.getDefault()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        Locale.setDefault(Locale.US)
    }

    @After
    fun tearDown() {
        Locale.setDefault(oldLocale)
        TimeZone.setDefault(oldZone)
    }

    private fun ms(iso: String) = Instant.parse(iso).toEpochMilli()

    @Test
    fun `evening is shown as 12-hour PM not 24-hour`() {
        assertEquals("2026-11-25 09:05 PM", formatDateTime12(ms("2026-11-25T21:05:07Z")))
        assertEquals("09:05:07 PM", formatTimeOfDay12(ms("2026-11-25T21:05:07Z")))
    }

    @Test
    fun `midnight and noon use 12 not 00`() {
        assertEquals("2026-11-25 12:00 AM", formatDateTime12(ms("2026-11-25T00:00:00Z")))
        assertEquals("2026-11-25 12:00 PM", formatDateTime12(ms("2026-11-25T12:00:00Z")))
        assertEquals("2026-11-25 12:59 AM", formatDateTime12(ms("2026-11-25T00:59:00Z")))
    }

    @Test
    fun `out-of-range iso written by a visitor does not throw`() {
        // يُحلَّل كـ Instant صالح لكن تنسيقه يرمي DateTimeException (كان يُسقط قائمة الدعم)
        val poisoned = "+1000000000-12-31T23:59:59Z"
        assertEquals(poisoned, formatIsoDateTime(poisoned))
    }

    @Test
    fun `iso strings are converted and unreadable values are returned untouched`() {
        assertEquals("2026-11-02 06:18 AM", formatIsoDateTime("2026-11-02T06:18:00.000Z"))
        assertEquals("", formatIsoDateTime(""))
        assertEquals("not-a-date", formatIsoDateTime("not-a-date"))
    }

    @Test
    fun `seconds based variant matches the millis one`() {
        val sec = Instant.parse("2026-11-25T21:05:07Z").epochSecond
        assertEquals(formatDateTime12(sec * 1000), formatDateTime12FromSeconds(sec))
    }

    @Test
    fun `timezone follows the device zone`() {
        TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo")) // UTC+9 بلا توقيت صيفي
        val out = formatDateTime12(ms("2026-11-25T21:05:00Z"))
        assertEquals("2026-11-26 06:05 AM", out)
    }

    @Test
    fun `arabic uses sad and meem with latin digits`() {
        Locale.setDefault(Locale.forLanguageTag("ar"))
        val morning = formatDateTime12(ms("2026-11-25T06:18:00Z"))
        val evening = formatDateTime12(ms("2026-11-25T21:05:00Z"))
        assertTrue(morning, morning.endsWith("ص"))
        assertTrue(evening, evening.endsWith("م"))
        assertTrue(evening, evening.startsWith("2026-11-25 09:05"))
        assertFalse(evening, evening.any { it in '\u0660'..'\u0669' || it in '\u06F0'..'\u06F9' })
    }
}
