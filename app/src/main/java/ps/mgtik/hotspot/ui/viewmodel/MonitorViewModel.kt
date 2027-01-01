package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import ps.mgtik.hotspot.ops.core.OpsEvent
import ps.mgtik.hotspot.ops.core.OpsLink
import ps.mgtik.hotspot.ops.core.OpsNavigator
import ps.mgtik.hotspot.ops.core.OpsSource
import ps.mgtik.hotspot.ops.core.targetsMonitor
import ps.mgtik.hotspot.ops.timeline.Chain
import ps.mgtik.hotspot.ops.timeline.TimelineBuilder
import ps.mgtik.hotspot.ops.timeline.TimelineItem
import kotlinx.coroutines.launch
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.core.OpsStatus
import ps.mgtik.hotspot.ops.data.OpsEventDao
import ps.mgtik.hotspot.ops.data.RoomIssueStore
import ps.mgtik.hotspot.ops.data.toModel
import ps.mgtik.hotspot.ops.monitor.PendingCall
import ps.mgtik.hotspot.ops.monitor.RouterOpsObserver
import javax.inject.Inject

/** الطبقة = بادئة اسم العملية: api: نقل الراوتر، terminal: أمر المستخدم، cloud: Firestore. */
enum class MonitorLayer(val prefix: String?) { ALL(null), ROUTER_API("api:"), TERMINAL("terminal:"), CLOUD("cloud:") }
enum class MonitorWindow(val ms: Long) { HOUR(3_600_000L), DAY(24L * 3_600_000), WEEK(7L * 24 * 3_600_000) }
/** الترتيب مطابق لمعامل kind في استعلام السجل: الكل، ما غيّر الراوتر، القراءة. */
enum class OpKindFilter { ALL, CHANGES, READS }
enum class MinDuration(val ms: Long?) { ANY(null), S1(1_000), S3(3_000), S10(10_000) }

data class MonitorFilters(
    val layer: MonitorLayer = MonitorLayer.ALL,
    val failuresOnly: Boolean = false,
    val minDuration: MinDuration = MinDuration.ANY,
    val window: MonitorWindow = MonitorWindow.DAY,
    val query: String = "",
    val kind: OpKindFilter = OpKindFilter.ALL
)

enum class MonitorMode { LOG, TIMELINE }
enum class TlSeverity(val min: OpsSeverity) { ALL(OpsSeverity.DEBUG), WARN(OpsSeverity.WARN), ERROR(OpsSeverity.ERROR), CRITICAL(OpsSeverity.CRITICAL) }
enum class TlSource(val sources: List<OpsSource>) { ALL(OpsSource.entries), ROUTER(listOf(OpsSource.ROUTEROS)), CLOUD(listOf(OpsSource.CLOUD)), SYSTEM(listOf(OpsSource.ANDROID)), APP(listOf(OpsSource.APP)) }

/** أقرب مرشح خطورة في الخط الزمني لحدٍّ أدنى معيّن (من روابط «الآن»). */
internal fun tlSeverityFor(s: OpsSeverity): TlSeverity = when {
    s >= OpsSeverity.CRITICAL -> TlSeverity.CRITICAL
    s >= OpsSeverity.ERROR -> TlSeverity.ERROR
    s >= OpsSeverity.WARN -> TlSeverity.WARN
    else -> TlSeverity.ALL
}

internal fun tlSourceFor(s: OpsSource?): TlSource = when (s) {
    null -> TlSource.ALL
    OpsSource.ROUTEROS -> TlSource.ROUTER
    OpsSource.CLOUD -> TlSource.CLOUD
    OpsSource.ANDROID -> TlSource.SYSTEM
    OpsSource.APP -> TlSource.APP
}

data class TimelineFilters(
    val severity: TlSeverity = TlSeverity.WARN,
    val source: TlSource = TlSource.ALL,
    val window: MonitorWindow = MonitorWindow.DAY,
    val query: String = "",
    /** البحث داخل أجسام الطلب/الاستجابة أيضاً (أبطأ؛ بمفتاح صريح). */
    val inBodies: Boolean = false
)

data class RequestDetail(val event: OpsEvent, val related: List<OpsEvent>)

