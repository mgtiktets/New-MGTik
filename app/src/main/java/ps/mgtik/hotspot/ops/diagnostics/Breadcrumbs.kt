package ps.mgtik.hotspot.ops.core

/** أثر خفيف لحدث حديث: حقول آمنة فقط (لا أجسام ولا رسائل) لأنه يُكتب في ملف الانهيار بدون تنقية كاملة. */
data class Breadcrumb(
    val timestampMs: Long, val source: OpsSource, val kind: OpsKind, val severity: OpsSeverity, val status: OpsStatus,
    val operation: String, val errorCode: String?, val correlationId: String?, val durationMs: Long?
)

/**
 * حلقة في الذاكرة لآخر الأحداث، يملؤها [OpsRecorder] عند التسجيل (قبل الكتابة للقاعدة)، فتشمل ما لم يُكتب بعد عند الانهيار.
 * القفل قصير جداً (إضافة عنصر) ولا يحجب على I/O.
 */
object OpsBreadcrumbs {
    private const val CAPACITY = 50
    private val ring = ArrayDeque<Breadcrumb>(CAPACITY)

    fun add(e: OpsEvent) {
        val b = Breadcrumb(e.timestampMs, e.source, e.kind, e.severity, e.status, e.operation.take(OpsLimits.MAX_SHORT_CHARS), e.errorCode?.take(64), e.correlationId, e.durationMs)
        synchronized(ring) { if (ring.size >= CAPACITY) ring.removeFirst(); ring.addLast(b) }
    }

    fun snapshot(max: Int = CAPACITY): List<Breadcrumb> = synchronized(ring) { ring.toList().takeLast(max) }
    fun clear() = synchronized(ring) { ring.clear() }
}

/** سياق التشغيل الحالي (للإرفاق بالانهيار): الشاشة الحالية فقط، بقيمة volatile يقرؤها معالج الانهيار دون أقفال. */
object OpsContext {
    @Volatile var screen: String? = null
}
