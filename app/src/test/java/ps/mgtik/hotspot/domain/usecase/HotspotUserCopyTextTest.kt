package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Test

class HotspotUserCopyTextTest {
    private val l = HotspotUserCopyText.Labels("User", "Pass", "Time", "Total", "Comment")

    @Test fun full_text_has_all_five_lines_in_order() {
        val t = HotspotUserCopyText.build(l, "u1", "p1", "1h 2m", "1.5 GB", "vip")
        assertEquals("User: u1\nPass: p1\nTime: 1h 2m\nTotal: 1.5 GB\nComment: vip", t)
    }

    @Test fun blank_comment_and_time_lines_are_dropped() {
        val t = HotspotUserCopyText.build(l, "u1", "p1", null, "0 B", "  ")
        assertEquals("User: u1\nPass: p1\nTotal: 0 B", t)
    }

    @Test fun blank_password_shows_placeholder_never_hides_the_line() {
        assertEquals("User: u1\nPass: —\nTotal: 0 B", HotspotUserCopyText.build(l, "u1", "", null, "0 B", null))
        assertEquals("User: u1\nPass: n/a\nTotal: 0 B", HotspotUserCopyText.build(l, "u1", null, null, "0 B", null, unavailable = "n/a"))
    }
}
