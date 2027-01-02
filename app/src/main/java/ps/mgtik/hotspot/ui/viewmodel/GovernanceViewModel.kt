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
import ps.mgtik.hotspot.core.result.AppResult
import ps.mgtik.hotspot.data.router.RouterHealthSource
import ps.mgtik.hotspot.data.governance.ReportCodec
import ps.mgtik.hotspot.data.governance.ReportDao
import ps.mgtik.hotspot.data.governance.ReportEntity
import ps.mgtik.hotspot.data.governance.WriteEvidenceDao
import ps.mgtik.hotspot.domain.governance.config.AttributedEntry
import ps.mgtik.hotspot.domain.governance.config.ChangeAttribution
import ps.mgtik.hotspot.domain.governance.config.WriteEvidence
import ps.mgtik.hotspot.domain.governance.maintenance.MaintenanceReport
import ps.mgtik.hotspot.domain.governance.maintenance.ReportComparison
import ps.mgtik.hotspot.domain.governance.maintenance.Reports
import java.util.UUID
import ps.mgtik.hotspot.domain.governance.maintenance.HealthLine
import ps.mgtik.hotspot.domain.governance.maintenance.HealthReport
import ps.mgtik.hotspot.data.governance.SnapshotEntity
import ps.mgtik.hotspot.data.governance.SnapshotRepository
import ps.mgtik.hotspot.domain.governance.config.RscSnapshotImporter
import ps.mgtik.hotspot.domain.governance.config.CaptureReason
import ps.mgtik.hotspot.domain.governance.config.ChangeHistory
import ps.mgtik.hotspot.domain.governance.config.HistoryEntry
import ps.mgtik.hotspot.domain.governance.config.ConfigDiffEngine
import ps.mgtik.hotspot.domain.governance.config.ConfigInspector
import ps.mgtik.hotspot.domain.governance.config.Inspection
import ps.mgtik.hotspot.domain.governance.config.SnapshotDiff
import ps.mgtik.hotspot.domain.repository.IRouterStateManager
import javax.inject.Inject

data class GovernanceUiState(
    val snapshots: List<SnapshotEntity> = emptyList(),
    val selected: List<String> = emptyList(),
    val diff: SnapshotDiff? = null,
    val comparisonNotice: String? = null,
    val inspection: Inspection? = null,
    val history: List<AttributedEntry>? = null,
    val report: MaintenanceReport? = null,
    val lastReport: MaintenanceReport? = null,
    val comparison: ReportComparison? = null,
    val health: List<HealthLine>? = null,
    val busy: Boolean = true,
    val message: String? = null
)

