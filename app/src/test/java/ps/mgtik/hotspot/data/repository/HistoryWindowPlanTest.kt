package ps.mgtik.hotspot.data.repository

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryWindowPlanTest {
    @Test fun a_window_is_enough_only_when_it_holds_at_least_the_requested_count() {
        assertTrue(HistoryWindowPlan.enough(30, 30))
        assertTrue(HistoryWindowPlan.enough(31, 30))
        // أقل من المطلوب: قد توجد جلسات أقدم خارج النافذة ⇒ لا اكتفاء، نوسّع النافذة (أو نقرأ كل شيء) ولا نعرض ناقصاً
        assertFalse(HistoryWindowPlan.enough(29, 30))
        assertFalse(HistoryWindowPlan.enough(0, 1))
    }
}
