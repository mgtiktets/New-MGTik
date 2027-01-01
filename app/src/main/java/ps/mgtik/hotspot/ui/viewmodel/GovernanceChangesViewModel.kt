package ps.mgtik.hotspot.ui.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.core.network.RouterConnectionType
import ps.mgtik.hotspot.data.governance.ChangeCodec
import ps.mgtik.hotspot.data.governance.ChangeDao
import ps.mgtik.hotspot.data.governance.ChangeEntity
import ps.mgtik.hotspot.data.governance.SnapshotRepository
import ps.mgtik.hotspot.domain.governance.change.ChangeKind
import ps.mgtik.hotspot.domain.governance.change.ChangeRequest
import ps.mgtik.hotspot.domain.governance.change.ImpactAnalyzer
import ps.mgtik.hotspot.domain.governance.change.ManagementPath
import ps.mgtik.hotspot.domain.governance.change.RequestStatus
import ps.mgtik.hotspot.domain.governance.config.ConfigItem
import ps.mgtik.hotspot.domain.governance.config.ConfigSnapshot
import ps.mgtik.hotspot.domain.governance.config.SectionId
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import java.util.UUID
import javax.inject.Inject

enum class ChangeStep { LIST, FORM, DETAIL }

data class ChangesUiState(
    val step: ChangeStep = ChangeStep.LIST,
    val requests: List<ChangeRequest> = emptyList(),
    val snapshot: ConfigSnapshot? = null,
    val section: SectionId = SectionId.INTERFACES,
    /** الطلب المعروض؛ [saved] = false يعني تحليلاً لم يُحفظ بعد. */
    val current: ChangeRequest? = null,
    val saved: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null
)

/** طلبات وتحليل فقط: لا يستدعي أي كتابة على الراوتر. */
@HiltViewModel
class GovernanceChangesViewModel @Inject constructor(
    private val repository: SnapshotRepository,
    private val changes: ChangeDao,
    private val routerState: IRouterStateManager
) : ViewModel() {
    private val state = MutableStateFlow(ChangesUiState())
    val ui = state.asStateFlow()

    fun refresh() = work { state.update { it.copy(requests = readAll()) } }

    fun newRequest() = work {
        val latest = repository.list().firstOrNull()
        val snapshot = latest?.let { repository.load(it.id) }
        if (snapshot == null) state.update { it.copy(message = "التقط لقطة أولاً") }
        else state.update { it.copy(step = ChangeStep.FORM, snapshot = snapshot, current = null) }
    }

    fun selectSection(section: SectionId) = state.update { it.copy(section = section, message = null) }

    fun analyze(item: ConfigItem, kind: ChangeKind, newValue: String, reason: String) {
        val snapshot = state.value.snapshot ?: return
        val section = state.value.section
        if (kind == ChangeKind.SET_DNS && newValue.isBlank()) return state.update { it.copy(message = "أدخل خوادم DNS") }
        val disabled = item.fields["disabled"] == "true"
        if (kind == ChangeKind.DISABLE && disabled) return state.update { it.copy(message = "العنصر معطّل أصلاً") }
        if (kind == ChangeKind.ENABLE && !disabled) return state.update { it.copy(message = "العنصر مفعّل أصلاً") }
        work {
            val config = routerState.status.value.config
            val names = buildSet {
                if (config.connectionType != RouterConnectionType.API) add(if (config.useSsl) "www-ssl" else "www")
                if (config.connectionType != RouterConnectionType.REST) add(if (config.useSsl) "api-ssl" else "api")
            }
            val path = ManagementPath(config.host, setOf(config.port.toString(), config.apiPort.toString()), names)
            val impact = withContext(Dispatchers.Default) { ImpactAnalyzer.analyze(snapshot, section, item, kind, path) }
            val before = when {
                kind == ChangeKind.SET_DNS -> item.fields["servers"].orEmpty()
                disabled -> "معطّل"
                else -> "مفعّل"
            }
            val after = when (kind) {
                ChangeKind.SET_DNS -> newValue.trim()
                ChangeKind.DISABLE -> "معطّل"
                ChangeKind.ENABLE -> "مفعّل"
            }
            val request = ChangeRequest(
                UUID.randomUUID().toString(), snapshot.routerId, System.currentTimeMillis(), kind, section, item.key,
                label(section, item), before, after, reason.trim(), RequestStatus.DRAFT, snapshot.takenAtMs, impact
            )
            state.update { it.copy(step = ChangeStep.DETAIL, current = request, saved = false) }
        }
    }

    fun open(request: ChangeRequest) = state.update { it.copy(step = ChangeStep.DETAIL, current = request, saved = true, message = null) }

    fun save() = persist { it }
    fun cancelRequest() = persist { it.copy(status = RequestStatus.CANCELLED) }

    fun back() = state.update {
        val step = if (it.step == ChangeStep.DETAIL && !it.saved) ChangeStep.FORM else ChangeStep.LIST
        it.copy(step = step, message = null)
    }

    private fun persist(change: (ChangeRequest) -> ChangeRequest) {
        val current = state.value.current ?: return
        work {
            val updated = change(current)
            changes.save(ChangeEntity(updated.id, updated.createdAtMs, ChangeCodec.encode(updated)))
            state.update { it.copy(step = ChangeStep.LIST, current = null, requests = readAll()) }
        }
    }

    private suspend fun readAll() = changes.all().map { ChangeCodec.decode(it.payload) }

    private fun work(block: suspend () -> Unit) {
        if (state.value.busy) return
        state.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.update { it.copy(message = "تعذّرت العملية على بيانات الطلبات") }
            } finally {
                state.update { it.copy(busy = false) }
            }
        }
    }

    companion object {
        fun label(section: SectionId, item: ConfigItem): String = when (section) {
            SectionId.DNS -> "DNS"
            SectionId.FIREWALL_FILTER, SectionId.NAT ->
                listOfNotNull(item.fields["chain"], item.fields["action"], item.fields["comment"]).joinToString(" · ")
            SectionId.IP_ADDRESS -> "${item.fields["address"].orEmpty()} على ${item.fields["interface"].orEmpty()}"
            else -> item.fields["name"] ?: item.key
        }
    }
}
