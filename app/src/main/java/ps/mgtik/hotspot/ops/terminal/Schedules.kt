package ps.mgtik.hotspot.ops.terminal

import kotlinx.coroutines.flow.Flow
import ps.mgtik.hotspot.ops.core.OpsEvent

/** أمر/Runbook للقراءة فقط يُنفَّذ دورياً في الخلفية. [body] نص نهائي (بلا متغيرات)، و[lastOutput] نتيجة آخر تشغيل ناجح أو فاشل (منقّاة ومقتطعة). */
data class ScheduleItem(
    val id: Long,
    val title: String,
    val body: String,
    val intervalMin: Int,
    val enabled: Boolean,
    val createdAtMs: Long,
    val lastRunAtMs: Long? = null,
    val lastStatus: String? = null,
    val lastMessage: String? = null,
    val lastOutput: String? = null,
    val disabledReason: String? = null
) {
    /** حان موعده؟ الهامش يمنع تفويت دورة حين يصل العامل قبل الموعد بقليل. التشغيل الأول فوري. */
    fun isDue(nowMs: Long): Boolean = enabled && (lastRunAtMs == null || nowMs - lastRunAtMs >= intervalMin * 60_000L - ScheduleRules.DUE_SLACK_MS)
}

interface ScheduleStore {
    val schedules: Flow<List<ScheduleItem>>
    suspend fun all(): List<ScheduleItem>
    suspend fun create(title: String, body: String, intervalMin: Int): Long
    suspend fun setEnabled(id: Long, enabled: Boolean)
    suspend fun delete(id: Long)
    /** يسجّل تشغيلاً فعلياً (نجاح/فشل/فشل تحقق) فيتحرك موعد الدورة التالية. */
    suspend fun recordRun(id: Long, atMs: Long, status: String, message: String?, output: String?)
    /** الراوتر غير متاح: يحدّث الحالة المعروضة فقط ولا يحرّك الموعد (تُعاد المحاولة في الدورة التالية). */
    suspend fun recordUnreachable(id: Long, message: String?)
    /** إيقاف تلقائي (لم يعد الأمر صالحاً للجدولة) مع السبب. */
    suspend fun disable(id: Long, reason: String)
}

/**
 * قيود الجدولة. الجدولة بلا إشراف، فهي لأوامر **القراءة فقط**: أي أمر يعدّل الراوتر يُرفض عند الإنشاء ويُعاد فحصه عند كل تشغيل
 * (نص محفوظ قد يتغيّر مفهوم أمانه مع تحديث التطبيق).
 */
object ScheduleRules {
    val INTERVALS_MIN = listOf(15, 60, 360, 1440)
    const val MAX_SCHEDULES = 10
    const val MAX_COMMANDS = 10
    const val DUE_SLACK_MS = 2 * 60_000L
    const val MAX_TITLE = 80

    enum class Problem { EMPTY, TOO_MANY_COMMANDS, HAS_VARIABLES, PARSE_ERROR, NOT_READ_ONLY, CONTAINS_SECRET, BAD_DIRECTIVE, TOO_MANY_SCHEDULES, BAD_INTERVAL }

    /** null = صالح للجدولة. */
    fun validate(body: String): Problem? {
        if (RunbookVars.hasVars(body)) return Problem.HAS_VARIABLES
        val plan = ScriptPlan.parse(body)
        if (plan.directiveErrors.isNotEmpty()) return Problem.BAD_DIRECTIVE
        if (plan.commands.isEmpty()) return Problem.EMPTY
        if (plan.commands.size > MAX_COMMANDS) return Problem.TOO_MANY_COMMANDS
        for (c in plan.commands) {
            val parsed = RouterOsCommandParser.parse(c.text) as? ParseResult.Ok ?: return Problem.PARSE_ERROR
            if (CommandSafety.classify(parsed.command).level != SafetyLevel.READ) return Problem.NOT_READ_ONLY
        }
        // نص محفوظ بلا إشراف لا يحمل أسرارً: التنقية تغيّر النص إن وجدت سراً، فيُرفض بدل حفظ نسخة مشوّهة
        if (CommandRedactor.redact(body) != body) return Problem.CONTAINS_SECRET
        return null
    }
}

