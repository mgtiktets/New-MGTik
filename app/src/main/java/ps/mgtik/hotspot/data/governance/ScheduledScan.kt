package ps.mgtik.hotspot.data.governance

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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.notification.SystemNotifier
import ps.mgtik.hotspot.domain.governance.config.CaptureReason
import ps.mgtik.hotspot.domain.governance.config.ChangeHistory
import ps.mgtik.hotspot.domain.governance.config.SnapshotRetention
import ps.mgtik.hotspot.domain.repository.IAuthRepository
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

data class ScanSettings(val enabled: Boolean, val hours: Int, val lastRunMs: Long, val lastResult: String)

@Singleton
class ScanSettingsStore @Inject constructor(@ApplicationContext private val context: Context) {
    private val prefs get() = context.getSharedPreferences("mgtik_governance_scan", Context.MODE_PRIVATE)

    fun get() = ScanSettings(
        prefs.getBoolean("enabled", false), prefs.getInt("hours", 12),
        prefs.getLong("lastRun", 0), prefs.getString("lastResult", "").orEmpty()
    )

    fun recordRun(result: String) {
        prefs.edit().putLong("lastRun", System.currentTimeMillis()).putString("lastResult", result).apply()
    }

    /** يحفظ الإعداد ويجدول أو يلغي العامل. */
    fun schedule(enabled: Boolean, hours: Int) {
        prefs.edit().putBoolean("enabled", enabled).putInt("hours", hours).apply()
        val work = WorkManager.getInstance(context)
        if (!enabled) work.cancelUniqueWork(NAME)
        else work.enqueueUniquePeriodicWork(
            NAME, ExistingPeriodicWorkPolicy.UPDATE,
            PeriodicWorkRequestBuilder<GovernanceScanWorker>(hours.toLong(), TimeUnit.HOURS).build()
        )
    }

    private companion object { const val NAME = "governance_scan_periodic" }
}

/** لقطة دورية للقراءة فقط، وإشعار عند وجود تغيير. لا يعيد المحاولة: الدورة التالية تتكفل. */
@HiltWorker
class GovernanceScanWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val settings: ScanSettingsStore,
    private val repository: SnapshotRepository,
    private val routerState: IRouterStateManager,
    private val auth: IAuthRepository,
    private val notifier: SystemNotifier
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!settings.get().enabled || auth.getCurrentUser() == null) return Result.success()
        try {
            settings.recordRun(scan())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            settings.recordRun("فشل الفحص")
        }
        return Result.success()
    }

    private suspend fun scan(): String {
        val connected = withTimeoutOrNull(30_000L) {
            routerState.status.first { it.state == RouterConnectionState.CONNECTED }
        } != null
        if (!connected) return "تعذر الوصول للراوتر"
        val saved = repository.captureAndSave(routerState.status.value.config, CaptureReason.SCHEDULED)
        if (saved !is AppResult.Success) return "تعذر التقاط اللقطة"

        val all = repository.list()
        val current = all.firstOrNull { it.id == saved.data } ?: return "تعذر قراءة اللقطة"
        val sameRouter = all.filter { it.routerId == current.routerId }
        val recent = sameRouter.take(5).mapNotNull { repository.load(it.id) }
        val changes = ChangeHistory.build(recent).count { it.detectedMs == current.takenAtMs }

        SnapshotRetention.expired(
            sameRouter.map { SnapshotRetention.Candidate(it.id, it.takenAtMs, it.reason, it.name) }, keep = 30
        ).forEach { repository.delete(it) }

        if (changes > 0) {
            notifier.show("governance-${current.id}", "حوكمة الراوتر", "اكتُشف $changes تغيير في التكوين", null, null)
        }
        return if (changes > 0) "$changes تغيير" else "لا تغييرات"
    }
}
