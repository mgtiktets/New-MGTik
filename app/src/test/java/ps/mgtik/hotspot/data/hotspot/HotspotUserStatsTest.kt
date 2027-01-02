package ps.mgtik.hotspot.data.hotspot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import ps.mgtik.hotspot.domain.usecase.ConnectionStatus
import ps.mgtik.hotspot.domain.usecase.UserStatus

class HotspotUserStatsTest {
    private fun user(
        name: String = "u1", disabled: Boolean = false, uptime: String = "0s", inB: Long = 0, outB: Long = 0,
        limitUptime: String = "", limitTotal: Long = 0, limitIn: Long = 0, limitOut: Long = 0
    ) = HotspotUser(
        id = "*1", name = name, profile = "p", disabled = disabled, comment = "", uptime = uptime, bytesIn = inB, bytesOut = outB,
        limitUptime = limitUptime, limitBytesTotal = limitTotal, server = "all", password = "", address = "", macAddress = "",
        email = "", limitBytesIn = limitIn, limitBytesOut = limitOut
    )
    private fun session(user: String) = HotspotSession("*s", user, "", "", "", 0, 0, "", "", "", "", "", "")

    @Test fun unused_user_is_new_and_used_unlimited_user_is_active() {
        assertEquals(UserStatus.NEW, HotspotUserStats.status(user()))
        assertEquals(UserStatus.ACTIVE, HotspotUserStats.status(user(uptime = "1h", inB = 10, outB = 90)))
    }

    @Test fun disabled_wins_over_everything() {
        assertEquals(UserStatus.SUSPENDED, HotspotUserStats.status(user(disabled = true, uptime = "2h", limitUptime = "1h")))
    }

    @Test fun exhausted_time_or_data_limit_means_expired() {
        assertEquals(UserStatus.EXPIRED, HotspotUserStats.status(user(uptime = "1h", limitUptime = "1h")))
        assertEquals(UserStatus.EXPIRED, HotspotUserStats.status(user(inB = 60, outB = 40, limitTotal = 100)))
        assertEquals(UserStatus.EXPIRED, HotspotUserStats.status(user(outB = 50, limitOut = 50)))
    }

    @Test fun reaching_the_warning_threshold_means_expiring_soon_and_below_it_active() {
        assertEquals(UserStatus.EXPIRING_SOON, HotspotUserStats.status(user(uptime = "45m", limitUptime = "1h")))   // 75%
        assertEquals(UserStatus.EXPIRING_SOON, HotspotUserStats.status(user(inB = 80, limitTotal = 100)))
        assertEquals(UserStatus.ACTIVE, HotspotUserStats.status(user(uptime = "30m", limitUptime = "1h")))
    }

    @Test fun zero_limits_mean_no_limit_and_unreadable_uptime_is_not_invented() {
        val snap = HotspotUserStats.snapshot(user(limitUptime = "0s", limitTotal = 0, limitIn = 0, limitOut = 0, uptime = ""))
        assertNull(snap.limitUptimeSeconds); assertNull(snap.limitTransferBytes)
        assertNull(snap.limitUploadBytes); assertNull(snap.limitDownloadBytes)
        assertNull("غير مقروء ≠ صفر", snap.usedUptimeSeconds)
    }

    @Test fun in_is_upload_and_out_is_download() {
        val s = HotspotUserStats.snapshot(user(inB = 7, outB = 9, limitIn = 100, limitOut = 200))
        assertEquals(7L, s.usedUploadBytes); assertEquals(9L, s.usedDownloadBytes); assertEquals(16L, s.usedBytes)
        assertEquals(100L, s.limitUploadBytes); assertEquals(200L, s.limitDownloadBytes)
    }

    @Test fun uptime_extension_rejects_negative_and_overflowing_values() {
        assertEquals(7200L, HotspotUserStats.extendedUptimeSeconds(3600L, 3600L))
        assertNull(HotspotUserStats.extendedUptimeSeconds(Long.MAX_VALUE - 2L, 3L))
        assertNull(HotspotUserStats.extendedUptimeSeconds(3600L, -1L))
        assertNull(HotspotUserStats.extendedUptimeSeconds(0L, 3600L))
    }

    @Test fun total_usage_saturates_instead_of_overflowing() {
        assertEquals(Long.MAX_VALUE, HotspotUserStats.totalBytes(user(inB = Long.MAX_VALUE - 5, outB = 10)))
        assertEquals(Long.MAX_VALUE, HotspotUserStats.snapshot(user(inB = Long.MAX_VALUE - 5, outB = 10)).usedBytes)
        assertEquals(0L, HotspotUserStats.totalBytes(user(inB = -1, outB = -2)))
    }

    @Test fun connection_is_separate_from_status_and_unknown_without_sessions() {
        val expired = user(name = "Ann", uptime = "1h", limitUptime = "1h")
        assertEquals(UserStatus.EXPIRED, HotspotUserStats.status(expired))
        assertEquals(ConnectionStatus.ONLINE, HotspotUserStats.connection(expired, listOf(session("ann"))))
        assertEquals(ConnectionStatus.OFFLINE, HotspotUserStats.connection(expired, listOf(session("bob"))))
        assertEquals(ConnectionStatus.UNKNOWN, HotspotUserStats.connection(expired, null))
    }
}
