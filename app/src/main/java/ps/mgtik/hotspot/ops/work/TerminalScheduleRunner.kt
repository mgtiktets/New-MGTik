package ps.mgtik.hotspot.ops.work

import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import ps.mgtik.hotspot.domain.model.RouterConnectionState
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.ops.core.OpsCorrelation
import ps.mgtik.hotspot.ops.core.OpsRecorder
import ps.mgtik.hotspot.ops.terminal.ScheduleExecution
import ps.mgtik.hotspot.ops.terminal.ScheduleStatus
import ps.mgtik.hotspot.ops.terminal.ScheduleStore
import ps.mgtik.hotspot.ops.terminal.TerminalExecutor
import ps.mgtik.hotspot.ops.terminal.TerminalStore
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** يشغّل الجداول المستحقة. يلتزم بسياسة [ScheduleExecution]؛ وتخصّه الأجزاء الفعلية: انتظار اتصال الراوتر، التنفيذ، الحفظ. */
@Singleton
class TerminalScheduleRunner @Inject constructor(
    private val executor: TerminalExecutor,
    private val routerState: IRouterStateManager,
    private val history: TerminalStore,
    private val schedules: ScheduleStore,
    private val recorder: OpsRecorder
) {
    private val _runningIds = MutableStateFlow<Set<Long>>(emptySet())
    /** للعرض فقط (مركز المهام). */
    val runningIds: StateFlow<Set<Long>> = _runningIds.asStateFlow()

    data class Summary(val due: Int, val ran: Int, val failed: Int, val unreachable: Int, val firstFailure: String?)

    suspend fun runDue(nowMs: Long = System.currentTimeMillis()): Summary {
        val due = schedules.all().filter { it.isDue(nowMs) }
        if (due.isEmpty()) return Summary(0, 0, 0, 0, null)

        // العملية قد تكون أقلعها العامل للتو: ننتظر اتصال الراوتر قليلاً (كعامل النسخ المجدول) ثم نعدّه غائباً لا فاشلاً
        val connected = withTimeoutOrNull(CONNECT_WAIT_MS) { routerState.status.first { it.state == RouterConnectionState.CONNECTED } }
        if (connected == null) {
            due.forEach { schedules.recordUnreachable(it.id, "Router is not connected") }
            return Summary(due.size, 0, 0, due.size, null)
        }
        val cfg = connected.config
        val target = cfg.host.takeIf { it.isNotBlank() }?.let { "$it:${cfg.port}" }

        var ran = 0; var failed = 0; var unreachable = 0; var firstFailure: String? = null
        for (s in due) {
            _runningIds.value = setOf(s.id)
            val r = try { ScheduleExecution.run(s, target, { System.currentTimeMillis() }, { UUID.randomUUID().toString() }) { cmd, corr ->
                // نفس سياسة Terminal: الأمر يسجّل فشله بنفسه فلا يُعدّ فشل النقل تحته خطأً ثانياً
                withContext(OpsCorrelation(corr, "terminal", reportsOwnFailures = true)) { executor.execute(cfg, cmd) }
            } } finally { _runningIds.value = emptySet() }
            r.events.forEach { recorder.record(it) }
            r.history.forEach { runCatching { history.addHistory(it) } }
            when (r.status) {
                ScheduleStatus.UNREACHABLE -> { unreachable++; schedules.recordUnreachable(s.id, r.message) }
                ScheduleStatus.INVALID -> { failed++; schedules.disable(s.id, r.message ?: "INVALID"); if (firstFailure == null) firstFailure = "${s.title}: ${r.message}" }
                ScheduleStatus.SUCCESS -> { ran++; schedules.recordRun(s.id, nowMs, r.status.name, null, r.output) }
                ScheduleStatus.FAILED, ScheduleStatus.CHECK_FAILED -> {
                    ran++; failed++
                    schedules.recordRun(s.id, nowMs, r.status.name, r.message, r.output)
                    if (firstFailure == null) firstFailure = "${s.title}: ${r.message}"
                }
            }
        }
        return Summary(due.size, ran, failed, unreachable, firstFailure)
    }

    private companion object { const val CONNECT_WAIT_MS = 20_000L }
}
