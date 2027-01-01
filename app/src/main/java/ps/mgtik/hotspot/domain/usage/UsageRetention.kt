package ps.mgtik.hotspot.domain.usage

/**
 * UsageRetention - سياسة الاحتفاظ (§5): ساعي 72 ساعة، يومي 13 شهراً (400 يوم)، نقاط الجلسات 72 ساعة من آخر ظهور.
 * الشهري لا جدول له: يُشتق من اليومي.
 */
object UsageRetention {
    const val HOURLY_KEEP_HOURS = 72
    const val DAILY_KEEP_DAYS = 400
    const val CHECKPOINT_KEEP_HOURS = 72

    fun hourlyCutoffEpochSec(nowMs: Long, offsetSeconds: Long): Long =
        UsageBucketing.hourStartEpochSec(nowMs, offsetSeconds) - HOURLY_KEEP_HOURS * 3600L

    fun dailyCutoffDay(nowMs: Long, offsetSeconds: Long): Long =
        UsageBucketing.localDay(nowMs, offsetSeconds) - DAILY_KEEP_DAYS

    fun checkpointCutoffMs(nowMs: Long): Long = nowMs - CHECKPOINT_KEEP_HOURS * 3_600_000L
}
