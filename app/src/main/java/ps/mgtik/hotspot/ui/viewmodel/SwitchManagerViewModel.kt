package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.local.entity.SwitchEventEntity
import ps.mgtik.hotspot.data.local.entity.SwitchPortDocHistoryEntity
import ps.mgtik.hotspot.data.switching.SwitchControl
import ps.mgtik.hotspot.data.switching.SwitchRepository
import ps.mgtik.hotspot.data.switching.SwitchSource
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import ps.mgtik.hotspot.domain.switching.AlertCode
import ps.mgtik.hotspot.domain.switching.PortDoc
import ps.mgtik.hotspot.domain.switching.SwitchAlert
import ps.mgtik.hotspot.domain.switching.SwitchAnalyzer
import ps.mgtik.hotspot.domain.switching.SwitchPort
import ps.mgtik.hotspot.domain.switching.SwitchSnapshot
import javax.inject.Inject

data class SwitchUiState(
    val snapshot: SwitchSnapshot? = null,
    /** حالات قائمة في القراءة الأخيرة؛ الأحداث في السجل المحفوظ. */
    val alerts: List<SwitchAlert> = emptyList(),
    val loading: Boolean = false,
    /** آخر قراءة فشلت: المعروض قديم. */
    val stale: Boolean = false,
    val error: String? = null,
    /** تعديل جارٍ على الراوتر: تُعطَّل الأزرار. */
    val busy: Boolean = false,
    val pending: PendingChange? = null,
    val result: ChangeResult? = null,
    val docSaving: Boolean = false,
    val docSaveError: String? = null
)

/** تعديل ينتظر التأكيد. check = null لتعديل الوصف أو أثناء الفحص. */
data class PendingChange(val port: SwitchPort, val kind: ChangeKind, val check: SwitchControl.Check? = null)

enum class ChangeKind { COMMENT, DISABLE, ENABLE }

