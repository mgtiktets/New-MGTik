package ps.mgtik.hotspot.ops.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import ps.mgtik.hotspot.data.network.NetworkServicesMonitor
import ps.mgtik.hotspot.domain.repository.IAuthRepository
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/** عامل التنبيهات الاستباقية. لا يُتتبَّع كمهمة في OPS (أداة المراقبة نفسها) ولا يعيد المحاولة: الدورة التالية تتكفل بذلك. */
@HiltWorker
class OpsAlertWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val evaluator: OpsAlertEvaluator,
    private val auth: IAuthRepository,
    private val networkServices: NetworkServicesMonitor
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        if (auth.getCurrentUser() == null) return Result.success()
        try { evaluator.evaluate() } catch (e: CancellationException) { throw e } catch (e: Exception) { /* تنبيه فاشل لا يستحق إعادة */ }
        try { networkServices.check() } catch (e: CancellationException) { throw e } catch (e: Exception) { /* الدورة التالية تتكفل */ }
        return Result.success()
    }
}

@Singleton
class OpsAlertScheduler @Inject constructor(@ApplicationContext private val context: Context) {
    /** يجدول العاملين الدوريين لمركز العمليات: التنبيهات الاستباقية وأوامر Terminal المجدولة (كلاهما كل 15 دقيقة، KEEP). */
    fun ensureScheduled() {
        val wm = WorkManager.getInstance(context)
        wm.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<OpsAlertWorker>(15, TimeUnit.MINUTES).build())
        wm.enqueueUniquePeriodicWork(PERIODIC_SCHEDULES, ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<TerminalScheduleWorker>(15, TimeUnit.MINUTES).build())
    }
    private companion object { const val PERIODIC = "ops_alerts_periodic"; const val PERIODIC_SCHEDULES = "ops_terminal_schedules_periodic" }
}
