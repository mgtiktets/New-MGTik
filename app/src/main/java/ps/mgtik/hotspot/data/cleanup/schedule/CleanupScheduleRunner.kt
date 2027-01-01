package ps.mgtik.hotspot.data.cleanup.schedule

import ps.mgtik.hotspot.domain.cleanup.CleanupCompatibility
import ps.mgtik.hotspot.domain.cleanup.UnattendedPolicy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import ps.mgtik.hotspot.core.result.ApiError
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.cleanup.CleanupService
import ps.mgtik.hotspot.domain.cleanup.*
import ps.mgtik.hotspot.domain.cleanup.schedule.*
import ps.mgtik.hotspot.domain.dbbackup.DbClock
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * ينفّذ المجدولات فوق آليات التنظيف نفسها ([CleanupService]: القراءة، محرك الفلاتر، الحماية، الحذف بتحقق، Audit) دون منطق موازٍ.
 * سياسة التنفيذ:
 *  - لا تداخل: مجدول قيد التنفيذ لا يبدأ ثانية (يُسجَّل SKIPPED_BUSY عند الطلب اليدوي)، وتنظيف واحد في كل لحظة على مستوى التطبيق.
 *  - كل محاولة تقرأ الراوتر من جديد وتعيد حساب المطابقة، والحذف نفسه يتحقق قبل كل عنصر (ALREADY_GONE/SKIPPED_CHANGED): إعادة المحاولة لا تحذف شيئاً مرتين.
 *  - الراوتر غير متصل: يُؤجَّل الموعد ويبقى معلّقاً (يُسجَّل مرة واحدة) ويُعاد كل دورة؛ موعد أحدث يحل محله والأقدم يُسجَّل «فائت».
 *    مرة واحدة تسقط بعد 24 ساعة. فشل غير اتصالي أو فشل جزئي بانقطاع يُعاد حتى [MAX_ATTEMPTS] محاولات ثم يُغلق الموعد بنتيجته.
 *  - سقف أمان [CleanupSchedule.maxItems]: مطابقة أكبر منه لا تُحذف ويُسجَّل SKIPPED_LIMIT.
 * الدقة تقريبية (دورة WorkManager 15 دقيقة + قيود Doze)؛ لا ضمان لتنفيذ بالدقيقة.
 */
