package ps.mgtik.hotspot.dbcenter

import kotlin.coroutines.cancellation.CancellationException
import ps.mgtik.hotspot.ops.core.OpsJob
import ps.mgtik.hotspot.ops.work.tracked

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.*
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/** عامل دوري (كل 12 ساعة) ينفّذ النسخ المحلي المجدول إن كانت السياسة مفعّلة؛ المركز مشغول ⇒ إعادة محاولة لاحقاً. */
@HiltWorker
class LocalDbBackupWorker @AssistedInject constructor(
    @Assisted ctx: Context, @Assisted params: WorkerParameters,
    private val center: LocalDatabaseCenter
) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result = tracked(OpsJob.LOCAL_DB_BACKUP) {
        try {
            if (center.runScheduledBackups()) Result.success() else Result.retry()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            markFailed(e)          // كانت تُبتلع بصمت؛ النتيجة لـ WorkManager كما هي، والفشل يظهر في مركز العمليات
            Result.success()
        }
    }
}

object LocalDbBackupScheduler {
    private const val NAME = "local_db_center_backup"
    fun apply(context: Context, enabled: Boolean) {
        val wm = WorkManager.getInstance(context)
        if (!enabled) { wm.cancelUniqueWork(NAME); return }
        val req = PeriodicWorkRequestBuilder<LocalDbBackupWorker>(12, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiresStorageNotLow(true).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.MINUTES).build()
        wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
    }
}
