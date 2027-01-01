package ps.mgtik.hotspot.domain.generation

/** حالة عنصر في نتيجة التوليد. SKIPPED = موجود مسبقاً على الراوتر فلم يُنشأ ولم يُستبدل. */
enum class ItemStatus { CREATED, FAILED, SKIPPED, NOT_ATTEMPTED }

/** سبب الفشل بالتصنيف الذي يحدد الإجراء المقترح: مؤقت يُعاد، تعارض يحتاج اسماً آخر، بيانات خاطئة تحتاج تصحيح الإعدادات. */
enum class FailureKind { NONE, TRANSIENT, CONFLICT, INVALID_DATA, UNKNOWN }

data class ResultItem(
    val index: Int, val username: String, val password: String,
    val status: ItemStatus, val kind: FailureKind, val reason: String?
)

data class ResultSummary(val created: Int, val failed: Int, val skipped: Int, val notAttempted: Int) {
    val total: Int get() = created + failed + skipped + notAttempted
    /** عناصر لم تُنشأ ولا يمكن اعتبارها منتهية. */
    val unresolved: Int get() = failed + notAttempted
}

enum class ResultFilter { ALL, CREATED, FAILED, SKIPPED, NOT_ATTEMPTED }

/** نتيجة دمج إعادة المحاولة بأسماء نصية (بلا اعتماد على طبقة البيانات). */
data class MergedOutcome(val added: List<String>, val failures: List<Pair<String, String>>, val notAttempted: List<String>)

/**
 * منطق نتائج التوليد (نقي): بناء العناصر من نتيجة الراوتر الفعلية، تصنيف الأسباب، تحديد ما يُعاد، ودمج إعادة المحاولة
 * دون فقد الناجح. لا يخمّن: ما لا يُعرف سببه يُصنَّف UNKNOWN ويُعرض بنص الراوتر.
 */
object GenerationResults {

    private val CONFLICT = Regex("already (exists?|have such)", RegexOption.IGNORE_CASE)
    private val TRANSIENT = Regex(
        "time(d)? ?out|connection|connect |offline|not connected|reset|unreachable|broken pipe|eof|closed|refused|socket|temporar|try again|not sent",
        RegexOption.IGNORE_CASE
    )
    private val INVALID = Regex("invalid|does not match|no such|out of range|not allowed|unknown|wrong|bad value|failure:", RegexOption.IGNORE_CASE)

    fun classify(reason: String?): FailureKind {
        val r = reason?.trim().orEmpty()
        return when {
            r.isEmpty() -> FailureKind.UNKNOWN
            CONFLICT.containsMatchIn(r) -> FailureKind.CONFLICT
            TRANSIENT.containsMatchIn(r) -> FailureKind.TRANSIENT
            INVALID.containsMatchIn(r) -> FailureKind.INVALID_DATA
            else -> FailureKind.UNKNOWN
        }
    }

    fun build(
        credentials: List<GeneratedCredential>, added: List<String>, failures: List<Pair<String, String>>, notAttempted: List<String>
    ): List<ResultItem> {
        val addedSet = added.map { it.lowercase() }.toSet()
        val failed = failures.associate { it.first.lowercase() to it.second }
        val pending = notAttempted.map { it.lowercase() }.toSet()
        return credentials.mapIndexed { i, c ->
            val key = c.username.lowercase()
            when {
                key in addedSet -> ResultItem(i, c.username, c.password, ItemStatus.CREATED, FailureKind.NONE, null)
                key in failed -> {
                    val reason = failed.getValue(key); val kind = classify(reason)
                    ResultItem(i, c.username, c.password, if (kind == FailureKind.CONFLICT) ItemStatus.SKIPPED else ItemStatus.FAILED, kind, reason)
                }
                key in pending -> ResultItem(i, c.username, c.password, ItemStatus.NOT_ATTEMPTED, FailureKind.NONE, null)
                else -> ResultItem(i, c.username, c.password, ItemStatus.NOT_ATTEMPTED, FailureKind.NONE, null)
            }
        }
    }

    fun summarize(items: List<ResultItem>) = ResultSummary(
        created = items.count { it.status == ItemStatus.CREATED }, failed = items.count { it.status == ItemStatus.FAILED },
        skipped = items.count { it.status == ItemStatus.SKIPPED }, notAttempted = items.count { it.status == ItemStatus.NOT_ATTEMPTED }
    )

