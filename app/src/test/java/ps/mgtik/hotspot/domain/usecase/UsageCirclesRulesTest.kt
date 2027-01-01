package ps.mgtik.hotspot.domain.usecase

import org.junit.Assert.assertEquals
import org.junit.Test
import ps.mgtik.hotspot.domain.model.RouterUserSnapshot
import ps.mgtik.hotspot.domain.usecase.UsageSummaryRules.DataDirection
import ps.mgtik.hotspot.domain.usecase.UsageSummaryRules.PackageHealth

class UsageCirclesRulesTest {

    private fun meter(percentRemaining: Int, expired: Boolean = false, started: Boolean = true) =
        ValidityMeter(ValidityDisplayUnit.DAYS, 30, 30 * 86_400L, 1L, percentRemaining, expired, started)

    // ---- عدّاد البيانات الحاكم
    @Test fun total_limit_only_binds_total() {
        val s = RouterUserSnapshot(limitTransferBytes = 1000, usedBytes = 500)
        val b = UsageSummaryRules.bindingData(s)
        assertEquals(DataDirection.TOTAL, b.direction)
        assertEquals(50, b.meter.percent)
    }

    @Test fun download_only_limit_is_not_reported_as_unlimited() {
        val s = RouterUserSnapshot(limitDownloadBytes = 1000, usedDownloadBytes = 800, usedBytes = 900)
        val b = UsageSummaryRules.bindingData(s)
        assertEquals(DataDirection.DOWNLOAD, b.direction)
        assertEquals(80, b.meter.percent)
    }

    @Test fun tightest_limit_wins_and_exhausted_beats_percent() {
        val s = RouterUserSnapshot(
            limitTransferBytes = 10_000, usedBytes = 9_000,
            limitUploadBytes = 100, usedUploadBytes = 100
        )
        assertEquals(DataDirection.UPLOAD, UsageSummaryRules.bindingData(s).direction)
    }

    @Test fun tie_prefers_total_and_no_limits_means_unlimited_total() {
        val tie = RouterUserSnapshot(limitTransferBytes = 100, usedBytes = 50, limitDownloadBytes = 100, usedDownloadBytes = 50)
        assertEquals(DataDirection.TOTAL, UsageSummaryRules.bindingData(tie).direction)
        val none = UsageSummaryRules.bindingData(RouterUserSnapshot(usedBytes = 5))
        assertEquals(DataDirection.TOTAL, none.direction)
        assertEquals(null, none.meter.limit)
    }

    // ---- الحالة العامة
    @Test fun nothing_known_is_unknown() {
        assertEquals(PackageHealth.UNKNOWN, UsageSummaryRules.health(null, null))
    }

    @Test fun expired_validity_wins_over_everything() {
        val s = RouterUserSnapshot(limitTransferBytes = 100, usedBytes = 100)
        assertEquals(PackageHealth.EXPIRED, UsageSummaryRules.health(s, meter(0, expired = true)))
    }

    @Test fun exhausted_limit_is_exhausted() {
        val s = RouterUserSnapshot(limitUptimeSeconds = 60, usedUptimeSeconds = 60, usedBytes = 1)
        assertEquals(PackageHealth.EXHAUSTED, UsageSummaryRules.health(s, meter(80)))
    }

    @Test fun not_started_validity_without_usage() {
        val s = RouterUserSnapshot(limitTransferBytes = 100, usedBytes = 0, usedUptimeSeconds = 0)
        assertEquals(PackageHealth.NOT_STARTED, UsageSummaryRules.health(s, meter(100, started = false)))
    }

    @Test fun thresholds_75_and_90() {
        val warn = RouterUserSnapshot(limitTransferBytes = 100, usedBytes = 75, usedUptimeSeconds = 1)
        val crit = RouterUserSnapshot(limitTransferBytes = 100, usedBytes = 90, usedUptimeSeconds = 1)
        val ok = RouterUserSnapshot(limitTransferBytes = 100, usedBytes = 74, usedUptimeSeconds = 1)
        assertEquals(PackageHealth.WARNING, UsageSummaryRules.health(warn, meter(100)))
        assertEquals(PackageHealth.CRITICAL, UsageSummaryRules.health(crit, meter(100)))
        assertEquals(PackageHealth.HEALTHY, UsageSummaryRules.health(ok, meter(100)))
    }

    @Test fun validity_elapsed_drives_level_too() {
        val s = RouterUserSnapshot(limitTransferBytes = 100, usedBytes = 1, usedUptimeSeconds = 1)
        assertEquals(PackageHealth.CRITICAL, UsageSummaryRules.health(s, meter(10)))   // 90% منقضٍ
        assertEquals(PackageHealth.WARNING, UsageSummaryRules.health(s, meter(25)))    // 75% منقضٍ
    }

    @Test fun unlimited_package_with_usage_is_healthy() {
        assertEquals(PackageHealth.HEALTHY, UsageSummaryRules.health(RouterUserSnapshot(usedBytes = 10_000, usedUptimeSeconds = 5), null))
    }
}
