package ps.mgtik.hotspot.domain.cleanup

/**
 * نتيجة عنصر واحد بعد محاولة الحذف. DELETED وحدها تعني نجاحاً، ولا تُسجَّل إلا بعد تحقق بقراءة ثانية من الراوتر.
 * UNVERIFIED = لا نعرف الحالة (انقطاع بعد إرسال الأمر أو بقاء الصف بعده): لا تُحتسب نجاحاً ولا تُخفى.
 */
enum class OutcomeKind {
    DELETED, ALREADY_GONE, SKIPPED_CHANGED, SKIPPED_LIVE, SKIPPED_PROTECTED, FAILED, UNVERIFIED, NOT_ATTEMPTED
}

data class ItemOutcome(val kind: OutcomeKind, val detail: String = "")

/** نتيجة دفعة: [outcomes] مفتاحها [CleanupItem.key] وتغطي كل عناصر الدفعة؛ [connectionLost] = توقف الاتصال أثناءها. */
data class BatchResult(val outcomes: Map<String, ItemOutcome>, val connectionLost: Boolean = false)

/** عقد الحذف لنوع واحد على الراوتر. التنفيذ (طبقة البيانات) هو الذي يعرف الأوامر؛ المنفّذ لا يعرف شيئاً عن RouterOS. */
interface CleanupBackend {
    suspend fun deleteBatch(target: CleanupTarget, items: List<CleanupItem>): BatchResult
}

enum class StopReason { USER_REQUESTED, CONNECTION_LOST, REPEATED_FAILURES }

data class CleanupReport(
    val target: CleanupTarget,
    val results: List<Pair<CleanupItem, ItemOutcome>>,
    val startedAtMillis: Long,
    val finishedAtMillis: Long,
    val stopReason: StopReason?
) {
    val selected: Int get() = results.size
    private fun count(vararg k: OutcomeKind) = results.count { it.second.kind in k }
    val deleted: Int get() = count(OutcomeKind.DELETED)
    val failed: Int get() = count(OutcomeKind.FAILED, OutcomeKind.UNVERIFIED)
    val skipped: Int get() = count(OutcomeKind.ALREADY_GONE, OutcomeKind.SKIPPED_CHANGED, OutcomeKind.SKIPPED_LIVE, OutcomeKind.SKIPPED_PROTECTED)
    val notAttempted: Int get() = count(OutcomeKind.NOT_ATTEMPTED)

    /** نسبة المحذوف فعلاً (والمتحقق منه) من المحدد للحذف؛ null إن لم يُحدَّد شيء. */
    val successRate: Float? get() = if (selected == 0) null else deleted.toFloat() / selected
}

/**
 * منفّذ الحذف على دفعات: نقي ويُختبر بباكند وهمي. يضمن:
 * - لا يُرسل عنصر محمي للباكند أبداً.
 * - الخطأ الجزئي لا يوقف بقية العناصر؛ يتوقف فقط عند طلب المستخدم، أو دفعتين متتاليتين «سيئتين»
 *   (انقطاع اتصال، أو فشل كل عناصر الدفعة) تجنباً لقصف الراوتر بأمر غير مدعوم، فيُوسَم الباقي NOT_ATTEMPTED صراحة.
 */
class CleanupRunner(
    private val backend: CleanupBackend,
    private val batchSize: Int = DEFAULT_BATCH,
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    suspend fun run(
        target: CleanupTarget,
        selected: List<CleanupItem>,
        shouldStop: () -> Boolean = { false },
        onBatch: suspend (index: Int, batch: List<Pair<CleanupItem, ItemOutcome>>, done: Int, total: Int) -> Unit = { _, _, _, _ -> }
    ): CleanupReport {
        val started = clock()
        val results = mutableListOf<Pair<CleanupItem, ItemOutcome>>()
        val sendable = ArrayList<CleanupItem>()
        selected.distinctBy { it.key }.forEach { item ->
            if (item.target != target) results += item to ItemOutcome(OutcomeKind.SKIPPED_PROTECTED, "wrong target")
            else if (item.isProtected) results += item to ItemOutcome(OutcomeKind.SKIPPED_PROTECTED, item.protectedReason?.name.orEmpty())
            else sendable += item
        }
        var stop: StopReason? = null
        var consecutiveBad = 0
        var index = 0
        var cursor = 0
        while (cursor < sendable.size) {
            if (stop == null && shouldStop()) stop = StopReason.USER_REQUESTED
            if (stop != null) break
            val batch = sendable.subList(cursor, minOf(cursor + batchSize.coerceAtLeast(1), sendable.size)).toList()
            cursor += batch.size
            val res = backend.deleteBatch(target, batch)
            val pairs = batch.map { it to (res.outcomes[it.key] ?: ItemOutcome(OutcomeKind.UNVERIFIED, "no outcome returned")) }
            results += pairs
            onBatch(index++, pairs, results.size, selected.distinctBy { it.key }.size)
            val allFailed = pairs.isNotEmpty() && pairs.all { it.second.kind == OutcomeKind.FAILED }
            consecutiveBad = if (res.connectionLost || allFailed) consecutiveBad + 1 else 0
            if (consecutiveBad >= MAX_BAD_BATCHES) stop = if (res.connectionLost) StopReason.CONNECTION_LOST else StopReason.REPEATED_FAILURES
        }
        for (i in cursor until sendable.size) results += sendable[i] to ItemOutcome(OutcomeKind.NOT_ATTEMPTED)
        return CleanupReport(target, results, started, clock(), stop)
    }

    companion object {
        const val DEFAULT_BATCH = 50
        const val MAX_BAD_BATCHES = 2
    }
}

/** تحقق التنفيذ: لا حذف دون معاينة سابقة وعدد مؤكَّد مطابق للمحدد. */
object CleanupGuard {
    fun canExecute(preview: CleanupPreview?, selected: List<CleanupItem>, confirmedCount: Int?): Boolean =
        preview != null &&
            selected.isNotEmpty() &&
            selected.none { it.isProtected } &&
            confirmedCount == selected.size &&
            selected.all { it.target == preview.target }
}