@HiltViewModel
class GovernanceViewModel @Inject constructor(
    private val repository: SnapshotRepository,
    private val routerState: IRouterStateManager,
    private val healthSource: RouterHealthSource,
    private val reports: ReportDao,
    private val evidence: WriteEvidenceDao,
    private val rscImporter: RscSnapshotImporter
) : ViewModel() {
    private val state = MutableStateFlow(GovernanceUiState())
    val ui = state.asStateFlow()
    private var working = false

    init { exclusive { } }

    fun capture() = exclusive {
        val config = routerState.status.value.config
        if (config.host.isBlank()) return@exclusive state.update { it.copy(message = "لم يُضبط الراوتر بعد") }
        if (repository.captureAndSave(config, CaptureReason.MANUAL) is AppResult.Error) {
            state.update { it.copy(message = "تعذّر التقاط اللقطة. تحقق من الاتصال وصلاحيات المستخدم.") }
        }
    }

    /** اختيار لقطتين على الأكثر؛ الثالثة تحل محل الأقدم اختياراً. */
    fun toggle(id: String) = state.update {
        it.copy(selected = if (id in it.selected) it.selected - id else (it.selected + id).takeLast(2))
    }

    fun compare() = exclusive {
        val pair = state.value.selected.mapNotNull { repository.load(it) }.sortedBy { it.takenAtMs }
        if (pair.size == 2) {
            val diff = withContext(Dispatchers.Default) { ConfigDiffEngine.diff(pair[0], pair[1]) }
            state.update { it.copy(diff = diff) }
        }
    }

    /**
     * يستورد RSC كنص بيانات فقط، يلتقط الحالة الحية، ثم يقارن دون تنفيذ أوامر الملف.
     * هوية الراوتر في الملف النصي غير قابلة للإثبات؛ يفترض المستخدم أنه يخص الراوتر المتصل.
     */
    fun compareRsc(fileName: String, content: String) = exclusive {
        val config = routerState.status.value.config
        if (config.host.isBlank()) {
            state.update { it.copy(message = "اضبط الراوتر واتصل به أولاً لمقارنة الملف بالحالة الحالية") }
            return@exclusive
        }
        val capturedId = when (val captured = repository.captureAndSave(config, CaptureReason.MANUAL, "الحالة الحالية للمقارنة")) {
            is AppResult.Success -> captured.data
            is AppResult.Error -> {
                state.update { it.copy(message = "تعذّر التقاط الحالة الحالية للراوتر: ${captured.error.message}") }
                return@exclusive
            }
            AppResult.Loading -> {
                state.update { it.copy(message = "الراوتر مشغول؛ أعد المحاولة") }
                return@exclusive
            }
        }
        val live = repository.load(capturedId) ?: run {
            state.update { it.copy(message = "تعذّر تحميل لقطة الراوتر الحالية") }
            return@exclusive
        }
        try {
            val imported = withContext(Dispatchers.Default) {
                rscImporter.parse(content, live.routerId, live.rosVersion)
            }
            val importedId = repository.saveImported(imported, "ملف مستورد: $fileName")
            val fileSnapshot = repository.load(importedId) ?: error("تعذّر حفظ النسخة المستوردة")
            val diff = withContext(Dispatchers.Default) { ConfigDiffEngine.diff(fileSnapshot, live) }
            state.update {
                it.copy(
                    diff = diff,
                    comparisonNotice = "تم تحليل ملف RSC محلياً ومقارنته بلقطة مباشرة. لا يحتوي RSC عادةً على رقم تسلسلي أو إصدار موثوق؛ تأكد أنه صادر من هذا الراوتر وبإصدار RouterOS مناسب. الأقسام غير الموجودة في الملف ستظهر كغير قابلة للمقارنة."
                )
            }
        } catch (e: Exception) {
            state.update { it.copy(message = e.message ?: "تعذّر تحليل ملف RSC") }
        }
    }

    fun inspect(id: String) = exclusive {
        val snapshot = repository.load(id) ?: return@exclusive
        val result = withContext(Dispatchers.Default) { ConfigInspector.inspect(snapshot) }
        state.update { it.copy(inspection = result) }
    }

    /** سجل الراوتر صاحب أحدث لقطة، من آخر 30 لقطة له. */
    fun showHistory() = exclusive {
        val all = repository.list()
        val router = all.firstOrNull()?.routerId ?: return@exclusive
        val snapshots = all.filter { it.routerId == router }.take(30).mapNotNull { repository.load(it.id) }
        val entries = withContext(Dispatchers.Default) { ChangeHistory.build(snapshots) }
        val host = routerState.status.value.config.host
        val writes = if (host.isBlank() || entries.isEmpty()) emptyList() else
            evidence.writes("$host:%", entries.minOf { it.afterMs }, entries.maxOf { it.detectedMs })
                .map { WriteEvidence(it.timestampMs, it.operation, it.requestBody.orEmpty()) }
                .sortedBy { it.atMs }
        val attributed = withContext(Dispatchers.Default) { ChangeAttribution.attribute(entries, writes) }
        state.update { it.copy(history = attributed) }
    }

    fun checkHealth() = exclusive {
        val config = routerState.status.value.config
        if (config.host.isBlank()) return@exclusive state.update { it.copy(message = "لم يُضبط الراوتر بعد") }
        when (val result = healthSource.read(config)) {
            is AppResult.Success -> state.update { it.copy(health = HealthReport.build(result.data)) }
            else -> state.update { it.copy(message = "تعذّر فحص الصحة. تحقق من الاتصال.") }
        }
    }

    /** صحة مقروءة الآن + فحص أحدث لقطة لهذا الراوتر، ثم حفظ ومقارنة بالتقرير السابق. */
    fun maintenanceReport() = exclusive {
        val config = routerState.status.value.config
        if (config.host.isBlank()) return@exclusive state.update { it.copy(message = "لم يُضبط الراوتر بعد") }
        val latest = repository.list().firstOrNull()
            ?: return@exclusive state.update { it.copy(message = "التقط لقطة أولاً") }
        val result = healthSource.read(config)
        if (result !is AppResult.Success) return@exclusive state.update { it.copy(message = "تعذّر فحص الصحة. تحقق من الاتصال.") }
        val lines = HealthReport.build(result.data)
        val snapshot = repository.load(latest.id) ?: return@exclusive
        val unread = lines.filter { it.value == "تعذّرت القراءة" || it.value == "لم تُفحص" }.map { it.title }
        val report = Reports.build(
            System.currentTimeMillis(), lines,
            withContext(Dispatchers.Default) { ConfigInspector.inspect(snapshot) }, snapshot.takenAtMs, unread
        )
        val previous = reports.latest(latest.routerId)?.let { ReportCodec.decode(it.payload) }
        reports.insert(ReportEntity(UUID.randomUUID().toString(), latest.routerId, report.takenAtMs, ReportCodec.encode(report)))
        state.update { it.copy(report = report, comparison = previous?.let { p -> Reports.compare(p, report) }) }
    }

    fun closeDetails() = state.update {
        it.copy(diff = null, comparisonNotice = null, inspection = null, history = null, health = null, report = null, comparison = null)
    }

    fun delete(id: String) = exclusive {
        repository.delete(id)
        state.update { it.copy(selected = it.selected - id) }
    }

    /** عملية واحدة في كل مرة، ثم إعادة قراءة القائمة. */
    private fun exclusive(block: suspend () -> Unit) {
        if (working) return
        working = true
        state.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try {
                block()
                val list = repository.list()
                val saved = list.firstOrNull()?.let { reports.latest(it.routerId) }?.let { ReportCodec.decode(it.payload) }
                state.update { it.copy(snapshots = list, lastReport = saved) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                state.update { it.copy(message = "تعذّرت العملية على بيانات اللقطات") }
            } finally {
                working = false
                state.update { it.copy(busy = false) }
            }
        }
    }
}
