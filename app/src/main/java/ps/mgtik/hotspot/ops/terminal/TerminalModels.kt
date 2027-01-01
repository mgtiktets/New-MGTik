package ps.mgtik.hotspot.ops.terminal

enum class EntryPhase { RUNNING, DONE, PARSE_ERROR, CANCELLED, SKIPPED, /** تحقق `@expect` فشل بعد أمر نجح؛ التفصيل في parseDetail. */ CHECK_FAILED }

/**
 * سطر في سجل الطرفية. [raw] في الذاكرة فقط (لإعادة التنفيذ)، و[display] هو النص بعد إخفاء الأسرار وهو الوحيد الذي يُعرض/يُنسخ.
 */
data class TerminalEntry(
    val id: Long,
    val raw: String,
    val display: String,
    val startedAtMs: Long,
    val safety: SafetyLevel = SafetyLevel.READ,
    val phase: EntryPhase = EntryPhase.RUNNING,
    val outcome: TerminalOutcome? = null,
    val parseError: ParseError? = null,
    val parseDetail: String = "",
    /** معرّف الارتباط الفعلي لهذا الأمر: يربطه بطلباته في Monitor. */
    val correlationId: String? = null
)

/**
 * أمر ينتظر التأكيد. [affected] = العدد المتوقع للعناصر المتأثرة (null = غير معروف أو لا أهداف متعددة)،
 * و[counting] = العدّ جارٍ الآن (قراءة `.id` من الراوتر).
 */
data class PendingConfirm(
    val lines: List<String>,
    val level: SafetyLevel,
    val reasons: Set<SafetyReason>,
    val affected: Int? = null,
    val counting: Boolean = false
)

/** تقدّم دفعة جارية: [done] من [total] أوامر انتهت. */
data class BatchProgress(val done: Int, val total: Int)

data class TerminalUiState(
    val input: String = "",
    val entries: List<TerminalEntry> = emptyList(),
    val running: Boolean = false,
    val pendingConfirm: PendingConfirm? = null,
    /** false (الافتراضي) = تتوقف الدفعة عند أول أمر غير ناجح؛ true = تكمل بقية الأوامر. */
    val continueOnError: Boolean = false,
    val progress: BatchProgress? = null
)

/** حالة شاشة السجل الدائم (بحث ومرشحات وترقيم). */
data class HistoryUi(
    val items: List<HistoryItem> = emptyList(),
    val query: String = "",
    val inOutput: Boolean = false,
    val onlyFailed: Boolean = false,
    val onlySuccess: Boolean = false,
    val todayOnly: Boolean = false,
    val limit: Int = HistoryUi.PAGE,
    val hasMore: Boolean = false,
    val loading: Boolean = false
) {
    companion object { const val PAGE = 50 }
}

/**
 * نص قابل للنسخ/المشاركة لسطر واحد: الأمر (منقّح الأسرار) ثم حالته ثم الخطأ الأصلي ثم الصفوف كما أعادها الراوتر.
 * ملاحظة: مخرجات print قد تحوي كلمات مرور مخزنة في الراوتر (مثل hotspot user)؛ النسخ فعل يطلبه المستخدم صراحة.
 */
fun entryTranscript(e: TerminalEntry): String = buildString {
    append("> ").append(e.display).append('\n')
    val o = e.outcome
    when {
        e.parseError != null -> append("# parse error: ").append(e.parseError.name).append(if (e.parseDetail.isNotEmpty()) " (${e.parseDetail})" else "").append('\n')
        o != null -> {
            append("# ").append(o.status.name).append(" · ").append(o.durationMs).append(" ms")
            o.transport?.let { append(" · ").append(it.name) }
            o.affected?.let { append(" · ").append(it).append(" item(s)") }
            append('\n')
            if (!o.isSuccess) append("# ").append(listOfNotNull(o.message, o.errorCode?.let { "[$it]" }).joinToString(" ")).append('\n')
            o.failures.forEach { append("# failed ").append(it.ref).append(": ").append(it.message).append('\n') }
            if (o.rows.isNotEmpty()) append(formatRowsAsText(o.rows)).append('\n')
        }
        else -> append("# ").append(e.phase.name).append('\n')
    }
}.trimEnd()

fun sessionTranscript(entries: List<TerminalEntry>): String = entries.joinToString("\n\n") { entryTranscript(it) }
