package ps.mgtik.hotspot.ops.tasks

import ps.mgtik.hotspot.domain.backuppolicy.BackupPolicy
import ps.mgtik.hotspot.domain.backuppolicy.PolicyFrequency
import ps.mgtik.hotspot.domain.backuppolicy.PolicyMath
import ps.mgtik.hotspot.domain.backuppolicy.PolicyRun
import ps.mgtik.hotspot.domain.backuppolicy.PolicyRunStatus
import ps.mgtik.hotspot.domain.backuppolicy.PolicyTrigger
import ps.mgtik.hotspot.domain.cleanup.CleanupScope
import ps.mgtik.hotspot.domain.cleanup.schedule.CleanupSchedule
import ps.mgtik.hotspot.domain.cleanup.schedule.CleanupScheduleMath
import ps.mgtik.hotspot.domain.cleanup.schedule.RunStatus
import ps.mgtik.hotspot.domain.cleanup.schedule.RunTrigger
import ps.mgtik.hotspot.domain.cleanup.schedule.ScheduleKind
import ps.mgtik.hotspot.domain.cleanup.schedule.ScheduleRun
import ps.mgtik.hotspot.domain.dbbackup.BackupRecord
import ps.mgtik.hotspot.domain.dbbackup.BackupSettings
import ps.mgtik.hotspot.domain.dbbackup.BackupStatus
import ps.mgtik.hotspot.domain.dbbackup.BackupType
import ps.mgtik.hotspot.domain.dbbackup.DbOperation
import ps.mgtik.hotspot.domain.dbbackup.Frequency
import ps.mgtik.hotspot.domain.dbbackup.OpType
import ps.mgtik.hotspot.domain.dbbackup.ScheduleMath
import ps.mgtik.hotspot.ops.core.JobOutcome
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsJobs
import ps.mgtik.hotspot.ops.terminal.ScheduleItem
import java.time.ZoneId

/** تحويل بيانات كل وحدة إلى [UnifiedTask]. دوال نقية تستعمل حساب المواعيد الخاص بالوحدة نفسها ولا تعيد تعريفه. */
object TaskMappers {
    const val HISTORY = 20

    /** الحالة الحالية: قيد التنفيذ ← بانتظار التنفيذ ← نتيجة آخر تنفيذ فعلي ← لم تُنفَّذ. */
    fun stateOf(running: Boolean, due: Boolean, last: TaskRun?): TaskState = when {
        running -> TaskState.RUNNING
        due -> TaskState.WAITING
        else -> when (last?.outcome) {
            null -> TaskState.NEVER_RAN
            TaskOutcome.SUCCESS -> TaskState.SUCCEEDED
            TaskOutcome.PARTIAL -> TaskState.PARTIAL
            TaskOutcome.FAILED -> TaskState.FAILED
            TaskOutcome.RUNNING -> TaskState.RUNNING
            TaskOutcome.SKIPPED, TaskOutcome.MISSED, TaskOutcome.CANCELLED -> TaskState.SKIPPED
        }
    }

    private fun next(enabled: Boolean, pending: Long?, upcoming: Long?): NextRun = when {
        !enabled -> NextRun.None
        pending != null -> NextRun.Overdue(pending)
        upcoming != null -> NextRun.At(upcoming)
        else -> NextRun.None
    }

    // ───── سياسات النسخ ─────

