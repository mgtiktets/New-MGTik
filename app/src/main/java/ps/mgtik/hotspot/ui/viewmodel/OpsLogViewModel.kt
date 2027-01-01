package ps.mgtik.hotspot.ui.viewmodel

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ps.mgtik.hotspot.ops.android.DiagnosticExporter
import ps.mgtik.hotspot.ops.core.OpsRetentionPolicy
import ps.mgtik.hotspot.ops.core.OpsSeverity
import ps.mgtik.hotspot.ops.data.ExportFormat
import ps.mgtik.hotspot.ops.data.ExportScope
import ps.mgtik.hotspot.ops.data.LogStats
import ps.mgtik.hotspot.ops.data.OpsLogAdmin
import java.io.File
import javax.inject.Inject

enum class ExportWindow(val ms: Long) { HOUR(3_600_000L), DAY(24L * 3_600_000), WEEK(7L * 24 * 3_600_000) }

sealed interface LogOpState {
    data object Idle : LogOpState
    data object Busy : LogOpState
    data class Pruned(val deleted: Int) : LogOpState
    data class Cleared(val all: Boolean) : LogOpState
    data class Exported(val file: File, val format: ExportFormat, val events: Int, val omitted: Int) : LogOpState
    data object Failed : LogOpState
}

/** كل العمليات تعمل على IO وتنتهي بحالة؛ أي فشل يصير [LogOpState.Failed] ولا يكسر الشاشة. */
@HiltViewModel
class OpsLogViewModel @Inject constructor(
    private val admin: OpsLogAdmin,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _stats = MutableStateFlow<LogStats?>(null)
    val stats: StateFlow<LogStats?> = _stats
    private val _state = MutableStateFlow<LogOpState>(LogOpState.Idle)
    val state: StateFlow<LogOpState> = _state
    val policy = OpsRetentionPolicy()

    init { refresh() }

    fun refresh() = run { _stats.value = admin.stats() }

    fun pruneNow() = op { LogOpState.Pruned(admin.pruneNow(policy, System.currentTimeMillis())) }
    fun clearEvents() = op { admin.clearEvents(); LogOpState.Cleared(false) }
    fun clearAll() = op { admin.clearAll(); LogOpState.Cleared(true) }

    fun export(format: ExportFormat, window: ExportWindow, minSeverity: OpsSeverity, includeBodies: Boolean) = op {
        val now = System.currentTimeMillis()
        val scope = "window=${window.name} minSeverity=${minSeverity.name}"
        val r = admin.export(format, ExportScope(window.ms, minSeverity, includeBodies = includeBodies), DiagnosticExporter.meta(scope, now), now)
        LogOpState.Exported(DiagnosticExporter.write(context, format, r, now), format, r.eventsIncluded, r.eventsOmitted)
    }

    fun consumeState() { _state.update { LogOpState.Idle } }

    private fun run(block: suspend () -> Unit) { viewModelScope.launch { try { withContext(Dispatchers.IO) { block() } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { } } }

    private fun op(block: suspend () -> LogOpState) {
        _state.value = LogOpState.Busy
        viewModelScope.launch {
            _state.value = try { withContext(Dispatchers.IO) { block() } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (_: Throwable) { LogOpState.Failed }
            runCatching { withContext(Dispatchers.IO) { _stats.value = admin.stats() } }
        }
    }
}