@Singleton
class CleanupScheduleRunner @Inject constructor(
    private val store: CleanupScheduleStore,
    private val service: CleanupService,
    private val routerState: IRouterStateManager,
    private val clock: DbClock,
    private val events: CleanupEventSink
) {
    private val running = ConcurrentHashMap.newKeySet<String>()
    private val _runningIds = MutableStateFlow<Set<String>>(emptySet())
    /** للعرض فقط (مركز المهام): ما يُنفَّذ الآن فعلاً في هذه العملية. */
    val runningIds: StateFlow<Set<String>> = _runningIds.asStateFlow()

    /** يستدعيه العامل الدوري: ينفّذ كل موعد مستحق (مجدولاً بعد مجدول). */
    suspend fun runDue() {
        val now = clock.now()
        val zone = ZoneId.systemDefault()
        val due = store.all.value.filter { CleanupScheduleMath.pendingSlot(it, now, zone) != null }
        if (due.isEmpty()) return
        val connected = withTimeoutOrNull(CONNECT_WAIT_MS) { routerState.status.first { it.state == RouterConnectionState.CONNECTED } } != null
        for (s in due) runScheduled(s.id, connected)
    }

    private suspend fun runScheduled(id: String, connected: Boolean) {
        val s = store.get(id) ?: return
        val now = clock.now()
        val zone = ZoneId.systemDefault()
        val slot = CleanupScheduleMath.pendingSlot(s, now, zone) ?: return
        val skipped = CleanupScheduleMath.skippedBefore(s, slot, zone)
        if (skipped > 0 && s.noteLoggedSlot != slot) {
            record(s, ScheduleRun(s.id, now, now, slot, RunTrigger.SCHEDULED, RunStatus.MISSED, message = "$skipped earlier slot(s) were missed; only the latest runs"))
        }
        if (!connected) {
            if (CleanupScheduleMath.onceExpired(s, slot, now)) {
                record(s, ScheduleRun(s.id, now, now, slot, RunTrigger.SCHEDULED, RunStatus.MISSED, message = "one-time task expired: router unreachable for 24h"))
                store.update(id) { it.copy(lastDoneSlot = slot) }
                return
            }
            if (s.noteLoggedSlot != slot) {
                record(s, ScheduleRun(s.id, now, now, slot, RunTrigger.SCHEDULED, RunStatus.SKIPPED_OFFLINE, message = "router unreachable; postponed and will retry"))
                store.update(id) { it.copy(noteLoggedSlot = slot) }
            }
            return
        }
        val run = execute(s, slot, RunTrigger.SCHEDULED)
        when (run.status) {
            RunStatus.SKIPPED_OFFLINE, RunStatus.SKIPPED_BUSY -> Unit   // يبقى معلّقاً للدورة التالية دون عدّ محاولة
            RunStatus.SUCCESS, RunStatus.NOTHING_TO_DO, RunStatus.SKIPPED_LIMIT, RunStatus.MISSED -> store.update(id) { it.copy(lastDoneSlot = slot, attempts = 0) }
            RunStatus.PARTIAL, RunStatus.FAILED -> store.update(id) { cur ->
                val n = (if (cur.attemptSlot == slot) cur.attempts else 0) + 1
                if (n >= MAX_ATTEMPTS) cur.copy(lastDoneSlot = slot, attempts = 0, attemptSlot = 0) else cur.copy(attemptSlot = slot, attempts = n)
            }
        }
    }

    /** تنفيذ يدوي فوري (يعمل حتى لو المجدول متوقف) ولا يمسّ موعداً مجدولاً. */
    suspend fun runNow(id: String): ScheduleRun? {
        val s = store.get(id) ?: return null
        return execute(s, 0L, RunTrigger.MANUAL)
    }

    private suspend fun execute(s: CleanupSchedule, slot: Long, trigger: RunTrigger): ScheduleRun {
        val started = clock.now()
        if (!running.add(s.id)) return record(s, ScheduleRun(s.id, started, started, slot, trigger, RunStatus.SKIPPED_BUSY, message = "previous run still in progress"), persist = trigger == RunTrigger.MANUAL)
        _runningIds.update { it + s.id }
        try {
            val run = try { doRun(s, slot, trigger, started) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                ScheduleRun(s.id, started, clock.now(), slot, trigger, RunStatus.FAILED, message = e.message.orEmpty().take(200))
            }
            val transient = run.status == RunStatus.SKIPPED_OFFLINE || run.status == RunStatus.SKIPPED_BUSY
            // موعد مؤجَّل يتكرر كل دورة: يُسجَّل مرة واحدة لكل موعد (والتنفيذ اليدوي يُسجَّل دائماً)
            val persist = trigger == RunTrigger.MANUAL || !transient || s.noteLoggedSlot != slot
            if (trigger == RunTrigger.SCHEDULED && transient && persist) store.update(s.id) { it.copy(noteLoggedSlot = slot) }
            return record(s, run, persist)
        } finally { running.remove(s.id); _runningIds.update { it - s.id } }
    }

    private suspend fun doRun(s: CleanupSchedule, slot: Long, trigger: RunTrigger, started: Long): ScheduleRun {
        fun run(status: RunStatus, matched: Int = 0, processed: Int = 0, failed: Int = 0, msg: String = "") =
            ScheduleRun(s.id, started, clock.now(), slot, trigger, status, matched, processed, failed, msg)
        fun offlineOrFail(e: ApiError): ScheduleRun = when {
            e.code == CleanupService.ERR_BUSY -> run(RunStatus.SKIPPED_BUSY, msg = e.message.take(160))
            e.retryable || ApiError.isRouterConnectivityCode(e.code) -> run(RunStatus.SKIPPED_OFFLINE, msg = e.message.take(160))
            else -> run(RunStatus.FAILED, msg = "${e.code}: ${e.message}".take(200))
        }

        if (s.target == CleanupTarget.ROUTER_LOGS) {
            if (!CleanupCompatibility.SCHEDULED_LOG_CLEAR_ENABLED) {
                store.update(s.id) { it.copy(enabled = false) }
                return run(RunStatus.FAILED, msg = "scheduled router log clearing is disabled; schedule paused, nothing was cleared")
            }
            return when (val r = service.clearRouterLogsScheduled(s.minEntries, "schedule:${s.name}")) {
                is AppResult.Error -> offlineOrFail(r.error)
                is AppResult.Loading -> run(RunStatus.SKIPPED_BUSY)
                is AppResult.Success -> {
                    val d = r.data ?: return run(RunStatus.NOTHING_TO_DO, msg = "below minimum entries")
                    when {
                        !d.restored -> run(RunStatus.FAILED, d.before, d.removed, 1, "memory-lines NOT restored: set it back to ${d.originalLines} manually")
                        d.after == null -> run(RunStatus.PARTIAL, d.before, 0, 1, "cleared but verification read failed")
                        else -> run(RunStatus.SUCCESS, d.before, d.removed)
                    }
                }
            }
        }

        val issues = CleanupFilterEngine.validate(s.target, s.filter)
        if (issues.isNotEmpty()) return run(RunStatus.FAILED, msg = "invalid filter: ${issues.first().code}")
        val protection = CleanupProtection.parse(s.protectedUsernames, s.protectedProfiles)
        val dataset = when (val l = service.load(s.target, protection)) {
            is AppResult.Success -> l.data
            is AppResult.Error -> return offlineOrFail(l.error)
            is AppResult.Loading -> return run(RunStatus.SKIPPED_BUSY)
        }
        val preview = CleanupFilterEngine.preview(dataset, s.filter)
        val eligible = preview.eligible.filter(UnattendedPolicy::allows)
        if (eligible.isEmpty()) return run(RunStatus.NOTHING_TO_DO, preview.matched.size, msg = if (preview.matched.isNotEmpty()) "all matches are protected or unused (unused is manual only)" else "")
        if (eligible.size > s.maxItems) return run(RunStatus.SKIPPED_LIMIT, eligible.size, msg = "matches ${eligible.size} > limit ${s.maxItems}; nothing deleted")
        return when (val x = service.execute(preview, eligible, eligible.size, "schedule:${s.name} ${CleanupFilterEngine.describe(s.filter)}", { false }, { _, _ -> })) {
            is AppResult.Error -> offlineOrFail(x.error)
            is AppResult.Loading -> run(RunStatus.SKIPPED_BUSY)
            is AppResult.Success -> {
                val rep = x.data
                val bad = rep.failed + rep.notAttempted
                val status = when { bad == 0 -> RunStatus.SUCCESS; rep.deleted > 0 -> RunStatus.PARTIAL; else -> RunStatus.FAILED }
                run(status, eligible.size, rep.deleted, bad, rep.stopReason?.name.orEmpty())
            }
        }
    }

    private suspend fun record(s: CleanupSchedule, run: ScheduleRun, persist: Boolean = true): ScheduleRun {
        if (!persist) return run
        store.addRun(run)
        if (run.status != RunStatus.SKIPPED_BUSY || run.trigger == RunTrigger.MANUAL) {
            store.update(s.id) { it.copy(lastRunMillis = run.finishedAtMillis, lastStatus = run.status, lastMessage = run.message.take(200)) }
        }
        events.scheduledRun(s.id, s.name, run)
        return run
    }

    companion object {
        const val MAX_ATTEMPTS = 3
        private const val CONNECT_WAIT_MS = 25_000L
    }
}