data class ChangeResult(val port: String, val kind: ChangeKind, val outcome: SwitchControl.Outcome)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SwitchManagerViewModel @Inject constructor(
    private val source: SwitchSource,
    private val repository: SwitchRepository,
    private val router: IRouterStateManager,
    private val control: SwitchControl
) : ViewModel() {

    private val _state = MutableStateFlow(SwitchUiState())
    val state: StateFlow<SwitchUiState> = _state.asStateFlow()
    private val lock = Mutex()
    private var host: String? = null
    private val key = MutableStateFlow<String?>(null)

    val docs: StateFlow<Map<String, PortDoc>> = key.filterNotNull().flatMapLatest { repository.docs(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())
    val docHistory: StateFlow<List<SwitchPortDocHistoryEntity>> = key.filterNotNull().flatMapLatest { repository.docHistory(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
    val events: StateFlow<List<SwitchEventEntity>> = key.filterNotNull().flatMapLatest { repository.events(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        // التوثيق متاح فوراً ودون اتصال بآخر مفتاح معروف
        router.status.value.config.host.takeIf { it.isNotBlank() }?.let { key.value = repository.cachedKey(it) }
    }

    /** تُستدعى من الشاشة وهي ظاهرة فقط؛ الخروج منها يلغي الحلقة. */
    suspend fun monitorLoop() {
        while (true) {
            cycle(force = false)
            delay(15_000)
        }
    }

    fun refresh() { viewModelScope.launch { cycle(force = true) } }

    fun saveDoc(doc: PortDoc, onComplete: (Boolean) -> Unit = {}) {
        val current = key.value
        if (current == null || _state.value.docSaving) {
            if (current == null) _state.update { it.copy(docSaveError = "لا يوجد راوتر محدد لحفظ توثيق المنفذ") }
            onComplete(false)
            return
        }
        _state.update { it.copy(docSaving = true, docSaveError = null) }
        viewModelScope.launch {
            try {
                repository.save(current, doc, System.currentTimeMillis())
                _state.update { it.copy(docSaving = false, docSaveError = null) }
                onComplete(true)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                _state.update {
                    it.copy(docSaving = false, docSaveError = e.message ?: "تعذر حفظ توثيق المنفذ")
                }
                onComplete(false)
            }
        }
    }

    fun requestChange(port: SwitchPort, kind: ChangeKind) {
        if (_state.value.busy) return
        _state.update { it.copy(pending = PendingChange(port, kind), result = null) }
        if (kind != ChangeKind.DISABLE) return
        viewModelScope.launch {
            val checked = control.check(router.status.value.config, port)
            _state.update { s ->
                if (s.pending?.port?.name != port.name || s.pending.kind != kind) s
                else if (checked is AppResult.Success) s.copy(pending = s.pending.copy(check = checked.data))
                else s.copy(pending = null, result = ChangeResult(port.name, kind, SwitchControl.Outcome.Lost(false, (checked as? AppResult.Error)?.error?.message.orEmpty())))
            }
        }
    }

    fun cancelChange() { _state.update { it.copy(pending = null) } }

    fun dismissResult() { _state.update { it.copy(result = null) } }

    fun confirmChange(comment: String = "") {
        val pending = _state.value.pending ?: return
        if (_state.value.busy) return
        val routerKey = key.value ?: return
        val config = router.status.value.config
        _state.update { it.copy(pending = null, busy = true) }
        viewModelScope.launch {
            val port = pending.port
            val old = port.comment.orEmpty()
            val text = comment.trim()
            val outcome = lock.withLock {
                if (pending.kind == ChangeKind.COMMENT) control.setComment(config, port.name, old, text)
                else control.setDisabled(config, port.name, pending.kind == ChangeKind.DISABLE)
            }
            val change = if (pending.kind == ChangeKind.COMMENT) "«$old» → «$text»" else ""
            val status = when (outcome) {
                is SwitchControl.Outcome.Done -> if (outcome.guardLeft) "OK_GUARD_LEFT" else "OK"
                is SwitchControl.Outcome.Refused -> outcome.reason.name
                is SwitchControl.Outcome.Lost -> if (outcome.guarded) "LOST_GUARDED" else "LOST"
            }
            repository.logChange(
                routerKey, "CHANGE_${pending.kind.name}", port.name,
                listOf("MGTik (${config.username})", change, status).filter { it.isNotEmpty() }.joinToString(" · "),
                System.currentTimeMillis()
            )
            _state.update { it.copy(busy = false, result = ChangeResult(port.name, pending.kind, outcome)) }
            cycle(force = true)
        }
    }

    private suspend fun cycle(force: Boolean) = lock.withLock {
        val config = router.status.value.config
        if (config.host.isBlank()) return@withLock
        // راوتر آخر: لا تُقارن قراءته بقراءة سابقه
        if (host != config.host) {
            host = config.host
            _state.value = SwitchUiState()
            key.value = repository.cachedKey(config.host)
        }
        _state.update { it.copy(loading = true) }
        when (val result = source.read(config, force)) {
            is AppResult.Success -> {
                val now = System.currentTimeMillis()
                val snapshot = SwitchAnalyzer.analyze(result.data, now)
                val routerKey = repository.resolveKey(config.host, snapshot.serial)
                // راوتر آخر على العنوان نفسه
                val previous = _state.value.snapshot?.takeIf { key.value == routerKey }
                key.value = routerKey
                val fresh = SwitchAnalyzer.alerts(snapshot, previous, repository.knownMacs(routerKey))
                val (changes, conditions) = fresh.partition { it.code in EVENT_CODES }
                repository.record(routerKey, snapshot.macs, changes + conditions.filter { it.code == AlertCode.LOOP_PROTECT_TRIGGERED }, now)
                // تبقى حالة التعديل الجارية كما هي عبر القراءات الدورية
                _state.update { SwitchUiState(snapshot, conditions + changes, busy = it.busy, pending = it.pending, result = it.result) }
            }
            is AppResult.Error -> _state.update { it.copy(loading = false, stale = true, error = result.error.message) }
            AppResult.Loading -> _state.update { it.copy(loading = false) }
        }
    }

    private companion object {
        val EVENT_CODES = setOf(
            AlertCode.LINK_FLAPPING, AlertCode.SPEED_DROPPED, AlertCode.ERRORS_RISING, AlertCode.MAC_MOVED,
            AlertCode.MAC_NEW, AlertCode.ROOT_CHANGED, AlertCode.TOPOLOGY_CHANGED
        )
    }
}
