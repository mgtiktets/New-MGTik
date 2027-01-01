package ps.mgtik.hotspot.ops.terminal

/** سطر من نتيجة طويلة مع رقمه (من 1) في النص الأصلي، ويبقى رقمه ثابتاً عند التصفية. */
data class IndexedLine(val number: Int, val text: String)

/** معالجة نصوص النتائج الطويلة (نقية): اقتطاع للحفظ، تقسيم، تصفية بحثية، وتجميع نص محدد للنسخ. */
object OutputText {
    const val MAX_PERSISTED_CHARS = 128_000

    /** يقتطع عند حد [maxChars] على حدود الأسطر (إن أمكن) ويُرجع (النص، هل اقتُطع). */
    fun clip(text: String, maxChars: Int = MAX_PERSISTED_CHARS): Pair<String, Boolean> {
        if (text.length <= maxChars) return text to false
        val nl = text.lastIndexOf('\n', maxChars)
        return text.substring(0, if (nl > maxChars / 2) nl else maxChars) to true
    }

    fun lines(text: String): List<IndexedLine> =
        if (text.isEmpty()) emptyList() else text.trimEnd('\n').split('\n').mapIndexed { i, t -> IndexedLine(i + 1, t.trimEnd('\r')) }

    /** أسطر تحوي [query] (بلا اعتبار لحالة الأحرف)؛ فارغ = كلها. */
    fun filter(lines: List<IndexedLine>, query: String): List<IndexedLine> {
        val q = query.trim()
        return if (q.isEmpty()) lines else lines.filter { it.text.contains(q, ignoreCase = true) }
    }

    /** نص الأسطر المحددة بأرقامها بترتيبها الأصلي. */
    fun join(lines: List<IndexedLine>, selected: Set<Int>): String =
        lines.filter { it.number in selected }.joinToString("\n") { it.text }

    /** أول [max] سطراً للمعاينة، مع عدد الأسطر الكلي. */
    fun preview(text: String, max: Int): Pair<String, Int> {
        val all = lines(text)
        return all.take(max).joinToString("\n") { it.text } to all.size
    }
}

enum class CopyMode { COMMAND, OUTPUT, COMMAND_AND_OUTPUT, ERRORS, FAILED_ITEMS }

/**
 * عرض موحَّد لنتيجة تنفيذ، سواء جاءت من جلسة Terminal الحية أو من السجل الدائم؛ تُبنى منه كل شاشات العرض والنسخ
 * كي لا يكون للنسخ منطقان مختلفان.
 */
data class ResultView(
    val command: String,
    val status: String,
    val startedAtMs: Long,
    val durationMs: Long?,
    val message: String?,
    val errorCode: String?,
    val transport: String?,
    val affected: Int?,
    val total: Int?,
    val failures: List<ItemFailure>,
    val output: String,
    val outputTruncated: Boolean,
    val correlationId: String?,
    /** غير READ: الأمر قد غيّر شيئاً في الراوتر فيُعرض ربط سجل الراوتر. */
    val changedRouter: Boolean
) {
    val isSuccess: Boolean get() = status == TerminalStatus.SUCCESS.name

    fun copyText(mode: CopyMode): String = when (mode) {
        CopyMode.COMMAND -> command
        CopyMode.OUTPUT -> output
        CopyMode.COMMAND_AND_OUTPUT -> buildString {
            append("> ").append(command).append('\n')
            append("# ").append(status).append(durationMs?.let { " · $it ms" }.orEmpty()).append(affected?.let { " · $it item(s)" }.orEmpty()).append('\n')
            if (!isSuccess) message?.let { append("# ").append(it).append('\n') }
            failures.forEach { append("# failed ").append(it.ref).append(": ").append(it.message).append('\n') }
            if (output.isNotEmpty()) append(output).append('\n')
        }.trimEnd()
        CopyMode.ERRORS -> buildList {
            if (!isSuccess) add(listOfNotNull(message, errorCode?.let { "[$it]" }).joinToString(" "))
            failures.forEach { add("${it.ref}: ${it.message}") }
        }.filter { it.isNotBlank() }.joinToString("\n")
        CopyMode.FAILED_ITEMS -> failures.joinToString("\n") { it.ref }
    }

    /** هل يوجد ما يُنسخ بهذا النمط؟ (تعطيل بنود القائمة الفارغة). */
    fun canCopy(mode: CopyMode): Boolean = copyText(mode).isNotBlank()

    companion object {
        fun of(e: TerminalEntry): ResultView {
            val o = e.outcome
            return ResultView(
                command = e.display, status = o?.status?.name ?: e.phase.name, startedAtMs = e.startedAtMs, durationMs = o?.durationMs,
                message = o?.message ?: if (e.phase == EntryPhase.CHECK_FAILED) e.parseDetail else e.parseError?.name?.let { n -> n + if (e.parseDetail.isNotEmpty()) " (${e.parseDetail})" else "" }, errorCode = o?.errorCode,
                transport = o?.transport?.name, affected = o?.affected, total = o?.total, failures = o?.failures.orEmpty(),
                output = o?.rows?.takeIf { it.isNotEmpty() }?.let { formatRowsAsText(it) }.orEmpty(), outputTruncated = false,
                correlationId = e.correlationId, changedRouter = e.safety != SafetyLevel.READ
            )
        }

        /** نتيجة آخر تشغيل لجدول (محفوظة داخل الجدول نفسه لا في سجل Terminal). */
        fun of(s: ScheduleItem): ResultView = ResultView(
            command = s.title, status = s.lastStatus ?: "—", startedAtMs = s.lastRunAtMs ?: s.createdAtMs, durationMs = null, message = s.lastMessage, errorCode = null,
            transport = null, affected = null, total = null, failures = emptyList(), output = s.lastOutput.orEmpty(), outputTruncated = false, correlationId = null, changedRouter = false
        )

        fun of(h: HistoryItem): ResultView = ResultView(
            command = h.command, status = h.status, startedAtMs = h.startedAtMs, durationMs = h.durationMs, message = h.message, errorCode = h.errorCode,
            transport = h.transport, affected = h.affected, total = h.total, failures = h.failures, output = h.output.orEmpty(), outputTruncated = h.outputTruncated,
            correlationId = h.correlationId,
            // الأمر مخزَّن منقّىً لكن يبقى قابلاً للتحليل؛ ما لا يُحلَّل يُعدّ مغيِّراً احتياطاً
            changedRouter = (RouterOsCommandParser.parse(h.command) as? ParseResult.Ok)?.let { CommandSafety.classify(it.command).level != SafetyLevel.READ } ?: true
        )
    }
}

/** تجميع السجل بأيام (محلية) للعرض؛ نقية: المنطقة الزمنية مُمرَّرة. المفتاح yyyy-MM-dd بترتيب الإدخال (الأحدث أولاً). */
object HistoryGrouping {
    fun byDay(items: List<HistoryItem>, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): List<Pair<String, List<HistoryItem>>> {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ENGLISH).apply { timeZone = zone }
        val out = LinkedHashMap<String, MutableList<HistoryItem>>()
        items.forEach { out.getOrPut(fmt.format(java.util.Date(it.startedAtMs))) { ArrayList() } += it }
        return out.map { it.key to it.value }
    }
}
