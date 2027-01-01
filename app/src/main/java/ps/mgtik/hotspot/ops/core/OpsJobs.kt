package ps.mgtik.hotspot.ops.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withContext

/**
 * المهام الخلفية التي يراقبها OPS. [expectedIntervalMs] ≠ null للمهام التي تعمل دورياً دائماً (يُكشف توقفها)؛
 * أما مهام تعمل عند الطلب أو حسب إعداد المستخدم فلا يُعدّ غياب تشغيلها توقفاً.
 * خدمة مراقبة الاتصال (ConnectionMonitorService) خدمة أمامية لا مهمة دورية، ولذلك ليست هنا.
 */
enum class OpsJob(val id: String, val expectedIntervalMs: Long? = null) {
    DB_BACKUP("db_backup"),
    BACKUP_POLICY("backup_policy"),
    /** النسخ المجدول لقواعد بيانات التطبيق المحلية (مركز قاعدة البيانات)؛ يعمل فقط حين تُفعَّل سياسته. */
    LOCAL_DB_BACKUP("local_db_backup"),
    CLEANUP("cleanup"),
    /** الفحص اليومي لمساحة الراوتر (مدير الملفات)؛ يعمل فقط حين يُفعَّل. */
    FILE_STORAGE("file_storage"),
    OFFLINE_SYNC("offline_sync", 15 * 60_000L),
    USAGE_COLLECT("usage_collect", 15 * 60_000L),
    GENERATION("generation"),
    /** أوامر القراءة المجدولة من Terminal؛ العامل دوري دائماً (كل 15 دقيقة) فتوقفه يُكشف. */
    TERMINAL_SCHEDULE("terminal_schedule", 15 * 60_000L);

    /** اسم العملية في سجل الأحداث. */
    val operation: String get() = "job:$id"
}

enum class JobOutcome { SUCCESS, SKIPPED, RETRY, FAILED, CANCELLED }

/** أداة تُمرَّر لجسم المهمة كي تُسجّل ما لا تحمله نتيجة WorkManager: سبب التخطي، الاستثناء المبتلَع، أو فشل فعلي أعيدت معه نتيجة success. */
class JobRun {
    internal var skipReason: String? = null
    internal var cause: Throwable? = null
    internal var forced: JobOutcome? = null
    internal var forcedCode: String? = null
    internal var forcedMessage: String? = null
    internal var note: String? = null

    /** لم يكن هناك عمل مستحق (لا جلسة، الميزة معطّلة، لا موعد، عملية أخرى جارية). */
    fun skip(reason: String) { skipReason = reason }

    /** يربط السبب بنتيجة retry/failure التي ستُحسب من نتيجة العامل. */
    fun fail(t: Throwable) { cause = t }

    /** فشل فعلي رغم أن العامل يعيد success (محاولة نسخ فشلت وسيُعاد جدولتها بآلية المهمة نفسها). بلا stack: البصمة من الرمز والرسالة. */
    fun failWith(code: String, message: String?) { forced = JobOutcome.FAILED; forcedCode = code; forcedMessage = message }

    /** فشل فعلي باستثناء مُلتقَط. */
    fun markFailed(t: Throwable) { forced = JobOutcome.FAILED; cause = t }

    /** معلومة موجزة تُحفظ مع الحدث (عدد ما عولج، أو سبب إعادة المحاولة). */
    fun note(text: String) { note = text }
}

object OpsJobs {
    const val CODE_SKIPPED = "SKIPPED"
    const val CODE_RETRY = "RETRY"
    const val CODE_FAILED = "JOB_FAILED"

    /**
     * ينفّذ [body] تحت معرّف ارتباط جديد (فتُربط طلبات الراوتر/السحابة تحته بالمهمة) ويسجّل حدثاً واحداً للنتيجة.
     * الاستثناء يُسجَّل ثم يُعاد رميه، والإلغاء يُسجَّل CANCELLED ثم يُعاد رميه؛ التسجيل لا يغيّر سلوك المهمة أبداً.
     * [now] و[sink] قابلان للحقن للاختبار.
     */
    suspend fun <T> track(
        job: OpsJob,
        attempt: Int,
        classify: (T) -> JobOutcome,
        now: () -> Long = System::currentTimeMillis,
        sink: (OpsEvent) -> Unit = OpsTelemetry::record,
        body: suspend JobRun.() -> T
    ): T {
        val corr = OpsCorrelation.newId()
        val started = now()
        val run = JobRun()
        val result = try {
            withContext(OpsCorrelation(corr, job.id)) { run.body() }
        } catch (e: CancellationException) {
            run.cause = e
            sink(toEvent(job, JobOutcome.CANCELLED, run, now() - started, attempt, corr, now()))
            throw e
        } catch (e: Throwable) {
            run.cause = e
            sink(toEvent(job, JobOutcome.FAILED, run, now() - started, attempt, corr, now()))
            throw e
        }
        val outcome = run.forced ?: if (run.skipReason != null) JobOutcome.SKIPPED else classify(result)
        sink(toEvent(job, outcome, run, now() - started, attempt, corr, now()))
        return result
    }

