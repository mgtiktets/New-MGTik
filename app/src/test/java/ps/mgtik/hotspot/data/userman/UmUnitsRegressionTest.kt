package ps.mgtik.hotspot.data.userman

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** انحدار: قيم كسرية لا تُقرأ «بلا حد»، ومدة ضخمة لا ترمي استثناءً. */
class UmUnitsRegressionTest {
    @Test fun fractionalRateIsParsed() {
        assertEquals(1500, UmUnits.parseRateKbps("1.5M"))
        assertEquals(2, UmUnits.parseRateKbps("2.5k"))
        assertEquals(512, UmUnits.parseRateKbps("512k"))
        assertEquals(1500, UmUnits.parseRateKbps("1500000"))
        assertEquals(0, UmUnits.parseRateKbps("garbage"))
    }
    @Test fun rateRoundTrip() { for (k in listOf(1, 64, 512, 10_000)) assertEquals(k, UmUnits.parseRateKbps(UmUnits.formatRate(k))) }
    @Test fun hugeDurationDoesNotThrow() {
        assertNull(UmUnits.parseDurationSeconds("99999999999999999999s"))
        assertEquals(93_784L, UmUnits.parseDurationSeconds("1d2h3m4s"))
    }
    @Test fun independentCopyKeepsAllEditedFields() {
        val src = UmLimitation("a", 100, 200, null, null, priority = 8)
        val base = UmSharedEdit.cloneSpec(src, "a-copy")
        val edit = UmLimitationSpec("a", rxKbps = 100, txKbps = 200, downloadBytes = 5L, priority = 3)
        val merged = base.copy(downloadBytes = edit.downloadBytes ?: base.downloadBytes, priority = edit.priority ?: base.priority)
        assertEquals(5L, merged.downloadBytes); assertEquals(3, merged.priority)
    }
    @Test fun deleteLimitationBlockedWhenLinkedWithoutDetach() {
        val u = UmUsage2(listOf("p"), emptyList(), emptyList())
        assertEquals(DeleteStatus.BLOCKED, UmDeleteRules.limitation(u, false, false).status)
        assertEquals(DeleteStatus.ALLOWED, UmDeleteRules.limitation(u, true, false).status)
        assertEquals(DeleteStatus.BLOCKED, UmDeleteRules.profile(UmUsage2(listOf("p"), listOf("pkg"), emptyList())).status)
    }

    @Test fun parseDuration_mixedFormatFromLongSessionsIsNotLost() {
        assertEquals(86_400L + 2 * 3_600 + 3 * 60 + 4, UmUnits.parseDurationSeconds("1d02:03:04"))
        assertEquals(604_800L + 2 * 86_400 + 3 * 3_600 + 4 * 60 + 5, UmUnits.parseDurationSeconds("1w2d03:04:05"))
        assertEquals(600L, UmUnits.parseDurationSeconds("00:10:00"))
        assertNull(UmUnits.parseDurationSeconds("1d02:3:04"))
    }
}
