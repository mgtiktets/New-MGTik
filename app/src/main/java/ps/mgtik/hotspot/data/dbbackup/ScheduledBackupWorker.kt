package ps.mgtik.hotspot.data.dbbackup

import ps.mgtik.hotspot.ops.core.JobRun
import ps.mgtik.hotspot.ops.core.OpsJob
import ps.mgtik.hotspot.ops.work.tracked
import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import ps.mgtik.hotspot.domain.dbbackup.*
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.repository.IAuthRepository
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import java.time.ZoneId

/**
 * ينفّذ موعد النسخ المجدول المستحق (إن وُجد) بمنطق صريح:
 *  - لا موعد مستحق ← ينتهي (دورة فارغة).
 *  - الراوتر غير متصل ← الموعد يبقى معلّقاً ويُسجَّل «فائت» مرة واحدة؛ يُنفَّذ عند عودة الاتصال (RUN_ON_RECONNECT) أو يُتجاوز بعد
 *    مهلة سماح (SKIP).
 *  - الموعد مفتاحه ثابت ([ScheduleMath.slotKey]) فلا نسخة مكررة مهما تكررت المحاولات؛ نسخة مقطوعة لنفس الموعد تُستأنف.
 *  - فشل متكرر لموعد واحد يتوقف بعد [BackupSettings.retryAttempts] محاولات (يُسجَّل) ولا يحجب المواعيد التالية.
 */
@HiltWorker
class ScheduledBackupWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val store: BackupSettingsStore,
    private val backups: UmBackupService,
    private val log: OperationLog,
    private val routerState: IRouterStateManager,
    private val auth: IAuthRepository,
    private val clock: DbClock,
    private val events: BackupEventSink
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = tracked(OpsJob.DB_BACKUP) { runJob() }

    private suspend fun JobRun.runJob(): Result {
        val s = store.get()
        if (!s.autoEnabled) { skip("auto backup disabled"); return Result.success() }
        // بلا جلسة سحابية لا يتوفر إعداد الراوتر (مصدره السحابة): لا نسجّل فشلاً كاذباً
        if (auth.getCurrentUser() == null) { skip("no cloud session"); return Result.success() }
        try {
            backups.reindexFromDisk()
            val now = clock.now()
            val zone = ZoneId.systemDefault()
            val slot = ScheduleMath.pendingSlot(s, store.lastDoneSlot(), now, zone) ?: run { skip("no backup slot due"); return Result.success() }

            val connected = withTimeoutOrNull(CONNECT_WAIT_MS) { routerState.status.first { it.state == RouterConnectionState.CONNECTED } } != null
            if (!connected) {
                recordMissedOnce(slot, "router unreachable at scheduled time")
                if (s.missedPolicy == MissedPolicy.SKIP && now - slot > SKIP_GRACE_MS) store.setLastDoneSlot(slot)
                skip("router unreachable at scheduled time")
                return Result.success()                              // الدورة التالية تعيد المحاولة
            }

            val earlier = ScheduleMath.countSlots(s, store.lastDoneSlot() ?: (s.anchorMillis - 1), slot, zone) - 1
            if (earlier > 0) recordMissedOnce(slot, "$earlier earlier slot(s) were missed; running only the latest")

            try {
                backups.create(BackupType.SCHEDULED, ScheduleMath.slotKey(slot))
                store.setLastDoneSlot(slot)
            } catch (e: DbBackupException) {
                when {
                    e.code == DbErr.BUSY -> skip("another backup operation in progress")   // عملية أخرى جارية: الدورة التالية
                    else -> {
                        failWith(e.code.toString(), e.message)
                        val n = store.incrementAttempts(slot)
                        if (n > s.retryAttempts) { recordMissedOnce(slot, "gave up after $n attempts: ${e.code}", notify = false); store.setLastDoneSlot(slot); events.scheduledFailed(ScheduleMath.slotKey(slot), n, e.code) }
                    }
                }
            }
            return Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(e)
            return if (runAttemptCount >= MAX_UNEXPECTED_ATTEMPTS) Result.failure() else Result.retry()
        }
    }

    private suspend fun recordMissedOnce(slot: Long, reason: String, notify: Boolean = true) {
        if (store.missedLoggedSlot() == slot) return
        store.setMissedLoggedSlot(slot)
        val id = log.start(OpType.MISSED_BACKUP, ScheduleMath.slotKey(slot), routerState.status.value.config.host)
        log.finish(id, OpResult.FAILED, reason.take(300), 0)
        if (notify) events.scheduledMissed(ScheduleMath.slotKey(slot))
    }

    private companion object {
        const val CONNECT_WAIT_MS = 25_000L
        const val SKIP_GRACE_MS = 30 * 60_000L
        const val MAX_UNEXPECTED_ATTEMPTS = 5
    }
}