    /**
     * ترميز النتيجة في حدث. الفشل الفعلي وحده kind=ERROR (فيتحوّل إلى مشكلة ويُحتفظ به أطول)؛
     * إعادة المحاولة المؤقتة والتخطي والنجاح أحداث عادية، فلا تضخّم قائمة المشكلات.
     */
    fun toEvent(job: OpsJob, outcome: JobOutcome, run: JobRun, durationMs: Long, attempt: Int, correlationId: String, nowMs: Long): OpsEvent {
        val cause = run.cause
        val message = (cause?.let { it.message ?: it.javaClass.simpleName } ?: run.forcedMessage ?: run.skipReason ?: run.note)?.take(OpsLimits.MAX_MESSAGE_CHARS)
        val base = OpsEvent(
            timestampMs = nowMs, source = OpsSource.APP, kind = OpsKind.EVENT, severity = OpsSeverity.INFO, status = OpsStatus.SUCCESS,
            correlationId = correlationId, operation = job.operation, module = job.id, durationMs = durationMs, attempts = attempt + 1
        )
        return when (outcome) {
            JobOutcome.SUCCESS -> base.copy(responseBody = run.note)
            JobOutcome.SKIPPED -> base.copy(severity = OpsSeverity.DEBUG, status = OpsStatus.NONE, errorCode = CODE_SKIPPED, errorMessage = message)
            JobOutcome.RETRY -> base.copy(
                severity = OpsSeverity.WARN, status = OpsStatus.FAILED, errorCode = CODE_RETRY, errorMessage = message, stackTrace = cause?.stackTraceToString()
            )
            JobOutcome.FAILED -> base.copy(
                kind = OpsKind.ERROR, severity = OpsSeverity.ERROR, status = OpsStatus.FAILED,
                errorCode = run.forcedCode ?: cause?.javaClass?.simpleName ?: CODE_FAILED, errorMessage = message, stackTrace = cause?.stackTraceToString()
            )
            JobOutcome.CANCELLED -> base.copy(severity = OpsSeverity.WARN, status = OpsStatus.CANCELLED)
        }
    }

    fun outcomeOf(e: OpsEvent): JobOutcome = when {
        e.errorCode == CODE_SKIPPED -> JobOutcome.SKIPPED
        e.status == OpsStatus.SUCCESS -> JobOutcome.SUCCESS
        e.status == OpsStatus.CANCELLED -> JobOutcome.CANCELLED
        e.errorCode == CODE_RETRY && e.kind == OpsKind.EVENT -> JobOutcome.RETRY
        else -> JobOutcome.FAILED
    }
}

enum class JobHealth { NEVER_RAN, OK, RETRYING, FAILING, STALE }

data class JobStatus(
    val job: OpsJob,
    val health: JobHealth,
    val lastRunMs: Long?,
    val lastDurationMs: Long?,
    val lastSuccessMs: Long?,
    /** إخفاقات متتالية (فشل أو إعادة محاولة) منذ آخر نجاح، دون عدّ التخطي والإلغاء. */
    val consecutiveFailures: Int,
    val lastError: String?
) {
    /** يستحق انتباه المشغّل: فاشل، أو متوقف، أو يعيد المحاولة مراراً. */
    val needsAttention: Boolean get() = health == JobHealth.FAILING || health == JobHealth.STALE ||
        (health == JobHealth.RETRYING && consecutiveFailures >= JobBoard.RETRY_ATTENTION)
}

object JobBoard {
    const val RETRY_ATTENTION = 3
    /** المهمة الدورية تُعدّ متوقفة إن مرّ أكثر من هذا العدد من الدورات المتوقعة بلا أي تشغيل (حتى المتخطّى يُعدّ تشغيلاً). */
    const val STALE_FACTOR = 3

    /** [events] أحداث المهمة الواحدة، الأحدث أولاً. */
    fun summarize(job: OpsJob, events: List<OpsEvent>, nowMs: Long): JobStatus {
        if (events.isEmpty()) return JobStatus(job, JobHealth.NEVER_RAN, null, null, null, 0, null)
        val outcomes = events.map { it to OpsJobs.outcomeOf(it) }
        val last = events.first()
        val effective = outcomes.firstOrNull { it.second != JobOutcome.SKIPPED && it.second != JobOutcome.CANCELLED }

        var consecutive = 0
        for ((_, o) in outcomes) {
            when (o) {
                JobOutcome.RETRY, JobOutcome.FAILED -> consecutive++
                JobOutcome.SUCCESS -> break
                else -> Unit
            }
        }
        val base = when (effective?.second) {
            JobOutcome.RETRY -> JobHealth.RETRYING
            JobOutcome.FAILED -> JobHealth.FAILING
            else -> JobHealth.OK
        }
        val stale = job.expectedIntervalMs?.let { nowMs - last.timestampMs > it * STALE_FACTOR } == true
        val health = if (base == JobHealth.OK && stale) JobHealth.STALE else base
        val failing = health == JobHealth.RETRYING || health == JobHealth.FAILING
        return JobStatus(
            job = job, health = health, lastRunMs = last.timestampMs, lastDurationMs = last.durationMs,
            lastSuccessMs = outcomes.firstOrNull { it.second == JobOutcome.SUCCESS }?.first?.timestampMs,
            consecutiveFailures = consecutive,
            lastError = if (failing) effective?.first?.errorMessage else null
        )
    }
}