    /** بحث فوري (غير حساس للحالة) في الاسم وكلمة المرور والسبب؛ استعلام فارغ = بلا تصفية. */
    fun search(items: List<ResultItem>, query: String): List<ResultItem> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return items
        return items.filter { it.username.lowercase().contains(q) || it.password.lowercase().contains(q) || it.reason?.lowercase()?.contains(q) == true }
    }

    enum class RunState { COMPLETE, PARTIAL, CANCELLED, FAILED }

    /** حالة العملية ككل (منفصلة عن نجاح كل بطاقة): الإيقاف بطلب المستخدم أولاً، ثم لا ناجح إطلاقاً = فشل، ثم اكتمال كامل أو جزئي. */
    fun runState(s: ResultSummary, cancelled: Boolean): RunState = when {
        cancelled -> RunState.CANCELLED
        s.total > 0 && s.created == 0 -> RunState.FAILED
        s.failed + s.skipped + s.notAttempted == 0 -> RunState.COMPLETE
        else -> RunState.PARTIAL
    }

    /** مدة بصيغة mm:ss (أو h:mm:ss من ساعة فأكثر). */
    fun formatDuration(ms: Long): String {
        val t = (ms.coerceAtLeast(0) / 1000)
        val h = t / 3600; val m = (t % 3600) / 60; val sec = t % 60
        return if (h > 0) "%d:%02d:%02d".format(java.util.Locale.ENGLISH, h, m, sec) else "%02d:%02d".format(java.util.Locale.ENGLISH, m, sec)
    }

    fun filter(items: List<ResultItem>, f: ResultFilter): List<ResultItem> = when (f) {
        ResultFilter.ALL -> items
        ResultFilter.CREATED -> items.filter { it.status == ItemStatus.CREATED }
        ResultFilter.FAILED -> items.filter { it.status == ItemStatus.FAILED }
        ResultFilter.SKIPPED -> items.filter { it.status == ItemStatus.SKIPPED }
        ResultFilter.NOT_ATTEMPTED -> items.filter { it.status == ItemStatus.NOT_ATTEMPTED }
    }

    /**
     * ما تفيد إعادة محاولته كما هو: لم يُجرَّب، أو فشل بسبب مؤقت/مجهول. التعارض (اسم موجود) والبيانات الخاطئة
     * لا تُعاد آلياً لأن النتيجة ستتكرر؛ تحتاج تغيير الاسم أو تصحيح الإعدادات.
     */
    fun retryable(items: List<ResultItem>): List<ResultItem> = items.filter {
        it.status == ItemStatus.NOT_ATTEMPTED || (it.status == ItemStatus.FAILED && (it.kind == FailureKind.TRANSIENT || it.kind == FailureKind.UNKNOWN))
    }

    /** يدمج نتيجة إعادة محاولة [retried] في [prev]: الناجح السابق يبقى، وما أُعيد يُستبدل بنتيجته الجديدة. */
    fun merge(prev: MergedOutcome, retried: Collection<String>, now: MergedOutcome): MergedOutcome {
        val r = retried.map { it.lowercase() }.toSet()
        return MergedOutcome(
            added = prev.added + now.added,
            failures = prev.failures.filter { it.first.lowercase() !in r } + now.failures,
            notAttempted = prev.notAttempted.filter { it.lowercase() !in r } + now.notAttempted
        )
    }
}

enum class ExportColumn(val header: String) { USERNAME("username"), PASSWORD("password"), STATUS("status"), REASON("reason"), PROFILE("profile") }
enum class ExportScope { ALL, CREATED, FAILED, SELECTED }

/** تصدير النتائج (نقي): اختيار النطاق، وCSV/TXT بالأعمدة التي يحددها المستخدم. */
object GenerationExport {
    const val BOM = "﻿"

    fun select(items: List<ResultItem>, scope: ExportScope, selected: Set<String>): List<ResultItem> = when (scope) {
        ExportScope.ALL -> items
        ExportScope.CREATED -> items.filter { it.status == ItemStatus.CREATED }
        ExportScope.FAILED -> items.filter { it.status != ItemStatus.CREATED }
        ExportScope.SELECTED -> items.filter { it.username in selected }
    }

