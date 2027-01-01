package ps.mgtik.hotspot.data.cleanup.schedule

import ps.mgtik.hotspot.ops.core.JobRun
import ps.mgtik.hotspot.ops.core.OpsJob
import ps.mgtik.hotspot.ops.work.tracked
import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.*
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import ps.mgtik.hotspot.domain.repository.IAuthRepository
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * WorkManager: عامل دوري كل 15 دقيقة (الحد الأدنى في أندرويد) يفحص كل المجدولات ويُنفّذ المستحق. لا يعتمد على بقاء التطبيق مفتوحاً،
 * لكن Android قد يؤخّره (Doze/توفير البطارية)؛ لذلك الدقة تقريبية ويُعاد تنفيذ الموعد الفائت عند أول دورة ممكنة (انظر [CleanupScheduleRunner]).
 * يُجدول فقط عند وجود مجدول مفعّل.
 */
@Singleton
class CleanupScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: CleanupScheduleStore
) {
    private val wm get() = WorkManager.getInstance(context)

    fun ensureScheduled() = apply(ExistingPeriodicWorkPolicy.KEEP)

    fun reschedule() {
        apply(ExistingPeriodicWorkPolicy.UPDATE)
        if (store.all.value.any { it.enabled }) {
            wm.enqueueUniqueWork(IMMEDIATE, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<CleanupScheduleWorker>().setConstraints(constraints()).build())
        }
    }

    private fun apply(policy: ExistingPeriodicWorkPolicy) {
        if (store.all.value.none { it.enabled }) { wm.cancelUniqueWork(PERIODIC); return }
        val req = PeriodicWorkRequestBuilder<CleanupScheduleWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints()).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES).build()
        wm.enqueueUniquePeriodicWork(PERIODIC, policy, req)
    }

    private fun constraints() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    companion object {
        const val PERIODIC = "cleanup_schedules_periodic"
        const val IMMEDIATE = "cleanup_schedules_check_now"
    }
}

@HiltWorker
class CleanupScheduleWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val runner: CleanupScheduleRunner,
    private val auth: IAuthRepository
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = tracked(OpsJob.CLEANUP) { runJob() }

    private suspend fun JobRun.runJob(): Result {
        // بلا جلسة سحابية لا يتوفر إعداد الراوتر: لا نسجّل فشلاً كاذباً
        if (auth.getCurrentUser() == null) { skip("no cloud session"); return Result.success() }
        return try {
            runner.runDue()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e)
            if (runAttemptCount >= 5) Result.failure() else Result.retry()
        }
    }
}
