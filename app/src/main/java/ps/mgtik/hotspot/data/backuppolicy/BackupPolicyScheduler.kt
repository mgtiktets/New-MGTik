package ps.mgtik.hotspot.data.backuppolicy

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
 * WorkManager: عامل دوري كل 15 دقيقة (أدنى فترة في أندرويد) ينفّذ المواعيد المستحقة ثم يفحص صحة النسخ ويبلّغ بالجديد.
 * لا يعتمد على بقاء التطبيق مفتوحاً، لكن Android قد يؤخّره (Doze)؛ لذا الدقة تقريبية ويُنفَّذ الموعد الفائت عند أول دورة ممكنة.
 * يُجدول فقط عند وجود سياسة مجدولة مفعّلة.
 */
@Singleton
class BackupPolicyScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: BackupPolicyStore
) {
    private val wm get() = WorkManager.getInstance(context)

    fun ensureScheduled() = apply(ExistingPeriodicWorkPolicy.KEEP)

    fun reschedule() {
        apply(ExistingPeriodicWorkPolicy.UPDATE)
        if (anyScheduled()) wm.enqueueUniqueWork(IMMEDIATE, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<BackupPolicyWorker>().setConstraints(constraints()).build())
    }

    private fun anyScheduled() = store.policies.value.any { it.enabled && it.isScheduled }

    private fun apply(policy: ExistingPeriodicWorkPolicy) {
        if (!anyScheduled()) { wm.cancelUniqueWork(PERIODIC); return }
        val req = PeriodicWorkRequestBuilder<BackupPolicyWorker>(15, TimeUnit.MINUTES)
            .setConstraints(constraints()).setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES).build()
        wm.enqueueUniquePeriodicWork(PERIODIC, policy, req)
    }

    private fun constraints() = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    companion object {
        const val PERIODIC = "backup_policies_periodic"
        const val IMMEDIATE = "backup_policies_check_now"
    }
}

@HiltWorker
class BackupPolicyWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val runner: BackupPolicyRunner,
    private val health: BackupHealthService,
    private val auth: IAuthRepository
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = tracked(OpsJob.BACKUP_POLICY) { runJob() }

    private suspend fun JobRun.runJob(): Result {
        // بلا جلسة سحابية لا يتوفر إعداد الراوتر: لا نسجّل فشلاً كاذباً
        if (auth.getCurrentUser() == null) { skip("no cloud session"); return Result.success() }
        return try {
            runner.runDue()
            health.publishNew()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e)
            if (runAttemptCount >= 5) Result.failure() else Result.retry()
        }
    }
}
