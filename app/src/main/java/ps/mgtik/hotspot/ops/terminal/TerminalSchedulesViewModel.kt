package ps.mgtik.hotspot.ops.terminal

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** إدارة الجداول من الواجهة (إنشاء من نموذج Runbook، وتفعيل/حذف من لوحة المهام). مشترك بين التبويبين لأنه بنفس مالك النسخ. */
@HiltViewModel
class TerminalSchedulesViewModel @Inject constructor(private val store: ScheduleStore) : ViewModel() {
    val schedules: StateFlow<List<ScheduleItem>> = store.schedules.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** يتحقق ثم ينشئ؛ [onResult] = null عند النجاح أو سبب الرفض. القيود تُفحص هنا وتُعاد عند كل تشغيل. */
    fun create(title: String, body: String, intervalMin: Int, onResult: (ScheduleRules.Problem?) -> Unit) {
        viewModelScope.launch {
            val problem = when {
                intervalMin !in ScheduleRules.INTERVALS_MIN -> ScheduleRules.Problem.BAD_INTERVAL
                else -> ScheduleRules.validate(body) ?: if (schedules.value.size >= ScheduleRules.MAX_SCHEDULES) ScheduleRules.Problem.TOO_MANY_SCHEDULES else null
            }
            if (problem == null) runCatching { store.create(title, body, intervalMin) }
            onResult(problem)
        }
    }

    fun setEnabled(id: Long, enabled: Boolean) { viewModelScope.launch { runCatching { store.setEnabled(id, enabled) } } }
    fun delete(id: Long) { viewModelScope.launch { runCatching { store.delete(id) } } }
}