    private fun cell(c: ExportColumn, i: ResultItem, profile: String, status: (ResultItem) -> String) = when (c) {
        ExportColumn.USERNAME -> i.username; ExportColumn.PASSWORD -> i.password; ExportColumn.STATUS -> status(i)
        ExportColumn.REASON -> i.reason.orEmpty(); ExportColumn.PROFILE -> profile
    }

    private fun csvField(v: String) = if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + v.replace("\"", "\"\"") + "\"" else v

    /** CSV بترميز UTF-8 مع BOM (يفتحه Excel بالعربية صحيحاً) وأسطر CRLF؛ الرأس بأسماء ثابتة بالإنجليزية. */
    fun csv(items: List<ResultItem>, columns: List<ExportColumn>, profile: String, status: (ResultItem) -> String): String {
        val cols = columns.ifEmpty { listOf(ExportColumn.USERNAME, ExportColumn.PASSWORD) }
        return BOM + (listOf(cols.joinToString(",") { it.header }) +
            items.map { i -> cols.joinToString(",") { csvField(cell(it, i, profile, status)) } }).joinToString("\r\n") + "\r\n"
    }

    /** TXT بفاصل Tab ورأس أعمدة؛ الفراغات الداخلية في القيم تُستبدل كي لا تنكسر الأعمدة. */
    fun txt(items: List<ResultItem>, columns: List<ExportColumn>, profile: String, status: (ResultItem) -> String): String {
        val cols = columns.ifEmpty { listOf(ExportColumn.USERNAME, ExportColumn.PASSWORD) }
        fun clean(v: String) = v.replace('\t', ' ').replace('\r', ' ').replace('\n', ' ')
        return (listOf(cols.joinToString("\t") { it.header }) + items.map { i -> cols.joinToString("\t") { clean(cell(it, i, profile, status)) } })
            .joinToString("\n") + "\n"
    }

    // ───────── إضافات 3-أ: مصدر واحد للمعاينة والملف، اسم الملف، ترتيب الأعمدة ─────────

    /**
     * المحتوى النهائي (TXT أو CSV) بالأعمدة المرتبة كما هي. المعاينة والحفظ والمشاركة كلها تستعمل ناتج هذه الدالة نفسه،
     * فلا يمكن أن تختلف المعاينة عن الملف.
     */
    fun content(items: List<ResultItem>, columns: List<ExportColumn>, csv: Boolean, profile: String, status: (ResultItem) -> String): String =
        if (csv) csv(items, columns, profile, status) else txt(items, columns, profile, status)

    data class Preview(val text: String, val truncated: Boolean)

    /** أول [maxLines] سطر من [content] حرفياً (بلا BOM)؛ [truncated] إن وُجد المزيد. */
    fun preview(content: String, maxLines: Int = 8): Preview {
        val lines = content.removePrefix(BOM).trimEnd('\r', '\n').split("\r\n", "\n")
        return Preview(lines.take(maxLines).joinToString("\n"), lines.size > maxLines)
    }

    private val ILLEGAL_NAME_CHARS = Regex("[\\\\/:*?\"<>|\\u0000-\\u001F]")

    /** اسم ملف آمن بامتداد الصيغة: يحذف المحارف غير الصالحة، ويقصّ الطول، ويعود لـ[fallback] إن فرغ. */
    fun fileName(input: String, csv: Boolean, fallback: String): String {
        val ext = if (csv) "csv" else "txt"
        var base = input.trim().replace(ILLEGAL_NAME_CHARS, "_").trim('.', ' ', '_')
        base = base.removeSuffix(".$ext").removeSuffix(".${ext.uppercase()}").trim('.', ' ')
        if (base.isEmpty()) base = fallback
        return base.take(80) + "." + ext
    }

    /** تبديل عمود: الإضافة تُلحق في النهاية، والحذف مرفوض إن كان آخر عمود. */
    fun toggleColumn(columns: List<ExportColumn>, c: ExportColumn): List<ExportColumn> = when {
        c in columns -> if (columns.size > 1) columns - c else columns
        else -> columns + c
    }

    /** تحريك عمود موضعاً واحداً (delta = -1 للأعلى/الأول، +1 للأسفل)؛ خارج الحدود لا يغيّر شيئاً. */
    fun moveColumn(columns: List<ExportColumn>, c: ExportColumn, delta: Int): List<ExportColumn> {
        val i = columns.indexOf(c); val j = i + delta
        if (i < 0 || j !in columns.indices) return columns
        return columns.toMutableList().also { it[i] = it[j]; it[j] = c }
    }
}