@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
@HiltViewModel
class MonitorViewModel @Inject constructor(
    private val dao: OpsEventDao,
    observer: RouterOpsObserver,
    private val navigator: OpsNavigator
) : ViewModel() {

    private val _mode = MutableStateFlow(MonitorMode.LOG)
    val mode: StateFlow<MonitorMode> = _mode

    private val _tl = MutableStateFlow(TimelineFilters())
    val timelineFilters: StateFlow<TimelineFilters> = _tl

    /** السلسلة المفتوحة (معرّف الارتباط) في الخط الزمني. */
    private val _chainId = MutableStateFlow<String?>(null)
    val chainId: StateFlow<String?> = _chainId

    val timeline: StateFlow<List<TimelineItem>> = _tl.debounce(200).flatMapLatest { f ->
        val q = f.query.trim().takeIf { it.isNotEmpty() }
        dao.observeTimeline(
            since = System.currentTimeMillis() - f.window.ms, minSeverity = f.severity.min.ordinal, sources = f.source.sources.map { it.name },
            q = RoomIssueStore.escapeLike(q), qExact = q, qBodies = if (f.inBodies) RoomIssueStore.escapeLike(q) else null, limit = TIMELINE_LIMIT
        ).map { list -> TimelineBuilder.build(list.map { it.toModel() }) }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** كل أحداث السلسلة المفتوحة (بالمعرّف، من القاعدة مباشرة وليس من نتيجة مفلترة). */
    val chain: StateFlow<Chain?> = _chainId.flatMapLatest { id ->
        kotlinx.coroutines.flow.flow {
            if (id == null) emit(null) else emit(TimelineBuilder.chainOf(dao.byCorrelation(id, CHAIN_LIMIT).map { it.toModel() }, id))
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun setMode(m: MonitorMode) { _mode.value = m; if (m == MonitorMode.LOG) _chainId.value = null }
    fun updateTimeline(block: (TimelineFilters) -> TimelineFilters) = _tl.update(block)
    fun openChain(id: String?) { _chainId.value = id; if (id != null) { _mode.value = MonitorMode.TIMELINE; _selected.value = null } }
    fun openIssue(fingerprint: String) = navigator.open(OpsLink.Issue(fingerprint))
    /** الأمر ونتيجته محفوظان في سجل Terminal (الحدث هنا وصفي فقط)؛ يفتحهما بمعرّف الارتباط. */
    fun openTerminal(correlationId: String) = navigator.open(OpsLink.TerminalEntry(correlationId))

    private val _filters = MutableStateFlow(MonitorFilters())
    val filters: StateFlow<MonitorFilters> = _filters

    private val _selected = MutableStateFlow<Long?>(null)
    val selected: StateFlow<Long?> = _selected

    val pending: StateFlow<List<PendingCall>> = observer.pending

    val requests: StateFlow<List<OpsEvent>> = _filters.debounce(200).flatMapLatest { f ->
        val q = f.query.trim().takeIf { it.isNotEmpty() }
        dao.observeRequests(
            since = System.currentTimeMillis() - f.window.ms,
            minSeverity = OpsSeverity.DEBUG.ordinal,
            statuses = (if (f.failuresOnly) listOf(OpsStatus.FAILED, OpsStatus.TIMEOUT) else OpsStatus.entries).map { it.name },
            opPrefix = f.layer.prefix, minDuration = f.minDuration.ms, q = RoomIssueStore.escapeLike(q), qExact = q, limit = LIMIT, kind = f.kind.ordinal
        ).map { list -> list.map { it.toModel() } }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val detail: StateFlow<RequestDetail?> = _selected.flatMapLatest { id ->
        kotlinx.coroutines.flow.flow {
            if (id == null) { emit(null); return@flow }
            val e = dao.byId(id)?.toModel()
            emit(e?.let { ev -> RequestDetail(ev, ev.correlationId?.let { dao.byCorrelation(it, RELATED_LIMIT).map { r -> r.toModel() } }.orEmpty()) })
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    fun update(block: (MonitorFilters) -> MonitorFilters) = _filters.update(block)
    fun select(id: Long?) { _selected.value = id }

    init {
        // التقاط وجهات الربط (حتى لو وُضعت قبل إنشاء هذا القسم) ثم استهلاكها
        viewModelScope.launch {
            navigator.pending.collect { link ->
                if (link == null || !link.targetsMonitor()) return@collect
                when (link) {
                    is OpsLink.Chain -> { _mode.value = MonitorMode.TIMELINE; _selected.value = null; _chainId.value = link.correlationId }
                    is OpsLink.Event -> { _mode.value = MonitorMode.LOG; _chainId.value = null; _selected.value = link.id }
                    is OpsLink.Feed -> {
                        _chainId.value = null; _selected.value = null; _mode.value = MonitorMode.TIMELINE
                        _tl.update { it.copy(severity = tlSeverityFor(link.minSeverity), source = tlSourceFor(link.source), window = MonitorWindow.DAY, query = link.query.orEmpty()) }
                    }
                    is OpsLink.Requests -> {
                        _chainId.value = null; _selected.value = null; _mode.value = MonitorMode.LOG
                        _filters.update {
                            it.copy(layer = MonitorLayer.ALL, failuresOnly = link.failuresOnly, window = MonitorWindow.DAY, query = "", kind = OpKindFilter.ALL,
                                minDuration = MinDuration.entries.firstOrNull { d -> d.ms == link.minDurationMs } ?: MinDuration.ANY)
                        }
                    }
                    else -> Unit
                }
                navigator.consume(link)
            }
        }
    }

    private companion object { const val LIMIT = 300; const val RELATED_LIMIT = 100; const val TIMELINE_LIMIT = 500; const val CHAIN_LIMIT = 200 }
}