enum class ScheduleStatus { SUCCESS, FAILED, CHECK_FAILED, UNREACHABLE, INVALID }

/** ما يجب فعله بعد تشغيل جدول: الحالة، النتيجة المعروضة، وما يُسجَّل (أحداث OPS وسجل Terminal للإخفاقات فقط). */
data class ScheduleRunResult(
    val status: ScheduleStatus,
    val message: String?,
    val output: String,
    val history: List<HistoryRecord>,
    val events: List<OpsEvent>
)

/**
 * تنفيذ جدول واحد (نقي: التنفيذ الفعلي مُمرَّر). سياسة التسجيل: النجاح لا يكتب في سجل Terminal (حتى لا يغمره كل ربع ساعة)
 * بل تُحفظ نتيجته الأخيرة في الجدول نفسه؛ الفشل وفشل التحقق يُكتبان في السجل بمعرّف ارتباط يربطهما بـ Monitor.
 * غياب الراوتر لا يُعدّ فشلاً: لا أحداث ولا سجل، ويُعاد الموعد في الدورة التالية.
 */
object ScheduleExecution {
    private const val MAX_OUTPUT_CHARS = 64_000
    private val UNREACHABLE = setOf(TerminalStatus.CONNECTION_FAILED, TerminalStatus.TIMEOUT, TerminalStatus.OPERATION_TIMEOUT, TerminalStatus.NOT_SENT)

    suspend fun run(
        s: ScheduleItem, target: String?, nowMs: () -> Long, newCorrelationId: () -> String,
        exec: suspend (TerminalCommand, String) -> TerminalOutcome
    ): ScheduleRunResult {
        ScheduleRules.validate(s.body)?.let { return ScheduleRunResult(ScheduleStatus.INVALID, it.name, "", emptyList(), emptyList()) }
        val plan = ScriptPlan.parse(s.body)
        val events = ArrayList<OpsEvent>()
        val history = ArrayList<HistoryRecord>()
        val out = StringBuilder()
        val batchId = "schedule:${s.id}:${nowMs()}"
        for (c in plan.commands) {
            val cmd = (RouterOsCommandParser.parse(c.text) as ParseResult.Ok).command
            val corr = newCorrelationId()
            val started = nowMs()
            val outcome = exec(cmd, corr)
            if (outcome.status in UNREACHABLE) return ScheduleRunResult(ScheduleStatus.UNREACHABLE, outcome.message ?: outcome.status.name, "", emptyList(), emptyList())
            events += TerminalOpsMapper.toEvent(c.text, cmd, outcome, started, corr, target, null)
            val text = outcome.rows.takeIf { it.isNotEmpty() }?.let { formatRowsAsText(it) }.orEmpty()
            out.append("> ").append(c.text).append('\n').append(text).append('\n')
            if (!outcome.isSuccess) {
                history += HistoryRecord(c.text, started, outcome.status.name, outcome.durationMs, corr, batchId, outcome.message, outcome.errorCode, outcome.transport?.name, outcome.affected, outcome.total, outcome.failures, text.ifEmpty { null })
                return ScheduleRunResult(ScheduleStatus.FAILED, outcome.message ?: outcome.status.name, out.toString().trimEnd().take(MAX_OUTPUT_CHARS), history, events)
            }
            val bad = c.expects.firstOrNull { !it.check(text) }
            if (bad != null) {
                events += TerminalOpsMapper.checkFailedEvent(bad.failureDetail(), nowMs(), corr, target)
                history += HistoryRecord(bad.directive(), nowMs(), "CHECK_FAILED", 0, corr, batchId, bad.failureDetail(), "CHECK_FAILED")
                return ScheduleRunResult(ScheduleStatus.CHECK_FAILED, bad.failureDetail(), out.toString().trimEnd().take(MAX_OUTPUT_CHARS), history, events)
            }
        }
        return ScheduleRunResult(ScheduleStatus.SUCCESS, null, out.toString().trimEnd().take(MAX_OUTPUT_CHARS), history, events)
    }
}
