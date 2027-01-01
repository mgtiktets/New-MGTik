package ps.mgtik.hotspot.ops.timeline

import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.OpsStatus

/** الطبقة التي ينتمي إليها الحدث، بحسب بادئة العملية والمصدر (لا بالتخمين). */
enum class Layer { COMMAND, TRANSPORT, CLOUD, APP, SYSTEM }

fun layerOf(e: OpsEvent): Layer = when {
    e.operation.startsWith("terminal:") -> Layer.COMMAND
    e.operation.startsWith("api:") -> Layer.TRANSPORT
    e.operation.startsWith("cloud:") || e.source == OpsSource.CLOUD -> Layer.CLOUD
    e.source == OpsSource.ANDROID -> Layer.SYSTEM
    else -> Layer.APP
}

/**
 * سلسلة عملية: كل الأحداث التي تحمل **نفس معرّف الارتباط**. الربط بالمعرّف فقط، لا بقرب الوقت.
 * الأحداث مرتبة زمنياً تصاعدياً.
 */
data class Chain(val correlationId: String, val events: List<OpsEvent>) {
    val startMs: Long get() = events.first().timestampMs
    /** نهاية آخر حدث (بدايته + مدته إن وُجدت). */
    val endMs: Long get() = events.maxOf { it.timestampMs + (it.durationMs ?: 0L) }
    val durationMs: Long get() = endMs - startMs
    val layers: Set<Layer> get() = events.map(::layerOf).toSet()

    /** جذر السلسلة: حدث الأمر (طبقة أعلى) إن وُجد وإلا أول حدث. */
    val root: OpsEvent get() = events.firstOrNull { layerOf(it) == Layer.COMMAND } ?: events.first()

    /** أول فشل زمنياً: نقطة البدء لتتبع السبب. null إن لم يفشل شيء. */
    val firstFailure: OpsEvent? get() = events.firstOrNull { it.status == OpsStatus.FAILED || it.status == OpsStatus.TIMEOUT }

    val worstStatus: OpsStatus get() = events.maxByOrNull { statusRank(it.status) }!!.status
    val worstSeverity: OpsSeverity get() = events.maxByOrNull { it.severity.ordinal }!!.severity
    val hasFailure: Boolean get() = firstFailure != null

    private fun statusRank(s: OpsStatus) = when (s) { OpsStatus.FAILED -> 4; OpsStatus.TIMEOUT -> 4; OpsStatus.CANCELLED -> 3; OpsStatus.SUCCESS -> 2; OpsStatus.NONE -> 1 }
}

sealed interface TimelineItem {
    /** وقت الظهور في الخط الزمني (بداية الحدث/السلسلة). */
    val timestampMs: Long
    data class Single(val event: OpsEvent) : TimelineItem { override val timestampMs get() = event.timestampMs }
    data class ChainItem(val chain: Chain) : TimelineItem { override val timestampMs get() = chain.startMs }
}

object TimelineBuilder {

    /** يجمع الأحداث المشتركة بالمعرّف (2 فأكثر) في سلسلة، ويترك البقية مفردة. الناتج الأحدث أولاً. */
    fun build(events: List<OpsEvent>): List<TimelineItem> {
        val byCorr = LinkedHashMap<String, MutableList<OpsEvent>>()
        val singles = ArrayList<OpsEvent>()
        for (e in events) {
            val c = e.correlationId
            if (c == null) singles += e else byCorr.getOrPut(c) { ArrayList() } += e
        }
        val items = ArrayList<TimelineItem>()
        for ((c, list) in byCorr) {
            if (list.size >= 2) items += TimelineItem.ChainItem(Chain(c, list.sortedWith(compareBy({ it.timestampMs }, { it.id }))))
            else singles += list
        }
        singles.forEach { items += TimelineItem.Single(it) }
        return items.sortedByDescending { it.timestampMs }
    }

    fun chainOf(events: List<OpsEvent>, correlationId: String): Chain? =
        events.filter { it.correlationId == correlationId }.sortedWith(compareBy({ it.timestampMs }, { it.id })).takeIf { it.isNotEmpty() }?.let { Chain(correlationId, it) }
}

/**
 * سياق الانهيار: معرّفات الارتباط في آثار الأحداث التي سبقت الانهيار (من نص breadcrumbs المسجَّل مع الانهيار).
 * هذه معرّفات حقيقية لعمليات سُجّلت قبل الانهيار مباشرة؛ وجودها قرب الانهيار **ليس إثباتاً لسببيته**، والواجهة تقول ذلك.
 */
object CrashContext {
    private val CORR = Regex("""corr=([0-9A-Za-z-]{8,64})""")

    /** المعرّفات الفريدة بترتيب ظهورها، الأحدث آخراً، محدودة بآخر [max]. */
    fun correlationIds(breadcrumbText: String?, max: Int = 10): List<String> =
        breadcrumbText.orEmpty().let { t -> CORR.findAll(t).map { it.groupValues[1] }.toList() }.let { all ->
            val seen = LinkedHashSet<String>(); all.forEach { seen.add(it) }; seen.toList().takeLast(max)
        }
}
