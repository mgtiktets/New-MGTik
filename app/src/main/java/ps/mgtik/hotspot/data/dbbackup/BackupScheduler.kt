package ps.mgtik.hotspot.data.dbbackup

import android.content.Context
import androidx.work.*
import dagger.hilt.android.qualifiers.ApplicationContext
import ps.mgtik.hotspot.domain.dbbackup.DbClock
import ps.mgtik.hotspot.domain.dbbackup.ScheduleMath
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * مجدول النسخ الاحتياطي على مستوى النظام (WorkManager): لا يعتمد على بقاء التطبيق مفتوحاً ولا يضيع بإعادة التشغيل.
 * التصميم: عامل دوري كل 15 دقيقة (أدنى فترة) يفحص «هل هناك موعد مستحق لم يُنفَّذ؟» ([ScheduleMath.pendingSlot]) ويحافظ على
 * الحالة في [BackupSettingsStore] (آخر موعد منجز، محاولات، فائت). الموعد الفائت (جهاز مغلق/راوتر منقطع) يُنفَّذ عند أول دورة تتوفر
 * فيها الشروط. دقة التنفيذ ≈ دقة الدورة (+ تأخير Doze)؛ ليست دقيقة بالثانية. تنفيذ النسخة يحتاج وصولاً فعلياً للراوتر (شبكة محلية)،
 * لذلك المنسّق هو الجهاز نفسه لا Cloud Scheduler (الخادم السحابي لا يصل لراوتر في شبكة محلية).
 */
@Singleton
class BackupScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: BackupSettingsStore,
    private val clock: DbClock
) {
    private val wm get() = WorkManager.getInstance(context)

    /** عند الإقلاع: يضمن وجود العامل الدوري دون إلغاء ما يعمل. */
    fun ensureScheduled() = apply(ExistingPeriodicWorkPolicy.KEEP)

    /** بعد تغيير الإعدادات: يعيد الضبط ويطلب فحصاً فورياً (موعد فائت يُنفَّذ دون انتظار 15 دقيقة). */
    fun reschedule() {
        apply(ExistingPeriodicWorkPolicy.UPDATE)
        if (store.get().autoEnabled) checkNow()
    }

    private fun apply(policy: ExistingPeriodicWorkPolicy) {
        if (!store.get().autoEnabled) { wm.cancelUniqueWork(PERIODIC); return }
        val req = PeriodicWorkRequestBuilder<ScheduledBackupWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(PERIODIC, policy, req)
    }

    private fun checkNow() {
        val req = OneTimeWorkRequestBuilder<ScheduledBackupWorker>().setConstraints(constraints()).build()
        wm.enqueueUniqueWork(IMMEDIATE, ExistingWorkPolicy.KEEP, req)
    }

    private fun constraints() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** موعد النسخة القادمة للعرض (null = الجدولة معطلة). إن وُجد موعد فائت غير منفَّذ يُعرض هو. */
    fun nextRunMillis(): Long? {
        val s = store.get()
        val now = clock.now(); val z = ZoneId.systemDefault()
        return ScheduleMath.pendingSlot(s, store.lastDoneSlot(), now, z) ?: ScheduleMath.nextSlotAfter(s, now, z)
    }

    companion object {
        const val PERIODIC = "um_db_backup_periodic"
        const val IMMEDIATE = "um_db_backup_check_now"
    }
}
