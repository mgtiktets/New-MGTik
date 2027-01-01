package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Test

class UserShareTextTest {
    private val labels = UserShareText.Labels("User", "Password", "Status", "Start", "Remaining", "Total", "Uptime")

    @Test fun neverUsed_hasOnlyThreeLines() {
        assertEquals("User: ali\nPassword: 123\nStatus: Active", UserShareText.build(labels, "ali", "123", "Active", null))
    }

    @Test fun used_appendsKnownStatsOnly_inOrder() {
        val u = UserShareText.Usage(start = "1 Jan", remaining = null, total = "2 GB", uptime = "01:00:00")
        assertEquals(
            "User: ali\nPassword: 123\nStatus: Active\nStart: 1 Jan\nTotal: 2 GB\nUptime: 01:00:00",
            UserShareText.build(labels, "ali", "123", "Active", u)
        )
    }

    @Test fun missingPassword_keepsLineWithPlaceholder() {
        assertEquals("User: a\nPassword: —\nStatus: S", UserShareText.build(labels, "a", " ", "S", null))
    }

    @Test fun emptyUsage_flag() {
        assertEquals(true, UserShareText.Usage(null, null, null, null).isEmpty)
    }

    @Test fun allFourSummaryLines_inOrder() {
        val u = UserShareText.Usage(start = "1 Jan", remaining = "5d", total = "2 GB", uptime = "01:00:00")
        assertEquals(
            "User: ali\nPassword: 123\nStatus: Active\nStart: 1 Jan\nRemaining: 5d\nTotal: 2 GB\nUptime: 01:00:00",
            UserShareText.build(labels, "ali", "123", "Active", u)
        )
    }
}