    /** السياسة اليدوية ليست مهمة مجدولة فلا تُعرض. */
    fun backupPolicy(p: BackupPolicy, runs: List<PolicyRun>, running: Boolean, now: Long, zone: ZoneId): UnifiedTask? {
        if (!p.isScheduled) return null
        val mine = runs.filter { it.policyId == p.id }.sortedByDescending { it.finishedAtMillis }
        val history = mine.take(HISTORY).map { r ->
            TaskRun(
                r.finishedAtMillis,
                when (r.status) {
                    PolicyRunStatus.SUCCESS -> TaskOutcome.SUCCESS
                    PolicyRunStatus.PARTIAL -> TaskOutcome.PARTIAL
                    PolicyRunStatus.FAILED -> TaskOutcome.FAILED
                    PolicyRunStatus.SKIPPED_OFFLINE, PolicyRunStatus.SKIPPED_BUSY -> TaskOutcome.SKIPPED
                    PolicyRunStatus.MISSED -> TaskOutcome.MISSED
                },
                r.message, r.trigger == PolicyTrigger.MANUAL
            )
        }
        val last = history.firstOrNull { it.outcome.executed() }
        val pending = PolicyMath.pendingSlot(p, now, zone)
        val s = p.schedule
        return UnifiedTask(
            key = "policy:${p.id}", owner = TaskOwner.BACKUP_POLICY, title = p.name,
            detail = p.kinds.sortedBy { it.ordinal }.joinToString(" · ") { "." + it.extension },
            enabled = p.enabled,
            cadence = when (s.frequency) {
                PolicyFrequency.DAILY -> Cadence.Daily(s.hour, s.minute)
                PolicyFrequency.WEEKLY -> Cadence.Weekly(s.weekdays, s.hour, s.minute)
                PolicyFrequency.MONTHLY -> Cadence.Monthly(s.dayOfMonth, s.hour, s.minute)
                PolicyFrequency.INTERVAL -> Cadence.EveryMinutes(s.intervalMinutes)
                PolicyFrequency.ONCE -> Cadence.Once(s.startDate, s.hour, s.minute)
                PolicyFrequency.MANUAL -> null
            },
            nextRun = next(p.enabled, pending, PolicyMath.nextSlotAfter(p, now, zone)),
            lastRun = last, state = stateOf(running, p.enabled && pending != null, last), history = history, link = TaskLink.BackupPolicies
        )
    }

    // ───── التنظيف المجدول ─────

    fun cleanup(s: CleanupSchedule, runs: List<ScheduleRun>, running: Boolean, targetLabel: String, now: Long, zone: ZoneId): UnifiedTask {
        val history = runs.sortedByDescending { it.finishedAtMillis }.take(HISTORY).map { r ->
            val counts = if (r.matched > 0 || r.processed > 0 || r.failed > 0) "${r.processed}/${r.matched}" + (if (r.failed > 0) " ✗${r.failed}" else "") else ""
            TaskRun(
                r.finishedAtMillis,
                when (r.status) {
                    RunStatus.SUCCESS, RunStatus.NOTHING_TO_DO -> TaskOutcome.SUCCESS
                    RunStatus.PARTIAL -> TaskOutcome.PARTIAL
                    RunStatus.FAILED -> TaskOutcome.FAILED
                    // تجاوز سقف الأمان: نُفّذ الفحص ولم يُحذف شيء
                    RunStatus.SKIPPED_LIMIT -> TaskOutcome.SKIPPED
                    RunStatus.SKIPPED_OFFLINE, RunStatus.SKIPPED_BUSY -> TaskOutcome.CANCELLED
                    RunStatus.MISSED -> TaskOutcome.MISSED
                },
                listOf(counts, r.message).filter { it.isNotBlank() }.joinToString(" — "),
                r.trigger == RunTrigger.MANUAL
            )
        }
        val last = history.firstOrNull { it.outcome.executed() || it.outcome == TaskOutcome.SKIPPED }
        val pending = CleanupScheduleMath.pendingSlot(s, now, zone)
        val router = s.scope == CleanupScope.ROUTER
        return UnifiedTask(
            key = "cleanup:${s.id}", owner = if (router) TaskOwner.CLEANUP_ROUTER else TaskOwner.CLEANUP_UM, title = s.name, detail = targetLabel,
            enabled = s.enabled,
            cadence = when (s.kind) {
                ScheduleKind.DAILY -> Cadence.Daily(s.hour, s.minute)
                ScheduleKind.WEEKLY -> Cadence.Weekly(s.weekdays, s.hour, s.minute)
                ScheduleKind.MONTHLY -> Cadence.Monthly(s.dayOfMonth, s.hour, s.minute)
                ScheduleKind.INTERVAL -> Cadence.EveryMinutes(s.intervalMinutes)
                ScheduleKind.ONCE -> Cadence.Once(s.startDate, s.hour, s.minute)
            },
            nextRun = next(s.enabled, pending, CleanupScheduleMath.nextSlotAfter(s, now, zone)),
            lastRun = last, state = stateOf(running, s.enabled && pending != null, last), history = history, link = TaskLink.Cleanup(router)
        )
    }

