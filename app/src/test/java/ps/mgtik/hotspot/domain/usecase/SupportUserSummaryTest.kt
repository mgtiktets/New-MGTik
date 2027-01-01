package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class SupportUserSummaryTest {
    private val labels = SupportUserSummary.Labels("ملخص", "المستخدم", "الحالة", "الباقة", "المتبقي", "البيانات", "الوقت")

    @Test fun builds_known_rows_in_order_and_never_includes_a_password() {
        val text = SupportUserSummary.build(
            labels, SupportUserSummary.Data("ali01", "نشط", "يومي", "3 ساعات", "1 GB / 5 GB", "2h / 10h")
        )
        assertEquals("ملخص\nالمستخدم: ali01\nالحالة: نشط\nالباقة: يومي\nالمتبقي: 3 ساعات\nالبيانات: 1 GB / 5 GB\nالوقت: 2h / 10h", text)
        assertFalse(text.contains("كلمة"))
    }

    @Test fun unknown_values_drop_their_rows_instead_of_showing_defaults() {
        val text = SupportUserSummary.build(labels, SupportUserSummary.Data("ali01", "نشط", null, " ", null, null))
        assertEquals("ملخص\nالمستخدم: ali01\nالحالة: نشط", text)
    }

    @Test fun usage_text_handles_missing_used_and_limit() {
        assertNull(SupportUserSummary.usageText(null, "5 GB"))
        assertEquals("1 GB", SupportUserSummary.usageText("1 GB", null))
        assertEquals("1 GB / 5 GB", SupportUserSummary.usageText("1 GB", "5 GB"))
    }

    @Test fun hotspot_zero_limits_mean_unlimited_and_are_not_shown() {
        assertNull(SupportUserSummary.hotspotLimit(0L))
        assertNull(SupportUserSummary.hotspotLimit(null))
        assertEquals(5L, SupportUserSummary.hotspotLimit(5L))
    }

    @Test fun hotspot_state_is_disabled_exhausted_or_active() {
        val s = SupportUserSummary.HotspotState.values()
        assertEquals(s[0], SupportUserSummary.hotspotState(true, 0, null, 0, null))
        assertEquals(s[1], SupportUserSummary.hotspotState(false, 100, 100, 0, null))
        assertEquals(s[1], SupportUserSummary.hotspotState(false, 0, null, 3600, 3600))
        assertEquals(s[2], SupportUserSummary.hotspotState(false, 99, 100, 10, 3600))
        // بلا حدود (صفر) لا ينفد أبداً مهما كان الاستهلاك
        assertEquals(s[2], SupportUserSummary.hotspotState(false, 9_000_000, null, 99_999, null))
        // وقت الاستخدام غير مقروء لا يُفترض صفراً ولا يُنهي المستخدم
        assertEquals(s[2], SupportUserSummary.hotspotState(false, 0, null, null, 3600))
    }
}
