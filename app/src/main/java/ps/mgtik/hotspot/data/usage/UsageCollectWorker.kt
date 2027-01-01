package ps.mgtik.hotspot.data.usage

import ps.mgtik.hotspot.ops.core.JobRun
import ps.mgtik.hotspot.ops.core.OpsJob
import ps.mgtik.hotspot.ops.work.tracked
import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/**
 * خلفية احتياطية لجمع الاستهلاك حين لا تعمل حلقة التطبيق (العملية مقتولة): دورة واحدة كل ≈15 دقيقة (أدنى فترة WorkManager).
 * الفجوات بين الدورات تُسجَّل ناقصة بحكم [ps.mgtik.hotspot.domain.usage.UsageCollectionPolicy.MAX_GAP_MS]؛ لا أصفار مختلقة.
 * لا يفشل أبداً (النتيجة دائماً success) كي لا يدخل في تراجع أسّي يؤخّر الدورة التالية.
 */
@HiltWorker
class UsageCollectWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val collector: UsageCollector
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result = tracked(OpsJob.USAGE_COLLECT) {
        collector.collectOnce()
        Result.success()
    }
}