    // ───── النسخ التلقائي لقاعدة User Manager (الإعداد المستقل) ─────

    /** null = لم يُفعَّل قط ولا سجل له. */
    fun umAutoBackup(
        s: BackupSettings, lastDoneSlot: Long?, records: List<BackupRecord>, operations: List<DbOperation>, now: Long, zone: ZoneId
    ): UnifiedTask? {
        // مفاتيح الإعداد المستقل «s<دقيقة>»؛ مفاتيح السياسات «pol-…» فلا تختلط
        val own = records.filter { it.type == BackupType.SCHEDULED && it.slotKey?.matches(SLOT_KEY) == true }
        val missed = operations.filter { it.type == OpType.MISSED_BACKUP && it.backupName?.matches(SLOT_KEY) == true }
        if (!s.autoEnabled && s.anchorMillis <= 0L && own.isEmpty()) return null
        val history = (own.map { r ->
            TaskRun(
                r.createdAtMillis,
                when (r.status) { BackupStatus.READY -> TaskOutcome.SUCCESS; BackupStatus.FAILED -> TaskOutcome.FAILED; BackupStatus.RUNNING -> TaskOutcome.RUNNING },
                r.error ?: r.name
            )
        } + missed.map { TaskRun(it.startedAtMillis, TaskOutcome.MISSED, it.error.orEmpty()) })
            .sortedByDescending { it.atMs }.take(HISTORY)
        val last = history.firstOrNull { it.outcome.executed() }
        val pending = ScheduleMath.pendingSlot(s, lastDoneSlot, now, zone)
        val running = own.any { it.status == BackupStatus.RUNNING }
        return UnifiedTask(
            key = "um_auto_backup", owner = TaskOwner.UM_AUTO_BACKUP, title = null, enabled = s.autoEnabled,
            cadence = when (s.frequency) {
                Frequency.DAILY -> Cadence.Daily(s.hour, s.minute)
                Frequency.WEEKLY -> Cadence.Weekly(setOf(s.weekday), s.hour, s.minute)
                Frequency.CUSTOM -> Cadence.EveryMinutes(s.customIntervalHours * 60L)
            },
            nextRun = next(s.autoEnabled, pending, ScheduleMath.nextSlotAfter(s, now, zone)),
            lastRun = last, state = stateOf(running, pending != null, last), history = history, link = TaskLink.UmBackupTool
        )
    }

    // ───── النسخ المجدول لقواعد بيانات التطبيق ─────

    /**
     * [dueTimes] من مركز قاعدة البيانات نفسه: لكل قاعدة مختارة موعد استحقاقها (null = لم تُنسخ بعد فهي مستحقة).
     * [history] النسخ المجدولة الموجودة فعلاً؛ المحاولات الفاشلة لا يحتفظ المركز لها بسجل مميّز.
     */
    fun localDbBackup(enabled: Boolean, intervalDays: Int, dbNames: List<String>, dueTimes: List<Long?>, history: List<TaskRun>, now: Long): UnifiedTask? {
        if (!enabled && history.isEmpty()) return null
        val sorted = history.sortedByDescending { it.atMs }.take(HISTORY)
        val due = enabled && dueTimes.any { it == null || it <= now }
        val nextRun = when {
            !enabled || dueTimes.isEmpty() -> NextRun.None
            due -> NextRun.Overdue(dueTimes.filterNotNull().filter { it <= now }.minOrNull())
            else -> NextRun.At(dueTimes.filterNotNull().min())
        }
        return UnifiedTask(
            key = "local_db_backup", owner = TaskOwner.LOCAL_DB_BACKUP, title = null, detail = dbNames.joinToString("، "), enabled = enabled,
            cadence = Cadence.EveryMinutes(intervalDays * 1440L), nextRun = nextRun, lastRun = sorted.firstOrNull(),
            state = stateOf(false, due, sorted.firstOrNull()), history = sorted, link = TaskLink.LocalDbBackup
        )
    }

