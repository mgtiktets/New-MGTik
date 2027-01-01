package ps.mgtik.hotspot.data.usage

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * UsageCollectionScheduler - مضيف دورة الجمع: حلقة داخل العملية (5–15 دقيقة تكيفياً، تتأخر مع ثقل القراءة) + عامل WorkManager احتياطي.
 * الحلقة لا تقرأ من الراوتر ما لم يكن متصلاً (فحص الحالة المحلية كل دقيقة بلا كلفة شبكة). كل الدورات تمرّ بقفل [UsageCollector] فلا تتزامن.
 */
@Singleton
class UsageCollectionScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val collector: UsageCollector
) {
    fun start(scope: CoroutineScope) {
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<UsageCollectWorker>(15, TimeUnit.MINUTES).build()
        )
        scope.launch {
            delay(INITIAL_DELAY_MS) // لا ينافس الإقلاع
            while (isActive) {
                val wait = when (collector.collectOnce()) {
                    is UsageCollector.Result.NotConnected -> NOT_CONNECTED_RETRY_MS
                    is UsageCollector.Result.Failed -> collector.nextIntervalMs()
                    is UsageCollector.Result.Done -> collector.nextIntervalMs()
                }
                delay(wait)
            }
        }
    }

    companion object {
        const val PERIODIC = "usage_collect_periodic"
        private const val INITIAL_DELAY_MS = 45_000L
        private const val NOT_CONNECTED_RETRY_MS = 60_000L
    }
}
