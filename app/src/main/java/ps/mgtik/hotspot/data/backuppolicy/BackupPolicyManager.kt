package ps.mgtik.hotspot.data.backuppolicy

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import ps.mgtik.hotspot.R
import ps.mgtik.hotspot.data.dbbackup.BackupScheduler
import ps.mgtik.hotspot.data.dbbackup.BackupSettingsStore
import ps.mgtik.hotspot.domain.backuppolicy.*
import ps.mgtik.hotspot.domain.dbbackup.DbClock
import ps.mgtik.hotspot.domain.dbbackup.Frequency
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * نقطة بدء ووصول واحدة: ترحّل جدولة نسخ User Manager القديمة (إعداد واحد) إلى سياسة مرة واحدة ثم تعطّلها كي لا ينفَّذ موعد مرتين،
 * وتضمن وجود العامل الدوري. تعديل السياسات من الواجهة يمر عبر [save]/[remove]/[setEnabled] لتُعاد الجدولة.
 */
@Singleton
class BackupPolicyManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: BackupPolicyStore,
    private val scheduler: BackupPolicyScheduler,
    private val legacy: BackupSettingsStore,
    private val legacyScheduler: BackupScheduler,
    private val clock: DbClock
) {
    fun bootstrap() {
        migrateLegacy()
        scheduler.ensureScheduled()
    }

    fun newId(): String = "p" + UUID.randomUUID().toString().replace("-", "").take(8)

    fun save(p: BackupPolicy) {
        val now = clock.now()
        val old = store.get(p.id)
        // تغيير التوقيت أو التفعيل يعيد المرجع الزمني: لا تعويض لمواعيد قبله
        val timingChanged = old == null || old.schedule != p.schedule || (!old.enabled && p.enabled)
        store.upsert(if (timingChanged) p.copy(anchorMillis = now, lastDoneSlot = 0L, attempts = 0, attemptSlot = 0, noteLoggedSlot = 0L, createdAtMillis = old?.createdAtMillis ?: now) else p.copy(createdAtMillis = old?.createdAtMillis ?: now))
        scheduler.reschedule()
    }

    fun setEnabled(id: String, enabled: Boolean) {
        val p = store.get(id) ?: return
        save(p.copy(enabled = enabled))
    }

    fun remove(id: String) { store.delete(id); scheduler.reschedule() }

    private fun migrateLegacy() {
        if (store.legacyMigrated()) return
        val s = legacy.get()
        if (s.autoEnabled) {
            val now = clock.now()
            val schedule = when (s.frequency) {
                Frequency.DAILY -> PolicySchedule(PolicyFrequency.DAILY, hour = s.hour, minute = s.minute)
                Frequency.WEEKLY -> PolicySchedule(PolicyFrequency.WEEKLY, hour = s.hour, minute = s.minute, weekdays = setOf(s.weekday))
                Frequency.CUSTOM -> PolicySchedule(PolicyFrequency.INTERVAL, intervalMinutes = (s.customIntervalHours * 60L).coerceAtLeast(15))
            }
            store.upsert(
                BackupPolicy(
                    id = newId(), name = context.getString(R.string.bkp_migrated_name), kinds = setOf(BackupKind.UM_DATABASE), schedule = schedule,
                    retention = PolicyRetention(keepLast = s.retentionCount.coerceIn(1, 500)), enabled = true, anchorMillis = now, createdAtMillis = now
                )
            )
            legacy.update(now) { it.copy(autoEnabled = false) }
            legacyScheduler.reschedule()
        }
        store.setLegacyMigrated()
    }
}