    // ───── أوامر الطرفية المجدولة ─────

    fun terminal(s: ScheduleItem, running: Boolean, now: Long): UnifiedTask {
        val unreachable = s.lastStatus == "UNREACHABLE"
        // «UNREACHABLE» لا يحرّك lastRunAtMs: نتيجة التشغيل الفعلي السابق لم تعد محفوظة
        val last = s.lastRunAtMs?.takeIf { !unreachable }?.let { at ->
            when (s.lastStatus) {
                "SUCCESS" -> TaskRun(at, TaskOutcome.SUCCESS)
                "FAILED", "CHECK_FAILED", "INVALID" -> TaskRun(at, TaskOutcome.FAILED, s.lastMessage.orEmpty())
                else -> null
            }
        }
        val due = s.isDue(now)
        return UnifiedTask(
            key = "terminal:${s.id}", owner = TaskOwner.TERMINAL, title = s.title, detail = if (unreachable) s.lastMessage else null,
            enabled = s.enabled, cadence = Cadence.EveryMinutes(s.intervalMin.toLong()),
            nextRun = when {
                !s.enabled -> NextRun.None
                due -> NextRun.Overdue(s.lastRunAtMs?.let { it + s.intervalMin * 60_000L })
                else -> NextRun.At(s.lastRunAtMs!! + s.intervalMin * 60_000L)
            },
            lastRun = last, lastRunUnknownResultMs = if (last == null) s.lastRunAtMs else null,
            state = stateOf(running, due, last), action = s.body, disabledReason = s.disabledReason, link = TaskLink.TerminalSchedules
        )
    }

    // ───── مهام التطبيق الداخلية ─────

    /** تظهر فقط حين يفعّلها المستخدم. حالتها من هذه العملية وحدها، بلا سجل تنفيذ محفوظ. */
    fun networkMonitor(enabled: Boolean, lastMs: Long, failed: Boolean): UnifiedTask? {
        if (!enabled) return null
        val last = lastMs.takeIf { it > 0 }?.let { TaskRun(it, if (failed) TaskOutcome.FAILED else TaskOutcome.SUCCESS) }
        return UnifiedTask(
            key = "network:monitor", owner = TaskOwner.NETWORK_MONITOR, title = null, enabled = true,
            nextRun = NextRun.Unavailable, lastRun = last, state = stateOf(false, false, last), link = TaskLink.NetworkCenter
        )
    }

    /** [events] أحداث المهمة (الأحدث أولاً). [nextMs] من WorkManager نفسه؛ null = غير متاح. */
    fun internalJob(owner: TaskOwner, events: List<OpsEvent>, running: Boolean, nextMs: Long?, intervalMinutes: Long, link: TaskLink): UnifiedTask {
        val history = events.take(HISTORY).map { e ->
            TaskRun(
                e.timestampMs,
                when (OpsJobs.outcomeOf(e)) {
                    JobOutcome.SUCCESS -> TaskOutcome.SUCCESS
                    JobOutcome.SKIPPED -> TaskOutcome.SKIPPED
                    JobOutcome.RETRY, JobOutcome.FAILED -> TaskOutcome.FAILED
                    JobOutcome.CANCELLED -> TaskOutcome.CANCELLED
                },
                e.errorMessage.orEmpty()
            )
        }
        val last = history.firstOrNull { it.outcome.executed() }
        return UnifiedTask(
            key = "job:${owner.name}", owner = owner, title = null, enabled = true, cadence = Cadence.EveryMinutes(intervalMinutes),
            nextRun = nextMs?.let { NextRun.At(it) } ?: NextRun.Unavailable,
            lastRun = last, state = stateOf(running, false, last), history = history, link = link
        )
    }

    private fun TaskOutcome.executed() = this == TaskOutcome.SUCCESS || this == TaskOutcome.PARTIAL || this == TaskOutcome.FAILED

    private val SLOT_KEY = Regex("s\\d+")
}
